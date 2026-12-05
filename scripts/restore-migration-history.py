#!/usr/bin/env python3
"""找回原始 migration；不執行 SQL、不修改 Flyway 歷史、不刪除資料。"""
import argparse
import pathlib
import re
import subprocess
import sys
import uuid
import zipfile
import zlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
MIGRATION = ROOT / "backend/src/main/resources/db/migration"
REL = MIGRATION.relative_to(ROOT).as_posix()
BRANCH = "feature/maintenance-workflow-refinement"
REPO = "liujiawei-tw/smartline-ops"
EXPECTED = [
    ("V1__core_schema.sql", -1192436582),
    ("V2__indexes_and_constraints.sql", 462218713),
    ("V3__industrial_run_registry.sql", 183697103),
    ("V4__user_management.sql", -1538098756),
    ("V5__chat_diagnosis_occurrence.sql", 1893353072),
    ("V6__incident_bound_maintenance_drafts.sql", -1136583295),
    ("V7__maintenance_workspace.sql", -561526161),
    ("V8__permanent_account_deletion.sql", -391326359),
    ("V9__canonical_maintenance_drafts.sql", -1881007564),
    ("V10__maintenance_workflow_v3.sql", 1478361309),
    ("V11__equipment_maintenance_requests.sql", -1525832317),
    ("V12__chat_message_requests.sql", -994557346),
    ("V13__pending_equipment_reports.sql", -1932596972),
]
OLD = "V11__pending_equipment_reports.sql"
TARGETS = dict(EXPECTED[-3:])
FOUND = {}

def run(*args, check=True):
    return subprocess.run(args, cwd=ROOT, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, check=check)

def git(*args, check=True):
    return run("git", *args, check=check)

def lines(result):
    return result.stdout.decode("utf-8", errors="replace").splitlines()

def checksum(raw):
    # Flyway 的 SQL checksum 使用 UTF-8 各行內容（不含行尾與首行 BOM）。
    text = raw.decode("utf-8-sig")
    value = zlib.crc32("".join(re.split(r"\r\n|\n|\r", text)).encode("utf-8"))
    return value - 2**32 if value >= 2**31 else value

def offer(name, raw, source):
    if name not in TARGETS or name in FOUND:
        return
    try:
        actual = checksum(raw)
    except UnicodeDecodeError:
        return
    if actual == TARGETS[name]:
        FOUND[name] = (raw, source)
        print(f"找到 {name}: {source} (checksum {actual})", flush=True)

def check_history(proposed=None):
    files = {p.name: p.read_bytes() for p in MIGRATION.glob("V*__*.sql")}
    if proposed is not None:
        files.pop(OLD, None)
        files.update(proposed)
    expected = dict(EXPECTED)
    errors = []
    for name, wanted in EXPECTED:
        if name not in files:
            errors.append(f"缺少 {name}")
        elif checksum(files[name]) != wanted:
            errors.append(f"{name}: checksum {checksum(files[name])} != {wanted}")
    for name in files:
        if name not in expected:
            # 未來 V14+ 可正常新增；禁止 V1-V13 同版本的第二份 migration。
            match = re.match(r"V(\d+)__", name)
            if not match or int(match[1]) <= 13:
                errors.append(f"非預期歷史 migration: {name}")
    if errors:
        raise RuntimeError("Migration 歷史不符:\n" + "\n".join(errors))
    print("PASS: V1-V13 檔名、版本及 checksum 均與使用者資料庫歷史一致。", flush=True)

