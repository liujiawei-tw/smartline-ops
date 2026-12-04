"""以隔離帳號驗證草稿版本/owner、紀錄分頁與歷史深連結；測後正式結案。"""
import bcrypt
import json
import secrets
import subprocess
import sys
import uuid
from http.cookiejar import CookieJar
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import HTTPCookieProcessor, Request, build_opener

sys.stdout.reconfigure(encoding="utf-8")
BASE = "http://127.0.0.1:18080"
PASSWORD = "".join(secrets.choice("abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789") for _ in range(12))
actors = []
incident_id = None
incident_no = None
engineer = None

def sql(statement):
    result = subprocess.run(["docker", "compose", "exec", "-T", "db", "psql", "-U", "smartline_ops", "-d", "smartline_ops", "-v", "ON_ERROR_STOP=1", "-At"],
                            input=statement, text=True, capture_output=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError("隔離 QA 資料庫操作失敗；不輸出可能含密碼雜湊的 SQL。")
    return result.stdout.strip()

def fixture(role):
    actor = str(uuid.uuid4())
    username = "qa_r15r16_" + uuid.uuid4().hex[:10]
    digest = bcrypt.hashpw(PASSWORD.encode(), bcrypt.gensalt()).decode()
    sql(f"BEGIN; INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{digest}','{role}',true,now()); "
        f"INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','{role}',true,now()); COMMIT;")
    actors.append((actor, username))
    return username

class Client:
    def __init__(self, username):
        self.opener = build_opener(HTTPCookieProcessor(CookieJar()))
        status, _ = self.call("POST", "/api/auth/login", {"username": username, "password": PASSWORD})
        require(status == 200, "隔離帳號成功登入")

    def call(self, method, path, body=None):
        headers = {}
        if method != "GET":
            headers["X-CSRF-TOKEN"] = self.call("GET", "/api/auth/csrf")[1]["token"]
        data = None if body is None else json.dumps(body, ensure_ascii=False).encode()
        if data is not None:
            headers["Content-Type"] = "application/json"
        try:
            with self.opener.open(Request(BASE + path, data=data, headers=headers, method=method), timeout=35) as response:
                content = response.read()
                return response.status, json.loads(content) if content else None
        except HTTPError as error:
            content = error.read()
            return error.code, json.loads(content) if content else None

def require(condition, label):
    if not condition:
        raise AssertionError(label)
    print("PASS: " + label, flush=True)

def complete(event_id, client):
    if sql(f"SELECT status FROM maintenance_incidents WHERE id='{event_id}';") == "CLOSED":
        return
    status, draft = client.call("POST", f"/api/incidents/{event_id}/workspace-draft")
    if status != 200:
        raise RuntimeError("無法為隔離 QA 事件建立正式收尾草稿。")
    payload = dict(draft["payload"])
    payload.update({"equipmentCode": "CV-001", "incidentId": event_id, "causeStatus": "UNCONFIRMED", "confirmedCause": "",
                    "actionTaken": "隔離 QA 驗收：已記錄模擬檢查與工作台草稿版本測試，僅作測試收尾。", "result": "RESOLVED"})
    status, draft = client.call("PATCH", f"/api/maintenance/drafts/{draft['id']}", {"version": draft["version"], "payload": payload})
    if status != 200:
        raise RuntimeError("無法更新隔離 QA 收尾草稿。")
    _, workflow = client.call("GET", f"/api/incidents/{event_id}/workflow")
    status, record = client.call("POST", f"/api/maintenance/drafts/{draft['id']}/confirm", {
        "version": draft["version"], "intent": "COMPLETE_DELIVERY", "clientRequestId": str(uuid.uuid4()),
        "incidentVersion": workflow["incident"]["version"], "finalReportAcknowledged": True,
        "deliveryConfirmation": {"confirmed": True},
    })
    if status != 200 or not record.get("id"):
        raise RuntimeError(f"隔離 QA 事件正式收尾失敗：HTTP {status}。")

try:
    require(sql("SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id WHERE e.code='CV-001' AND i.status<>'CLOSED';") == "0",
            "CV-001 測前沒有未結案事件")
    operator = Client(fixture("OPERATOR"))
    engineer = Client(fixture("ENGINEER"))
    other = Client(fixture("ENGINEER"))
    total = int(sql("SELECT count(*) FROM maintenance_records;"))
    require(total > 100, "資料庫正式紀錄超過 100 筆")
    pages = []
    for page in range(3):
        status, response = operator.call("GET", f"/api/maintenance/records?page={page}&size=50")
        require(status == 200 and response["totalElements"] == total and response["page"] == page,
                f"紀錄中心第 {page + 1} 頁總數與頁碼正確")
        pages.append(response["items"])
    ids = [item["id"] for page in pages for item in page]
    require(len(ids) == total and len(ids) == len(set(ids)), ">100 筆跨頁沒有漏筆或重複")
    require(len(pages[0]) == 50 and len(pages[1]) == 50, "前兩頁各 50 筆")
    legacy = sql("SELECT i.incident_no,r.record_no,i.id,r.id FROM maintenance_records r JOIN maintenance_incidents i ON i.id=r.incident_id ORDER BY r.confirmed_at ASC LIMIT 1;").split("|")
    require(len(legacy) == 4, "找到原有 INC/MR 深連結樣本")
    status, by_inc = operator.call("GET", f"/api/maintenance/resolve?incident={quote(legacy[0])}")
    require(status == 200 and by_inc["incidentId"] == legacy[2], "舊 INC 編號解析為原事件")
    status, by_rec = operator.call("GET", f"/api/maintenance/resolve?record={quote(legacy[1])}")
    require(status == 200 and by_rec["incidentId"] == legacy[2] and by_rec["recordId"] == legacy[3], "舊 MR 編號解析為原報告與事件")
    status, old_record = operator.call("GET", f"/api/maintenance/records/{legacy[3]}")
    require(status == 200 and old_record["recordNo"] == legacy[1], "舊 MR 直接檢視可讀")
    key = str(uuid.uuid4())
    status, request = operator.call("POST", "/api/maintenance/requests", {
        "equipmentCode": "CV-001", "description": "隔離 R15/R16 驗收：CV-001 模擬產線觀察，供紀錄中心測試。", "clientRequestId": key,
    })
    require(status in (200, 201) and request["created"], "OPERATOR 建立隔離報修")
    incident_id = request["incident"]["id"]
    incident_no = request["incident"]["incidentNo"]
    status, mine = operator.call("GET", "/api/incidents?mine=true&statusGroup=ACTIVE&page=0&size=20")
    require(status == 200 and any(item["id"] == incident_id for item in mine["items"]), "報修人 mine filter 可找到自己的事件")
    status, not_mine = other.call("GET", "/api/incidents?mine=true&statusGroup=ACTIVE&page=0&size=20")
    require(status == 200 and all(item["id"] != incident_id for item in not_mine["items"]), "其他工程師 mine filter 不冒領事件")
    status, activities = operator.call("GET", f"/api/incidents/{incident_id}/activities?page=0&size=20")
    require(status == 200 and any(item["kind"] == "REPORT_REQUESTED" for item in activities["items"]), "報修活動保留報修角色來源")
    status, draft = engineer.call("POST", f"/api/incidents/{incident_id}/workspace-draft")
    require(status == 200 and draft["payload"].get("incidentId") == incident_id, "工作台建立目前案件草稿")
    status, same = engineer.call("POST", f"/api/incidents/{incident_id}/workspace-draft")
    require(status == 200 and same["id"] == draft["id"], "同一人同事件重進工作台沿用 canonical 草稿")
    status, foreign = other.call("GET", f"/api/maintenance/drafts/{draft['id']}")
    require(status in (403, 404), "其他使用者不可讀私人草稿")
    status, other_draft = other.call("GET", f"/api/incidents/{incident_id}/workspace-draft")
    require(status == 204 and other_draft is None, "另一工程師沒有取得他人的目前草稿")
    first = {"version": draft["version"], "payload": {"notes": "隔離 QA 人工編輯內容，不可被舊版本覆蓋。"}}
    status, edited = engineer.call("PATCH", f"/api/maintenance/drafts/{draft['id']}", first)
    require(status == 200 and edited["payload"].get("notes") == first["payload"]["notes"], "人工編輯儲存到 canonical 草稿")
    status, stale = engineer.call("PATCH", f"/api/maintenance/drafts/{draft['id']}", {"version": draft["version"], "payload": {"notes": "舊版本覆蓋"}})
    require(status == 409, "舊版本修改遭 409 拒絕")
    status, current = engineer.call("GET", f"/api/maintenance/drafts/{draft['id']}")
    require(status == 200 and current["payload"].get("notes") == first["payload"]["notes"], "版本衝突後人工稿保持不變")
    complete(incident_id, engineer)
    require(sql(f"SELECT status FROM maintenance_incidents WHERE id='{incident_id}';") == "CLOSED", "隔離 QA 事件正式交付結案")
    status, closed = operator.call("GET", f"/api/incidents/{incident_id}")
    require(status == 200 and closed["status"] == "CLOSED", "報修人看到已結案狀態")
    status, qa_records = operator.call("GET", f"/api/maintenance/records?incidentId={incident_id}")
    require(status == 200 and qa_records["totalElements"] == 1 and qa_records["items"][0]["confirmedBy"], "紀錄中心顯示唯一正式 MR 與維修者")
    status, _ = engineer.call("POST", f"/api/incidents/{incident_id}/workspace-draft")
    require(status == 409, "CLOSED 事件不可再開工作台草稿")
    status, _ = engineer.call("PATCH", f"/api/incidents/{incident_id}", {"version": closed["version"], "status": "IN_REPAIR"})
    require(status == 409, "CLOSED 事件不得回退狀態")
    print(f"QA incident: {incident_no}; QA record: {qa_records['items'][0]['recordNo']}", flush=True)
finally:
    if incident_id and engineer:
        try:
            complete(incident_id, engineer)
        except Exception as error:
            print(f"CLEANUP_FAIL: {type(error).__name__}", flush=True)
    for actor, username in actors:
        try:
            sql(f"BEGIN; UPDATE app_users SET enabled=false,auth_version=auth_version+1,updated_at=now() WHERE id='{actor}' AND username='{username}' AND enabled=true; "
                f"INSERT INTO user_account_events(id,target_user_id,action,previous_enabled,new_enabled,created_at) "
                f"SELECT '{uuid.uuid4()}',id,'UPDATE',true,false,now() FROM app_users WHERE id='{actor}'; COMMIT;")
        except Exception:
            print("CLEANUP_FAIL: QA 帳號停用失敗", flush=True)
    PASSWORD = None
