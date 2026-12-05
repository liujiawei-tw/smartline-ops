"""以隔離帳號驗證並行報修、接手與文字紀錄，測後停用帳號。"""
import bcrypt
import json
import secrets
import subprocess
import sys
import uuid
from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener

sys.stdout.reconfigure(encoding="utf-8")
BASE = "http://127.0.0.1:18080"
PASSWORD = "".join(secrets.choice("abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789") for _ in range(12))
actors = []


def sql(statement):
    result = subprocess.run(
        ["docker", "compose", "exec", "-T", "db", "psql", "-U", "smartline_ops", "-d", "smartline_ops", "-v", "ON_ERROR_STOP=1", "-At"],
        input=statement, text=True, capture_output=True, encoding="utf-8",
    )
    if result.returncode:
        raise RuntimeError("隔離 QA 資料庫操作失敗；不輸出含密碼雜湊的 SQL。")
    return result.stdout.strip()


def fixture(role):
    actor = str(uuid.uuid4())
    username = "qa_r04_" + uuid.uuid4().hex[:10]
    digest = bcrypt.hashpw(PASSWORD.encode(), bcrypt.gensalt()).decode()
    audit = str(uuid.uuid4())
    sql(f"BEGIN; INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{digest}','{role}',true,now()); "
        f"INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{audit}','{actor}','CREATE','{role}',true,now()); COMMIT;")
    actors.append((actor, username))
    return username


class Client:
    def __init__(self, username):
        self.opener = build_opener(HTTPCookieProcessor(CookieJar()))
        self.call("POST", "/api/auth/login", {"username": username, "password": PASSWORD})

    def call(self, method, path, body=None):
        headers = {}
        if method != "GET":
            headers["X-CSRF-TOKEN"] = self.call("GET", "/api/auth/csrf")[1]["token"]
        payload = None if body is None else json.dumps(body, ensure_ascii=False).encode()
        if payload is not None:
            headers["Content-Type"] = "application/json"
        try:
            with self.opener.open(Request(BASE + path, data=payload, headers=headers, method=method), timeout=30) as response:
                content = response.read()
                return response.status, json.loads(content) if content else None
        except HTTPError as error:
            content = error.read()
            return error.code, json.loads(content) if content else None


def require(ok, label):
    if not ok:
        raise AssertionError(label)
    print("PASS: " + label, flush=True)


