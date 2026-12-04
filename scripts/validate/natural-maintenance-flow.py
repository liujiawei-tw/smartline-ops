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
password = "".join(secrets.choice("abcdefghjkmnpqrstuvwxyz23456789") for _ in range(12))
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
    # 容器重建的短暫就緒期不建立測試帳號，避免把上游 502 誤判為業務失敗。
    for attempt in range(20):
        try:
            api("GET", "/api/auth/csrf")
            break
        except Exception:
            if attempt == 19:
                raise
            time.sleep(1)
    sql(f"BEGIN; INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{password_hash}','ENGINEER',true,now()); INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','ENGINEER',true,now()); COMMIT;")
    api("POST", "/api/auth/login", {"username": username, "password": password})
    chat = api("POST", "/api/chat/sessions", {"equipmentCode": "CV-001"})
    def say(text):
        reply = api("POST", f"/api/chat/sessions/{chat['id']}/messages", {"text": text, "alarmOccurrenceIds": []})
        print(json.dumps({"text": reply["result"].get("text"), "draft": bool(reply.get("draft")), "tools": [t["name"] for t in reply.get("toolTrace", [])]}, ensure_ascii=False), flush=True)
        return reply
    say("可以先幫我建立維修單， 目 前 還 在 找 原 因 问 题 点 在 哪 里 。")
    incident = sql(f"SELECT incident_id FROM chat_sessions WHERE id='{chat['id']}';")
    check(bool(incident), "口語報修承接設備並建立案件")
    check(sql(f"SELECT count(*) FROM incident_fault_events WHERE incident_id='{incident}';") == "0", "空警報選擇未動到現有警報關聯")
    ambiguous = say("找 到 問 題 點 , 目 前 發 現 是 風 熱 不 良 , 而 且 已 經 清 除 灰塵。 主負載目前沒問題，運行正常。")
    check("請明確說明" not in ambiguous["result"].get("text", ""), "語音錯字得到針對性澄清或草稿")
    if ambiguous.get("draft"):
        check(ambiguous["draft"]["payload"].get("causeStatus") == "UNCONFIRMED", "歧義用詞不冒充已確認原因")
    reply = say("我 要 修 改 報 修 單 。 目 前 的 狀 況 是 找 到 的 問 題 點 。 然 後 發 現 是 散 熱 不 良 。 那 已 經 清 除 灰 塵 。 然 後 目 前 設 備 沒 有 問 題 ， 運 行 正 常 。")
    draft = reply.get("draft")
    check(bool(draft), "修改報修單口語描述整理維修草稿")
    check(draft["payload"].get("incidentId") == incident, "草稿沿用目前案件")
    check(draft["payload"].get("result") == "RESOLVED", "理解運行正常的處理結果")
    check(not [field for field in draft["missingFields"] if field not in ("result", "causeStatus")], "不重問已知設備與案件")
    check("還需要補充" not in reply["result"].get("text", ""), "已填值只待總確認，不逐欄要求重選")
    check(sql(f"SELECT count(*) FROM maintenance_records WHERE incident_id='{incident}';") == "0", "僅回報進度不正式提交")
    before = sql(f"SELECT version FROM maintenance_drafts WHERE id='{draft['id']}';")
    say("不要送出，我只是想知道怎麼確認？")
    check(sql(f"SELECT count(*) FROM maintenance_records WHERE incident_id='{incident}';") == "0", "否定及教學詢問不寫正式紀錄")
    check(sql(f"SELECT version FROM maintenance_drafts WHERE id='{draft['id']}';") == before, "教學詢問不修改草稿")
    reply = say("好，內容沒問題，幫我正式建立，順便結案。")
    check(any(t["name"] == "create_maintenance_record" and t["success"] for t in reply["toolTrace"]), "正式紀錄經真實 MCP 確認")
    check(sql(f"SELECT count(*) FROM maintenance_records WHERE incident_id='{incident}';") == "1", "只建立一筆正式紀錄")
    check(sql(f"SELECT status FROM maintenance_incidents WHERE id='{incident}';") == "RESOLVED", "聊天正式紀錄不繞過交付確認")
    record_id = sql(f"SELECT id FROM maintenance_records WHERE incident_id='{incident}';")
    workflow = api("GET", f"/api/incidents/{incident}/workflow")
    api("POST", f"/api/incidents/{incident}/complete-delivery", {
        "recordId": record_id, "version": workflow["incident"]["version"],
        "clientRequestId": str(uuid.uuid4()), "deliveryConfirmation": {"confirmed": True},
    })
    check(sql(f"SELECT status FROM maintenance_incidents WHERE id='{incident}';") == "CLOSED", "交付確認後才結案")
    print("驗證帳號（將停用）：" + username, flush=True)
    print("驗證事件：" + sql(f"SELECT incident_no FROM maintenance_incidents WHERE id='{incident}';"), flush=True)
    print("驗證紀錄：" + sql(f"SELECT record_no FROM maintenance_records WHERE incident_id='{incident}';"), flush=True)
finally:
    try:
        api("POST", "/api/auth/logout")
    except Exception:
        pass
    sql(f"BEGIN; UPDATE app_users SET enabled=false,auth_version=auth_version+1,updated_at=now() WHERE id='{actor}' AND username='{username}'; INSERT INTO user_account_events(id,target_user_id,action,previous_enabled,new_enabled,created_at) SELECT '{uuid.uuid4()}',id,'UPDATE',true,false,now() FROM app_users WHERE id='{actor}'; COMMIT;")
    password = password_hash = None
