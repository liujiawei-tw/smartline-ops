"""隔離 CI 真實 React + Spring Boot + PostgreSQL + 模擬設備瀏覽器驗收。
不使用 production、mock API、固定報告回覆或外部 Gemini 金鑰。
執行前 CI 必須已啟動四個服務。產生截圖與逐項結果；不將未執行的 AI/語音列 PASS。
"""
import json
import pathlib
import secrets
import subprocess
import time
import uuid
import os
import bcrypt
from playwright.sync_api import sync_playwright, expect

if os.environ.get("GITHUB_ACTIONS") != "true":
    raise SystemExit("僅供隔離 GitHub Actions 執行；不在使用者既有資料庫建立 QA 帳號或事件。")

BASE = "http://127.0.0.1:18080"
OUT = pathlib.Path("qa-artifacts")
OUT.mkdir(exist_ok=True)
checks = []
errors = []
password = "".join(secrets.choice("ABCDEFGHJKLMNPQRSTUVWXYZ23456789") for _ in range(4))
print("::add-mask::" + password)

def check(condition, label):
    if not condition:
        checks.append({"task":label,"status":"FAIL"})
        raise AssertionError(label)
    checks.append({"task":label,"status":"PASS"})
    print("PASS: " + label, flush=True)

def sql(statement):
    result = subprocess.run(["docker","compose","exec","-T","db","psql","-X","-U","smartline_ops","-d","smartline_ops","-v","ON_ERROR_STOP=1","-At"],input=statement,text=True,capture_output=True,encoding="utf-8")
    if result.returncode:
        raise RuntimeError("隔離資料庫 fixture 無法建立")
    return result.stdout.strip()

def fixture(role):
    actor = str(uuid.uuid4())
    name = "qa_fluid_" + role.lower() + "_" + uuid.uuid4().hex[:8]
    digest = bcrypt.hashpw(password.encode(), bcrypt.gensalt()).decode()
    sql(f"BEGIN; INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{name}','{digest}','{role}',true,now()); INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','{role}',true,now()); COMMIT;")
    return name

def api(page,path):
    response=page.request.get(BASE+path)
    check(response.ok,"GET "+path.split("?")[0])
    return response.json()