try:
    require(sql("SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id WHERE e.code='RB-001' AND i.status<>'CLOSED';") == "0",
            "RB-001 測前沒有未結事件")
    operator = Client(fixture("OPERATOR"))
    engineer = Client(fixture("ENGINEER"))
    second_engineer = Client(fixture("ENGINEER"))
    description = "隔離 R04 驗收：RB-001 現場回報需確認異常；不代表真實設備故障。"
    keys = [str(uuid.uuid4()), str(uuid.uuid4())]
    bodies = [{"equipmentCode": "RB-001", "description": description, "clientRequestId": key} for key in keys]
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda pair: pair[0].call("POST", "/api/maintenance/requests", pair[1]),
                                [(operator, bodies[0]), (engineer, bodies[1])]))
    require(all(status in (200, 201) for status, _ in results), "兩人並行報修皆取得真實回執")
    incidents = [response["incident"] for _, response in results]
    incident_id = incidents[0]["id"]
    require(incidents[1]["id"] == incident_id, "兩人並行報修共用同一事件")
    require(sum(bool(response["created"]) for _, response in results) == 1, "僅一人建立新事件")
    require(sql(f"SELECT count(*) FROM maintenance_incidents WHERE id='{incident_id}';") == "1", "資料庫只有一筆目標事件")
    require(sql(f"SELECT count(*) FROM maintenance_activity WHERE incident_id='{incident_id}' AND kind='REPORT_REQUESTED';") == "2",
            "兩位報修者各保留自己的活動")
    replay_status, replay = operator.call("POST", "/api/maintenance/requests", bodies[0])
    require(replay_status == 200 and replay["incident"]["id"] == incident_id
            and replay["requestActivityId"] == results[0][1]["requestActivityId"], "相同 clientRequestId 回原事件與活動")
    conflict_status, _ = operator.call("POST", "/api/maintenance/requests", {**bodies[0], "description": "不同內容"})
    require(conflict_status == 409, "相同 clientRequestId 的不同內容遭拒")

    _, workflow = engineer.call("GET", f"/api/incidents/{incident_id}/workflow")
    accept_key = str(uuid.uuid4())
    accept_body = {"version": workflow["incident"]["version"], "clientRequestId": accept_key}
    with ThreadPoolExecutor(max_workers=2) as pool:
        accepts = list(pool.map(lambda _: engineer.call("POST", f"/api/incidents/{incident_id}/accept", accept_body), range(2)))
    require(all(status == 200 for status, _ in accepts), "工程師雙擊相同接手請求回成功")
    started = accepts[0][1]["incident"]["startedAt"]
    assigned = accepts[0][1]["incident"]["assignedUserName"]
    require(all(response["incident"]["startedAt"] == started for _, response in accepts), "重送不重設首次開始時間")
    _, current = second_engineer.call("GET", f"/api/incidents/{incident_id}/workflow")
    second_status, second = second_engineer.call("POST", f"/api/incidents/{incident_id}/accept",
                                                  {"version": current["incident"]["version"], "clientRequestId": str(uuid.uuid4())})
    require(second_status == 200 and second["incident"]["assignedUserName"] == assigned, "第二工程師接續不覆蓋既有指派")
    require(sql(f"SELECT count(*) FROM maintenance_activity WHERE incident_id='{incident_id}' AND kind='STATE_CHANGE' AND payload->>'requestKind'='ACCEPT';") == "1",
            "雙擊與接續只產生一次接手狀態活動")

    note_key = str(uuid.uuid4())
    note = {"clientEventId": note_key, "kind": "NOTE", "payload": {"text": "已核對現場回報並記錄 RB-001 模擬檢查結果。", "source": "TEXT"}}
    note_status, saved = engineer.call("POST", f"/api/incidents/{incident_id}/activities", note)
    require(note_status == 201 and saved["kind"] == "NOTE", "文字 NOTE 真實寫入")
    retry_status, retried = engineer.call("POST", f"/api/incidents/{incident_id}/activities", note)
    require(retry_status == 200 and retried["id"] == saved["id"], "NOTE 重連重送回同一活動")
    bad_status, _ = engineer.call("POST", f"/api/incidents/{incident_id}/activities",
                                  {**note, "payload": {"text": "另一段內容", "source": "TEXT"}})
    require(bad_status == 409, "同 clientEventId 不同 NOTE 內容遭拒")
    require(sql(f"SELECT count(*) FROM maintenance_activity WHERE incident_id='{incident_id}' AND client_event_id='{note_key}';") == "1",
            "NOTE 重送後資料庫仍只有一筆")
    draft_status, draft = engineer.call("POST", f"/api/incidents/{incident_id}/workspace-draft")
    require(draft_status == 200 and "模擬檢查結果" in draft["payload"].get("actionTaken", ""), "已同步 NOTE 帶入正式報告草稿")
    _, latest_workflow = engineer.call("GET", f"/api/incidents/{incident_id}/workflow")
    patch_status, final_draft = engineer.call("PATCH", f"/api/maintenance/drafts/{draft['id']}", {
        "version": draft["version"],
        "payload": {**draft["payload"], "actionTaken": "已核對現場回報並記錄 RB-001 模擬檢查結果；設備監控正常。",
                    "result": "RESOLVED", "causeStatus": "UNCONFIRMED", "confirmedCause": ""},
    })
    require(patch_status == 200, "QA 成果草稿可確認")
    final_status, final_record = engineer.call("POST", f"/api/maintenance/drafts/{draft['id']}/confirm", {
        "version": final_draft["version"], "intent": "COMPLETE_DELIVERY", "clientRequestId": str(uuid.uuid4()),
        "incidentVersion": latest_workflow["incident"]["version"], "finalReportAcknowledged": True,
        "deliveryConfirmation": {"confirmed": True},
    })
    require(final_status == 200 and bool(final_record.get("id")), "QA 事件確認正式紀錄與交付")
    require(sql(f"SELECT status FROM maintenance_incidents WHERE id='{incident_id}';") == "CLOSED", "QA 事件結案，未留下處理中事件")
    print(json.dumps({"incidentId": incident_id, "incidentNo": incidents[0]["incidentNo"], "draftId": draft["id"]}, ensure_ascii=False), flush=True)
finally:
    for actor, username in actors:
        try:
            sql(f"BEGIN; UPDATE app_users SET enabled=false,auth_version=auth_version+1,updated_at=now() WHERE id='{actor}' AND username='{username}' AND enabled=true; "
                f"INSERT INTO user_account_events(id,target_user_id,action,previous_enabled,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','UPDATE',true,false,now()); COMMIT;")
        except Exception:
            print("FAIL: 無法停用隔離 QA 帳號 " + username, flush=True)
    PASSWORD = None
