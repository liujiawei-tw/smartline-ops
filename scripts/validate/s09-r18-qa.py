"""S09 瀏覽器隔離帳號建立與停用；只處理本腳本 qa_s09r18_ 前綴帳號。"""
import argparse
import bcrypt
import secrets
import subprocess
import uuid

PREFIX = "qa_s09r18_"

def sql(statement):
    result = subprocess.run(["docker", "compose", "exec", "-T", "db", "psql", "-U", "smartline_ops", "-d", "smartline_ops", "-v", "ON_ERROR_STOP=1", "-At"],
                            input=statement, text=True, capture_output=True, encoding="utf-8")
    if result.returncode:
        raise RuntimeError("S09 隔離 QA 資料庫操作失敗；省略含憑證的 SQL。")
    return result.stdout.strip()

parser = argparse.ArgumentParser()
parser.add_argument("action", choices=["start", "finish", "status"])
parser.add_argument("run", nargs="?")
args = parser.parse_args()

if args.action == "start":
    run = uuid.uuid4().hex[:8]
    password = "".join(secrets.choice("abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789") for _ in range(14))
    for role in ("ADMIN", "ENGINEER", "OPERATOR"):
        actor = str(uuid.uuid4())
        username = f"{PREFIX}{run}_{role.lower()}"
        digest = bcrypt.hashpw(password.encode(), bcrypt.gensalt()).decode()
        sql(f"BEGIN; INSERT INTO app_users(id,username,password_hash,role,enabled,created_at) VALUES ('{actor}','{username}','{digest}','{role}',true,now()); "
            f"INSERT INTO user_account_events(id,target_user_id,action,new_role,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','CREATE','{role}',true,now()); COMMIT;")
        print(f"{role}={username}")
    print(f"RUN={run}")
    print(f"PASSWORD={password}")
elif args.action == "finish":
    if not args.run or not all(c in "0123456789abcdef" for c in args.run) or len(args.run) != 8:
        raise ValueError("需要 start 回傳的八位 run ID。")
    users = sql(f"SELECT id,username FROM app_users WHERE username LIKE '{PREFIX}{args.run}_%' AND enabled=true;").splitlines()
    for row in users:
        actor, username = row.split("|", 1)
        if username not in {f"{PREFIX}{args.run}_{role}" for role in ("admin", "engineer", "operator")}:
            raise RuntimeError("發現不屬於本次 S09 的帳號，停止處理。")
        sql(f"BEGIN; UPDATE app_users SET enabled=false,auth_version=auth_version+1,updated_at=now() WHERE id='{actor}' AND enabled=true; "
            f"INSERT INTO user_account_events(id,target_user_id,action,previous_enabled,new_enabled,created_at) VALUES ('{uuid.uuid4()}','{actor}','UPDATE',true,false,now()); COMMIT;")
        print(f"DISABLED={username}")
elif args.action == "status":
    if not args.run or not all(c in "0123456789abcdef" for c in args.run) or len(args.run) != 8:
        raise ValueError("需要 start 回傳的八位 run ID。")
    print(sql(f"SELECT username,role,enabled,auth_version FROM app_users WHERE username LIKE '{PREFIX}{args.run}_%' ORDER BY username;"))
