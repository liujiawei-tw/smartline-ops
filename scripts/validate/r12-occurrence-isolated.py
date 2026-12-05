"""以單一隔離工程師驗證新警報 occurrence、舊預覽與 CLOSED 復發。"""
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
username = "qa_r12_" + uuid.uuid4().hex[:10]
password = "".join(secrets.choice("abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789") for _ in range(12))
digest = bcrypt.hashpw(password.encode(), bcrypt.gensalt()).decode()
opener = build_opener(HTTPCookieProcessor(CookieJar()))
created = False
incidents = []

def sql(statement):
    result = subprocess.run(["docker", "compose", "exec", "-T", "db", "psql", "-U", "smartline_ops", "-d", "smartline_ops", "-v", "ON_ERROR_STOP=1", "-At"],
                            input=statement, text=True, capture_output=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError("隔離 QA 資料庫操作失敗。")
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

def command(name, **kwargs):
    status, data = api("POST", "/api/simulation/commands", {"command": name, **kwargs})
    check(status == 202 and data["accepted"], "模擬命令已接受：" + name)

def active():
    return sql("SELECT f.occurrence_id FROM fault_events f JOIN fault_codes c ON c.id=f.fault_code_id "
               "WHERE f.equipment_id=(SELECT id FROM equipment WHERE code='VS-001') "
               "AND c.code='VS-E001' AND f.status='ACTIVE' ORDER BY f.raised_at DESC;").splitlines()

def wait_active(expected):
    for _ in range(30):
        values = active()
        if len(values) == expected:
            return values
        time.sleep(1)
    raise AssertionError("等待 VS-E001 作用中 occurrence 逾時")

def wait_running():
    for _ in range(30):
        state = sql("SELECT operating_state FROM equipment_status WHERE equipment_id=(SELECT id FROM equipment WHERE code='VS-001');")
        if state == "RUNNING":
            return
        time.sleep(1)
    raise AssertionError("VS-001 未恢復 RUNNING")

def request():
    status, response = api("POST", "/api/maintenance/requests", {
        "equipmentCode": "VS-001", "description": "R12 隔離 QA：相機離線模擬警報。",
        "clientRequestId": str(uuid.uuid4())})
    check(status in (200, 201), "隔離報修已取得回執")
    item = response["incident"]
    incidents.append(item)
    return item

def accept(item):
    incident = item["id"]
    _, workflow = api("GET", f"/api/incidents/{incident}/workflow")
    status, workflow = api("POST", f"/api/incidents/{incident}/accept", {
        "version": workflow["incident"]["version"], "clientRequestId": str(uuid.uuid4())})
    check(status == 200 and workflow["incident"]["status"] == "IN_REPAIR", "隔離工程師已接手")

def close(item):
    incident = item["id"]
    status, draft = api("POST", f"/api/incidents/{incident}/workspace-draft")
    check(status == 200, "取得事件正式成果草稿")
    status, draft = api("PATCH", f"/api/maintenance/drafts/{draft['id']}", {
        "version": draft["version"], "payload": {**draft["payload"],
        "actionTaken": "R12 隔離 QA 已核對模擬相機警報、解除並確認設備恢復。",
        "causeStatus": "UNCONFIRMED", "confirmedCause": "", "result": "RESOLVED"}})
    check(status == 200, "隔離成果已編輯")
    _, workflow = api("GET", f"/api/incidents/{incident}/workflow")
    status, record = api("POST", f"/api/maintenance/drafts/{draft['id']}/confirm", {
        "version": draft["version"], "intent": "COMPLETE_DELIVERY", "clientRequestId": str(uuid.uuid4()),
        "incidentVersion": workflow["incident"]["version"], "finalReportAcknowledged": True,
        "deliveryConfirmation": {"confirmed": True}})
    check(status == 200 and bool(record["id"]), "隔離事件正式紀錄與交付完成")
    check(sql(f"SELECT status FROM maintenance_incidents WHERE id='{incident}';") == "CLOSED", "隔離事件已結案")

try:
    check(sql("SELECT count(*) FROM maintenance_incidents i JOIN equipment e ON e.id=i.equipment_id WHERE e.code='VS-001' AND i.status<>'CLOSED';") == "0",
          "VS-001 無既有未結案事件")
    check(not active(), "VS-001 測前無目標警報")
    sql(f"BEGIN; INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{digest}','ENGINEER',true,now()); "
        f"INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','ENGINEER',true,now()); COMMIT;")
    created = True
    check(api("POST", "/api/auth/login", {"username": username, "password": password})[0] == 200, "隔離工程師登入")
    command("SCENARIO", scenarioId="S09")
    first = wait_active(1)[0]
    old = request()
    accept(old)
    check(first in sql(f"SELECT f.occurrence_id FROM incident_fault_events x JOIN fault_events f ON f.id=x.fault_event_id WHERE x.incident_id='{old['id']}';"),
          "原 occurrence 已關聯第一事件")
    status, preview = api("POST", f"/api/incidents/{old['id']}/alarm-clear/preview", {
        "occurrenceIds": [first], "clientRequestId": str(uuid.uuid4())})
    check(status == 200 and preview["alarms"][0]["occurrenceId"] == first, "預覽只含原 occurrence")
    command("CLEAR_ALARM", equipmentCode="VS-001", codes=["VS-E001"])
    wait_active(0)
    command("SCENARIO", scenarioId="S09")
    second = wait_active(1)[0]
    check(second != first, "同碼新警報取得新 occurrence")
    status, _ = api("POST", f"/api/incidents/{old['id']}/alarm-clear/confirm", {
        "previewId": preview["previewId"], "clientRequestId": str(uuid.uuid4())})
    check(status == 409 and active() == [second], "舊預覽拒絕解除新 occurrence")
    _, workflow = api("GET", f"/api/incidents/{old['id']}/workflow")
    check(any(a["occurrenceId"] == first and a["status"] == "CLEARED" for a in workflow["linkedAlarms"])
          and any(a["occurrenceId"] == second for a in workflow["newActiveAlarms"]),
          "原已解除與新作用中警報分列")
    command("CLEAR_ALARM", equipmentCode="VS-001", codes=["VS-E001"])
    wait_active(0)
    command("RESTORE", equipmentCode="VS-001")
    wait_running()
    close(old)
    command("SCENARIO", scenarioId="S09")
    third = wait_active(1)[0]
    newer = request()
    check(newer["id"] != old["id"] and newer["status"] == "OPEN",
          "CLOSED 復發建立不同事件")
    accept(newer)
    command("CLEAR_ALARM", equipmentCode="VS-001", codes=["VS-E001"])
    wait_active(0)
    command("RESTORE", equipmentCode="VS-001")
    wait_running()
    close(newer)
    print(json.dumps({"firstIncident": old["incidentNo"], "secondIncident": newer["incidentNo"],
                      "occurrences": [first, second, third]}, ensure_ascii=False), flush=True)
finally:
    if created:
        try:
            if active():
                command("CLEAR_ALARM", equipmentCode="VS-001", codes=["VS-E001"])
                wait_active(0)
            command("RESTORE", equipmentCode="VS-001")
            wait_running()
        except Exception as error:
            print("清理模擬器失敗：" + str(error), flush=True)
        try:
            api("POST", "/api/auth/logout")
        except Exception:
            pass
        sql(f"BEGIN; UPDATE app_users SET enabled=false,auth_version=auth_version+1,updated_at=now() WHERE id='{actor}' AND username='{username}' AND enabled=true; "
            f"INSERT INTO user_account_events(id,target_user_id,action,previous_enabled,new_enabled,created_at) "
            f"SELECT '{uuid.uuid4()}',id,'UPDATE',true,false,now() FROM app_users WHERE id='{actor}'; COMMIT;")
    password = digest = None