def scan_git():
    refs = lines(git("rev-list", "--all", "--reflog"))
    # Stash 的 untracked 父提交及未被分支引用的歷史也可包含原始 SQL。
    stash = lines(git("stash", "list", "--format=%H"))
    for sha in stash:
        refs.extend([sha, sha + "^2", sha + "^3"])
    fsck = git("fsck", "--full", "--no-reflogs", "--unreachable", "--no-progress", check=False)
    refs.extend(m.group(1) for line in lines(fsck)
                if (m := re.fullmatch(r"(?:unreachable|dangling) commit ([0-9a-f]{40,64})", line)))
    checked = set()
    for ref in dict.fromkeys(refs):
        for name in TARGETS:
            if name in FOUND:
                continue
            path = REL + "/" + name
            result = git("rev-parse", "--verify", ref + ":" + path, check=False)
            if result.returncode:
                continue
            blob = result.stdout.decode("ascii").strip()
            if (name, blob) in checked:
                continue
            checked.add((name, blob))
            result = git("cat-file", "blob", blob, check=False)
            if result.returncode == 0:
                offer(name, result.stdout, "git " + ref)
        if len(FOUND) == len(TARGETS):
            return

def scan_jar(path, source):
    try:
        with zipfile.ZipFile(path) as jar:
            for name in TARGETS:
                if name in FOUND:
                    continue
                for prefix in ("BOOT-INF/classes/db/migration/", "db/migration/"):
                    entry = prefix + name
                    if entry in jar.namelist():
                        offer(name, jar.read(entry), source)
    except (OSError, zipfile.BadZipFile):
        pass

def scan_local():
    for name in TARGETS:
        for path in (MIGRATION / name, ROOT / "backend/target/classes/db/migration" / name):
            if path.is_file():
                offer(name, path.read_bytes(), str(path.relative_to(ROOT)))
    old = MIGRATION / OLD
    if old.is_file():
        offer("V13__pending_equipment_reports.sql", old.read_bytes(), REL + "/" + OLD)
    for jar in (ROOT / "backend/target").glob("*.jar"):
        scan_jar(jar, str(jar.relative_to(ROOT)))

