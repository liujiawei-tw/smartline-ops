"""以獨立測試帳號驗證真實 Gemini／MCP／DB 維修閉環；測後停用帳號，保留紀錄供追查。"""
import sys
sys.stdout.reconfigure(encoding="utf-8")
import bcrypt
import json
import secrets
import subprocess
import time
import uuid
from urllib.request import Request, build_opener, HTTPCookieProcessor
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

opener = build_opener(HTTPCookieProcessor(CookieJar()))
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
    sql(f"INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{password_hash}','ENGINEER',true,now()); INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','ENGINEER',true,now());")
    api("POST", "/api/auth/login", {"username":username,"password":password})
    incident=api("POST","/api/incidents",{"equipmentCode":"CV-001","alarmOccurrenceIds":[]})
    for status in ["DIAGNOSING","IN_REPAIR"]:
        incident=api("PATCH",f"/api/incidents/{incident['id']}",{"version":incident['version'],"status":status})
    check(api("GET",f"/api/incidents/{incident['id']}/workspace-draft") is None,"無草稿回傳空內容而非空物件")
    api("POST",f"/api/incidents/{incident['id']}/activities",{"clientEventId":str(uuid.uuid4()),"kind":"NOTE","payload":{"text":"已檢查散熱風扇，清除灰塵後運轉正常。","source":"TEXT"}})
    draft=api("POST",f"/api/incidents/{incident['id']}/workspace-draft")
    check("散熱風扇" in draft["payload"].get("actionTaken",""),"既有工作紀錄預填正文")
    current_text="確認故障原因為散熱風扇積塵。已清除積塵，仍待完整測試。"
    report=api("POST",f"/api/incidents/{incident['id']}/workspace-report",{"actionTaken":current_text})
    check(bool(report.get("actionTaken")) and "散熱" in report["actionTaken"],"真實 LLM 整理目前編輯正文")
    draft=api("PATCH",f"/api/maintenance/drafts/{draft['id']}",{"version":draft["version"],"payload":{**draft["payload"],"actionTaken":report["actionTaken"],"result":"PARTIAL","causeStatus":"UNCONFIRMED","confirmedCause":"","notes":"本機 QA"}})
    workflow=api("GET",f"/api/incidents/{incident['id']}/workflow")
    record=api("POST",f"/api/maintenance/drafts/{draft['id']}/confirm",{"version":draft["version"],"intent":"SAVE_ATTEMPT","incidentVersion":workflow["incident"]["version"],"clientRequestId":str(uuid.uuid4()),"finalReportAcknowledged":True})
    check(record["actionTaken"].strip()==report["actionTaken"].strip(),"採用正文與正式維修紀錄一致")
    print("PASS confirm",record["recordNo"])
finally:
    sql(f"UPDATE app_users SET enabled=false,auth_version=auth_version+1 WHERE id='{actor}'; INSERT INTO user_account_events(id,target_user_id,action,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','UPDATE',false,now());")
