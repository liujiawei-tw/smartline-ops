"""隔離驗證監控逾時與交付 gate；暫停模擬器後必定恢復，QA 帳號停用。"""
import bcrypt
import json
import secrets
import subprocess
import sys
import time
import uuid
from http.cookiejar import CookieJar
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener

sys.stdout.reconfigure(encoding="utf-8")
BASE = "http://127.0.0.1:18080"
actor = str(uuid.uuid4())
username = "qa_r11_" + uuid.uuid4().hex[:10]
password = "".join(secrets.choice("abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789") for _ in range(12))
digest = bcrypt.hashpw(password.encode(), bcrypt.gensalt()).decode()
opener = build_opener(HTTPCookieProcessor(CookieJar()))
paused = False
created = False
incident = None
record = None

def sql(statement):
    result = subprocess.run(["docker", "compose", "exec", "-T", "db", "psql", "-U", "smartline_ops", "-d", "smartline_ops", "-v", "ON_ERROR_STOP=1", "-At"],
                            input=statement, text=True, capture_output=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError("隔離 QA 資料庫操作失敗，省略含雜湊的指令。")
    return result.stdout.strip()

def api(method, path, body=None):
    headers = {}
    if method != "GET":
        headers["X-CSRF-TOKEN"] = api("GET", "/api/auth/csrf")[1]["token"]
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode()
    if data is not None:
        headers["Content-Type"] = "application/json"
    try:
        with opener.open(Request(BASE + path, data=data, headers=headers, method=method), timeout=30) as response:
            content = response.read()
            return response.status, json.loads(content) if content else None
    except HTTPError as error:
        content = error.read()
        return error.code, json.loads(content) if content else None

def check(value, label):
    if not value:
        raise AssertionError(label)
    print("PASS: " + label, flush=True)

def compose(*args):
    result = subprocess.run(["docker", "compose", *args], capture_output=True, text=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError("模擬器控制失敗：" + " ".join(args))

try:
    check(sql("SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id WHERE e.code='RB-001' AND i.status<>'CLOSED';") == "0",
          "RB-001 無既有未結案事件")
    sql(f"BEGIN; INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{digest}','ENGINEER',true,now()); "
        f"INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','ENGINEER',true,now()); COMMIT;")
    created = True
    check(api("POST", "/api/auth/login", {"username": username, "password": password})[0] == 200, "隔離工程師登入")
    status, response = api("POST", "/api/maintenance/requests", {
        "equipmentCode": "RB-001", "description": "R11 隔離驗收：模擬設備資料逾時。", "clientRequestId": str(uuid.uuid4())})
    check(status in (200, 201), "隔離事件建立")
    incident = response["incident"]["id"]
    number = response["incident"]["incidentNo"]
    status, workflow = api("GET", f"/api/incidents/{incident}/workflow")
    check(status == 200 and workflow["equipment"]["freshness"] == "FRESH", "測前監控有效")
    status, _ = api("POST", f"/api/incidents/{incident}/complete-delivery", {
        "recordId": str(uuid.uuid4()), "version": workflow["incident"]["version"],
        "clientRequestId": str(uuid.uuid4()), "deliveryConfirmation": {"confirmed": True}})
    check(status == 409, "無正式已排除紀錄不能結案")
    status, draft = api("POST", f"/api/incidents/{incident}/workspace-draft")
    check(status == 200, "取得隔離維修草稿")
    status, draft = api("PATCH", f"/api/maintenance/drafts/{draft['id']}", {
        "version": draft["version"], "payload": {**draft["payload"],
        "actionTaken": "R11 模擬資料逾時測試，已核對 RB-001 當時設備資料。",
        "causeStatus": "UNCONFIRMED", "confirmedCause": "", "result": "RESOLVED"}})
    check(status == 200, "隔離成果草稿已準備")
    status, workflow = api("GET", f"/api/incidents/{incident}/workflow")
    status, record = api("POST", f"/api/maintenance/drafts/{draft['id']}/confirm", {
        "version": draft["version"], "intent": "SAVE_REPAIR", "clientRequestId": str(uuid.uuid4()),
        "incidentVersion": workflow["incident"]["version"], "finalReportAcknowledged": True})
    check(status == 200 and bool(record["id"]), "維修成果已保存，事件待交付")
    record_id = record["id"]
    status, workflow = api("GET", f"/api/incidents/{incident}/workflow")
    check(workflow["incident"]["status"] == "RESOLVED", "事件等待交付")
    status, _ = api("POST", f"/api/incidents/{incident}/complete-delivery", {
        "recordId": record_id, "version": workflow["incident"]["version"],
        "clientRequestId": str(uuid.uuid4()), "deliveryConfirmation": {"confirmed": False}})
    check(status == 400, "未人工確認交付不能結案")
    before = sql("SELECT observed_at FROM equipment_status WHERE equipment_id=(SELECT id FROM equipment WHERE code='RB-001');")
    compose("pause", "industrial")
    paused = True
    time.sleep(19)
    status, workflow = api("GET", f"/api/incidents/{incident}/workflow")
    check(status == 200 and workflow["equipment"]["freshness"] == "STALE" and not workflow["delivery"]["canConfirmDelivery"],
          "停止推送後監控逾時且交付禁用")
    after = sql("SELECT observed_at FROM equipment_status WHERE equipment_id=(SELECT id FROM equipment WHERE code='RB-001');")
    check(before == after, "heartbeat 不延長設備 observedAt")
    status, refusal = api("POST", f"/api/incidents/{incident}/complete-delivery", {
        "recordId": record_id, "version": workflow["incident"]["version"],
        "clientRequestId": str(uuid.uuid4()), "deliveryConfirmation": {"confirmed": True}})
    check(status == 409 and "逾時" in refusal.get("message", ""), "後端於逾時狀態拒絕結案並具體告知")
    compose("unpause", "industrial")
    paused = False
    for _ in range(20):
        time.sleep(1)
        status, workflow = api("GET", f"/api/incidents/{incident}/workflow")
        if status == 200 and workflow["equipment"]["freshness"] == "FRESH":
            break
    check(workflow["equipment"]["freshness"] == "FRESH", "模擬推送恢復後重新取得有效快照")
    status, workflow = api("POST", f"/api/incidents/{incident}/complete-delivery", {
        "recordId": record_id, "version": workflow["incident"]["version"],
        "clientRequestId": str(uuid.uuid4()), "deliveryConfirmation": {"confirmed": True}})
    check(status == 200 and workflow["incident"]["status"] == "CLOSED", "恢復新快照後正式交付結案")
    print(json.dumps({"incidentNo": number, "recordId": record_id}, ensure_ascii=False), flush=True)
finally:
    if paused:
        compose("unpause", "industrial")
    if created:
        try:
            api("POST", "/api/auth/logout")
        except Exception:
            pass
        sql(f"BEGIN; UPDATE app_users SET enabled=false,auth_version=auth_version+1,updated_at=now() WHERE id='{actor}' AND username='{username}' AND enabled=true; "
            f"INSERT INTO user_account_events(id,target_user_id,action,previous_enabled,new_enabled,created_at) "
            f"SELECT '{uuid.uuid4()}',id,'UPDATE',true,false,now() FROM app_users WHERE id='{actor}'; COMMIT;")
    password = digest = None