def scan_docker():
    # 僅搜尋本專案 backend 容器及本專案已標記的本機映像，不 pull、不啟動容器。
    try:
        containers = lines(run("docker", "ps", "-aq",
                               "--filter", "label=com.docker.compose.project=smartline-ops",
                               "--filter", "label=com.docker.compose.service=backend", check=False))
        images = lines(run("docker", "image", "ls", "-q",
                           "--filter", "label=com.docker.compose.project=smartline-ops",
                           "--filter", "label=com.docker.compose.service=backend", check=False))
        images += lines(run("docker", "image", "ls", "-q", "smartline-ops-backend", check=False))
        images += lines(run("docker", "image", "ls", "-q", "ghcr.io/liujiawei-tw/smartline-ops-backend", check=False))
    except OSError:
        return
    temp = ROOT / "data" / ("migration-recovery-" + uuid.uuid4().hex + ".jar")
    temp.parent.mkdir(exist_ok=True)
    def copy_jar(container, source):
        result = run("docker", "cp", container + ":/app/app.jar", str(temp), check=False)
        try:
            if result.returncode == 0 and temp.is_file():
                scan_jar(temp, source)
        finally:
            temp.unlink(missing_ok=True)
    for container in dict.fromkeys(containers):
        copy_jar(container, "本機 backend 容器 " + container)
        if len(FOUND) == len(TARGETS):
            return
    for image in dict.fromkeys(images):
        result = run("docker", "create", "--entrypoint", "/bin/true", image, check=False)
        if result.returncode:
            continue
        container = result.stdout.decode("ascii").strip()
        try:
            copy_jar(container, "本機 backend 映像 " + image)
        finally:
            # 只移除本程序剛建立、從未啟動的臨時容器；不碰現有服務、映像或 volume。
            run("docker", "rm", container, check=False)
        if len(FOUND) == len(TARGETS):
            return

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify-only", action="store_true")
    parser.add_argument("--publish", action="store_true", help="成功還原後提交並正常推送指定分支")
    args = parser.parse_args()
    if args.verify_only:
        check_history()
        return
    if lines(git("branch", "--show-current")) != [BRANCH]:
        raise RuntimeError("請先切換至指定功能分支。")
    if lines(git("status", "--porcelain")):
        raise RuntimeError("工作樹有未提交內容；不覆蓋、不自動 stash。")
    origin = git("remote", "get-url", "origin").stdout.decode().strip()
    if not re.fullmatch(r"(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)" + REPO + r"(?:\.git)?/?", origin, re.IGNORECASE):
        raise RuntimeError("origin 不是指定 SmartLine-Ops repository。")
    head = git("rev-parse", "HEAD").stdout.decode().strip()
    remote = lines(git("ls-remote", "origin", "refs/heads/" + BRANCH))
    if len(remote) != 1 or remote[0].split()[0] != head:
        raise RuntimeError("本機 HEAD 不等於遠端分支，請先 fast-forward pull。")
    scan_local()
    if len(FOUND) < len(TARGETS):
        scan_git()
    if len(FOUND) < len(TARGETS):
        scan_docker()
    missing = [name for name in TARGETS if name not in FOUND]
    if missing:
        raise RuntimeError("沒有找到 checksum 相符的原始檔：" + ", ".join(missing)
                           + "。未修改任何 migration 或資料庫；保留本機 stash、舊 JAR／映像。")
    proposed = {name: item[0] for name, item in FOUND.items()}
    check_history(proposed)
    # 所有原始檔與 V1-V13 checksum 確認後才修改工作樹。
    for name, raw in proposed.items():
        path = MIGRATION / name
        if not path.is_file() or path.read_bytes() != raw:
            path.write_bytes(raw)
    (MIGRATION / OLD).unlink(missing_ok=True)
    check_history()
    if not args.publish:
        print("已還原本機 SQL；未提交或推送。")
        return
    status_path = ROOT / "docs/IMPLEMENTATION_STATUS.md"
    note = ("\n\n### Migration 歷史原文已還原\n"
            "- 本機 recovery 程序從 Git／建置產物找回原始 V11、V12、V13，"
            "V1-V13 檔名與 Flyway checksum 均通過與已知資料庫歷史比對。\n"
            "- 未修改 flyway_schema_history、未執行任何 SQL、未刪除資料；"
            "實際 Flyway 啟動與本機後端運作仍須驗證。\n")
    if "### Migration 歷史原文已還原" not in status_path.read_text(encoding="utf-8"):
        with status_path.open("a", encoding="utf-8") as handle:
            handle.write(note)
    allowed = {REL + "/" + name for name in TARGETS} | {REL + "/" + OLD, "docs/IMPLEMENTATION_STATUS.md"}
    # 已確認工作樹起初乾淨；僅 stage 本次已修改的明確路徑。
    changed = set(lines(git("diff", "--name-only", "--no-renames"))) | set(lines(git("ls-files", "--others", "--exclude-standard")))
    if changed - allowed:
        raise RuntimeError("發現本次範圍外變更，停止提交與推送。")
    if not changed:
        print("歷史已一致，無需新提交。")
        return
    git("add", "--", *sorted(changed))
    staged = set(lines(git("diff", "--cached", "--name-only", "--no-renames")))
    if staged != changed:
        raise RuntimeError("暫存範圍不符，停止提交。")
    git("diff", "--cached", "--check")
    git("commit", "-m", "fix(db): restore original V11-V13 migration history")
    git("push", "origin", "HEAD:refs/heads/" + BRANCH)
    print("已推送：" + git("rev-parse", "--short", "HEAD").stdout.decode().strip())
    print("下一步：重新建置本機 backend，由 Flyway 正常驗證；本程序未更動資料庫。")

if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as exc:
        print("指令失敗：" + " ".join(str(x) for x in exc.cmd), file=sys.stderr)
        print(exc.stderr.decode("utf-8", errors="replace"), file=sys.stderr)
        sys.exit(1)
    except (RuntimeError, OSError, UnicodeError) as exc:
        print(str(exc), file=sys.stderr)
        sys.exit(1)