def visit(page,path,selector,label):
    page.goto(BASE+path,wait_until="domcontentloaded")
    page.locator(selector).first.wait_for(state="visible",timeout=30000)
    page.locator(".startup-state").wait_for(state="hidden",timeout=30000)
    check(not page.url.endswith("/login"),label+"：已登入")
    check(page.locator(selector).first.is_visible(),label+"：實際頁面渲染")
    check(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth+2"),label+"：無整頁水平溢位")
    page.screenshot(path=str(OUT/(label+".png")),full_page=True,animations="disabled")

def log_in(browser,role,name):
    context=browser.new_context(viewport={"width":1440,"height":900},locale="zh-TW")
    page=context.new_page()
    page.on("pageerror",lambda error:errors.append(str(error)))
    page.goto(BASE+"/login",wait_until="domcontentloaded")
    page.locator("#username").fill(name)
    page.locator("#password").fill(password)
    if role=="ADMIN":
        page.screenshot(path=str(OUT/"login-desktop.png"),animations="disabled")
        page.get_by_role("button",name="顯示",exact=True).click()
        check(page.locator("#password").get_attribute("type")=="text","登入密碼顯示切換")
        page.get_by_role("button",name="隱藏",exact=True).click()
    page.get_by_role("button",name="登入",exact=True).click()
    home={"ADMIN":"/overview","ENGINEER":"/workspace","OPERATOR":"/monitoring"}[role]
    expect(page).to_have_url(BASE+home,timeout=30000)
    check(api(page,"/api/auth/me")["role"]==role,role+" 真實登入與首頁")
    return context,page

def inspect_routes(page,role,routes):
    for width,height in [(1440,900),(1024,768),(390,844)]:
        page.set_viewport_size({"width":width,"height":height})
        for path,selector,name in routes:
            visit(page,path,selector,f"{role}-{name}-{width}")

def main():
    accounts={role:fixture(role) for role in ("ADMIN","ENGINEER","OPERATOR")}
    # 首位管理員建立前，SeedDataLoader 會依法略過匯入；隔離 CI 建好帳號後必須重啟，
    # 並等待真實資料交易提交。不能用空設備清單或假資料掩蓋初始化問題。
    subprocess.run(["docker","compose","restart","backend"], check=True)
    deadline=time.monotonic()+180
    while time.monotonic()<deadline:
        if sql("SELECT count(*) FROM equipment")=="6":
            # 不只等待資料列，還要確認重啟後 API 可用。
            try:
                from urllib.request import urlopen
                with urlopen(BASE+"/api/auth/csrf", timeout=3) as response:
                    if response.status == 200:
                        break
            except (OSError, ValueError):
                pass
        time.sleep(2)
    else:
        subprocess.run(["docker","compose","logs","--no-color","--tail=120","backend"], check=False)
        check(False,"真實種子資料初始化完成")
    check(sql("SELECT count(*) FROM production_lines")=="2","真實種子產線初始化完成")
    check(sql("SELECT count(*) FROM knowledge_documents")=="30","真實種子文件登記完成")
    with sync_playwright() as p:
        browser=p.chromium.launch()
        contexts={}
        try:
            for role,name in accounts.items():
                contexts[role]=log_in(browser,role,name)
            admin=contexts["ADMIN"][1];eng=contexts["ENGINEER"][1];op=contexts["OPERATOR"][1]
            lines=api(admin,"/api/lines")
            devices=[device for line in lines["lines"] for device in line["equipment"]]
            check(len(devices)>0,"真實種子設備")
            all_incidents=api(admin,"/api/incidents?page=0&size=100&statusGroup=ACTIVE")
            busy={item["equipmentCode"] for item in all_incidents["items"]}
            device=next((item for item in devices if item["code"] not in busy),None)
            check(device is not None,"具備可獨立報修的模擬設備")
            code=device["code"]
            equipment_path="/equipment/"+code
            historical=api(admin,"/api/incidents?page=0&size=1&statusGroup=CLOSED")["items"]
            check(bool(historical),"已有真實歷史事件")
            hist_path="/maintenance/"+historical[0]["id"]+"?tab=reports"

            inspect_routes(admin,"admin",[
                ("/overview",".fluid-plant","overview"),("/monitoring",".fluid-plant","monitoring"),
                ("/workspace",".management-workspace","management"),("/maintenance",".fluid-record-directory","records"),
                (hist_path,".fluid-history-detail","record-detail"),("/knowledge",".fluid-library","knowledge"),
                ("/users",".fluid-users","users"),("/simulator",".fluid-simulator","simulator"),
                ("/assistant",".fluid-assistant","assistant"),(equipment_path,".fluid-equipment-detail","equipment")
            ])
            inspect_routes(eng,"engineer",[
                ("/workspace",".workspace-home","work"),("/monitoring",".fluid-plant","monitoring"),
                (equipment_path,".fluid-equipment-detail","equipment"),("/assistant",".fluid-assistant","assistant"),
                ("/maintenance",".fluid-record-directory","records"),(hist_path,".fluid-history-detail","record-detail"),
                ("/knowledge",".fluid-library","knowledge"),("/simulator",".fluid-simulator","simulator")
            ])
            inspect_routes(op,"operator",[
                ("/monitoring",".fluid-field","field"),(equipment_path,".fluid-equipment-detail","equipment"),
                ("/maintenance?mine=1",".fluid-my-requests","my-requests"),("/maintenance",".fluid-record-directory","records"),
                ("/assistant",".fluid-assistant","assistant"),("/knowledge",".fluid-library","knowledge")
            ])
            # 管理操作：搜尋文件與開合匯入、建立實際 QA 帳號、選取模擬設備。
            admin.set_viewport_size({"width":1440,"height":900})
            visit(admin,"/knowledge",".fluid-library","admin-knowledge-interaction")
            admin.get_by_role("button",name="匯入文件",exact=True).click()
            expect(admin.locator("#knowledge-file")).to_be_visible()
            admin.get_by_role("button",name="收合匯入",exact=True).click()
            expect(admin.locator("#knowledge-file")).to_have_count(0)
            with admin.expect_response(lambda response:"/api/knowledge/documents?" in response.url and "q=zzqa" in response.url,timeout=15000) as query:
                admin.get_by_role("searchbox").fill("zzqa")
            check(query.value.ok and query.value.json()["totalElements"]==0,"完整文件庫搜尋查無資料")
            admin.get_by_role("searchbox").fill("")
            visit(admin,"/users",".fluid-users","admin-users-interaction")
            admin.get_by_role("button",name="新增使用者",exact=True).click()
            admin.locator("#new-user-username").fill("qa_ui_"+uuid.uuid4().hex[:8])
            admin.locator("#managed-user-password").fill(password)
            admin.locator("#managed-user-password-confirmation").fill(password)
            with admin.expect_response(lambda response:response.request.method=="POST" and response.url.endswith("/api/admin/users"),timeout=15000) as created:
                admin.get_by_role("button",name="建立使用者",exact=True).click()
            check(created.value.ok,"管理員透過真實 UI 建立帳號")
            visit(admin,"/simulator",".fluid-simulator","admin-simulator-interaction")
            admin.get_by_role("button",name="設備警報",exact=True).click()
            expect(admin.locator(".fluid-sim-machine").first).to_be_visible()
            admin.locator(".fluid-sim-machine").first.click()
            check(admin.locator(".fluid-sim-machine[aria-pressed=true]").count()==1,"模擬設備選擇互斥")

            # 操作員：無管理權限，透過真實設備頁提交，工程師在同一事件累積工作及核對。
            op.goto(BASE+"/users");expect(op.get_by_role("heading",name="沒有此頁面的存取權限")).to_be_visible()
            check(True,"OPERATOR 使用者管理頁拒絕存取")
            op.goto(BASE+"/simulator");expect(op.get_by_role("heading",name="沒有此頁面的存取權限")).to_be_visible()
            check(True,"OPERATOR 模擬控制頁拒絕存取")
            visit(op,equipment_path,".fluid-equipment-detail","operator-report-entry")
            op.get_by_role("button",name="補充／回報現場觀察",exact=True).click()
            op.locator("#equipment-request-description").fill("隔離瀏覽器 QA：設備有異常聲音，請協助檢查。")
            with op.expect_response(lambda response:response.request.method=="POST" and response.url.endswith("/api/maintenance/requests"),timeout=30000) as reported:
                op.get_by_role("button",name="送出報修",exact=True).click()
            check(reported.value.ok,"操作員報修 API 成功")
            incident=reported.value.json().get("incident")
            check(bool(incident and incident.get("id")),"報修產生實際事件")
            incident_id=incident["id"]
            visit(op,"/maintenance?mine=1",".fluid-my-requests","operator-my-report")
            expect(op.locator(".fluid-request-row").filter(has_text=incident["incidentNo"])).to_be_visible(timeout=30000)
            op.locator(".fluid-request-row").filter(has_text=incident["incidentNo"]).click()
            expect(op.locator(".fluid-progress-detail")).to_be_visible()
            check(not op.get_by_role("button",name="接手處理",exact=True).count(),"操作員進度不呈現工程控制")

            eng.set_viewport_size({"width":1440,"height":900})
            task="/workspace/"+incident_id
            visit(eng,task,".fluid-desk","engineer-task")
            accept=eng.get_by_role("button",name="接手處理",exact=True)
            if not accept.count():
                accept=eng.get_by_role("button",name="確認關聯新警報並接手",exact=True)
            accept.click(timeout=15000)
            note="隔離瀏覽器 QA：確認原因為軸承卡死。已檢查軸承，仍待測試。"
            eng.locator("#workspace-note").fill(note,timeout=30000)
            eng.get_by_role("button",name="核對維修成果",exact=True).click()
            expect(eng.locator("#rcf-action")).to_have_value(note,timeout=30000)
            check(True,"未送出文字先保存，再帶入同一成果正文")
            expect(eng.locator(".fluid-cause-summary")).to_contain_text("軸承卡死",timeout=15000)
            check(True,"從正文擷取原因")
            eng.set_viewport_size({"width":390,"height":844})
            eng.locator(".fluid-task-dock").get_by_role("button",name="設備",exact=False).click()
            expect(eng.locator(".fluid-equipment-pane")).to_be_visible()
            eng.locator(".fluid-task-dock").get_by_role("button",name="成果",exact=True).click()
            expect(eng.locator("#rcf-action")).to_have_value(note)
            check(True,"手機檢視切換保留正文")
            eng.locator('input[name="report-result"][value="PARTIAL"]').check()
            check(eng.locator("#rcf-cause-text").count()==0,"無獨立原因輸入欄位")
            check(eng.get_by_role("button",name="確認此原因",exact=True).count()==0,"無重複確認原因步驟")
            revised=note+" 已留下後續追蹤。"
            eng.locator("#rcf-action").fill(revised)
            eng.screenshot(path=str(OUT/"engineer-report-mobile.png"),full_page=True,animations="disabled")
            with eng.expect_response(lambda response:response.request.method=="POST" and "/api/maintenance/drafts/" in response.url and response.url.endswith("/confirm"),timeout=30000) as confirmed:
                eng.get_by_role("button",name="儲存本次處理紀錄",exact=True).click(timeout=15000)
            check(confirmed.value.ok,"正式維修紀錄確認 API 成功")
            record=confirmed.value.json()
            if record.get("confirmation") and record["confirmation"].get("record"):
                record=record["confirmation"]["record"]
            check(record.get("actionTaken","").strip()==revised.strip(),"正式 MR 與眼前正文一致")
            check(record.get("result")=="PARTIAL","未排除仍保留維修事件")
            check(record.get("confirmedCause")=="軸承卡死" and record.get("causeStatus")=="CONFIRMED","正式 MR 原因直接由正文帶入")
            workflow=api(eng,"/api/incidents/"+incident_id+"/workflow")
            check(workflow["incident"]["status"]=="IN_REPAIR","部分完成不可錯誤結案")
            visit(eng,"/maintenance/"+incident_id+"?tab=reports&record="+record["id"],".fluid-record-detail","engineer-saved-report")
            expect(eng.locator(".report-copy").filter(has_text=revised)).to_be_visible()
            check(not errors,"所有瀏覽器操作無未處理 JavaScript 例外")
        finally:
            for role,(_,page) in contexts.items():
                try:page.screenshot(path=str(OUT/(role+"-last.png")),full_page=True,animations="disabled")
                except Exception:pass
            browser.close()

try:
    main()
finally:
    (OUT/"results.json").write_text(json.dumps({"checks":checks,"pageErrors":errors,"notRun":["Gemini 真實回答及 AI 整理","語音實機與麥克風權限","真人使用者可用性與示意圖主觀比較","正式 VPS"]},ensure_ascii=False,indent=2),encoding="utf-8")
