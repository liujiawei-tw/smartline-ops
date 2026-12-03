"""以獨立測試帳號驗證真實 Gemini／MCP／DB 維修閉環；測後停用帳號，保留紀錄供追查。"""
import sys
sys.stdout.reconfigure(encoding="utf-8")
import bcrypt
import json
import secrets
import subprocess
import time
import uuid
from urllib.request import Request, build_opener, HTTPCookieProcessor, ProxyHandler
from urllib.error import HTTPError
from http.cookiejar import CookieJar

BASE = "http://localhost:18080"
actor = str(uuid.uuid4())
username = "qa_natural_" + uuid.uuid4().hex[:10]
password = "".join(secrets.choice("abcdefghjkmnpqrstuvwxyz23456789") for _ in range(4))
password_hash = bcrypt.hashpw(password.encode(), bcrypt.gensalt()).decode()

def sql(statement):
    result = subprocess.run(["docker", "compose", "exec", "-T", "db", "psql", "-U", "smartline_ops", "-d", "smartline_ops", "-v", "ON_ERROR_STOP=1", "-At"],
                            input=statement, text=True, capture_output=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError("測試資料庫操作失敗，未輸出含雜湊的 SQL。")
    return result.stdout.strip()

opener = build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))
def api(method, path, body=None):
    headers = {}
    if method != "GET":
        headers["X-CSRF-TOKEN"] = api("GET", "/api/auth/csrf")["token"]
    payload = None if body is None else json.dumps(body, ensure_ascii=False).encode()
    if payload is not None:
        headers["Content-Type"] = "application/json"
    try:
        with opener.open(Request(BASE + path, data=payload, headers=headers, method=method), timeout=120) as response:
            data = response.read()
            return json.loads(data) if data else None
    except HTTPError as error:
        raise RuntimeError(f"HTTP {error.code}: {error.read().decode()}") from None

def check(condition, label):
    if not condition:
        raise AssertionError(label)
    print("PASS: " + label, flush=True)


try:
    for attempt in range(20):
        try:
            api("GET", "/api/auth/csrf"); break
        except Exception:
            if attempt == 19: raise
            time.sleep(1)
    sql(f"INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{password_hash}','ADMIN',true,now()); INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','ADMIN',true,now());")
    api("POST", "/api/auth/login", {"username":username,"password":password})
    target=api("POST","/api/admin/users",{"username":"qa_delete_"+uuid.uuid4().hex[:8],"password":"Qa7m","role":"ENGINEER"})
    incident=api("POST","/api/incidents",{"equipmentCode":"VS-002","alarmOccurrenceIds":[],"assignedUserId":target['id']})
    # 僅在正常無警報的模擬設備測試恢復，避免變更既有故障情境。
    device=api("GET","/api/equipment/VS-002")
    if not device['activeAlarms'] and device['operatingState']=='RUNNING':
        result=api("POST",f"/api/incidents/{incident['id']}/restore-operation")
        check(result['accepted'] and result['tool']=='restore_equipment_operation',"真實 MCP 恢復單一正常模擬設備")
    else: print("NOT_RUN restore: 保留既有模擬設備故障狀態")
    api("DELETE",f"/api/admin/users/{target['id']}",{"version":target['version'],"usernameConfirmation":target['username']})
    check(sql(f"SELECT count(*) FROM app_users WHERE id='{target['id']}';")=="0","刪除獨立 QA 登入帳號")
    check(sql(f"SELECT count(*) FROM maintenance_incidents WHERE id='{incident['id']}';")=="1","保留歷史事件")
    check(sql(f"SELECT count(*) FROM deleted_user_accounts WHERE id='{target['id']}';")=="1","保存刪除身分稽核")
    check(sql(f"SELECT count(*) FROM deleted_user_references WHERE deleted_user_id='{target['id']}' AND row_id='{incident['id']}';")=="1","保留事件原使用者關聯快照")
finally:
    sql(f"UPDATE app_users SET enabled=false,auth_version=auth_version+1 WHERE id='{actor}'; INSERT INTO user_account_events(id,target_user_id,action,new_enabled,created_at) SELECT '{uuid.uuid4()}',id,'UPDATE',false,now() FROM app_users WHERE id='{actor}';")
