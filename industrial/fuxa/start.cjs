'use strict';

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
const { createRequire } = require('node:module');

const serverDir = process.cwd();
const appDataDir = path.join(serverDir, '_appdata');
const usersDbPath = path.join(appDataDir, 'users.fuxap.db');
const settingsPath = path.join(appDataDir, 'mysettings.json');
const nodeRedDir = path.join(appDataDir, 'node-red');
const sourceDir = __dirname;
const fuxaRequire = createRequire(path.join(serverDir, 'package.json'));

function fail(message) {
    console.error(`[FUXA 安全啟動] ${message}`);
    process.exit(1);
}

function requireSecret(name, minimumLength) {
    const value = process.env[name];
    if (!value || Array.from(value).length < minimumLength) {
        fail(`環境變數 ${name} 未設定或長度不足；請先在本機秘密檔設定，拒絕使用預設憑證啟動。`);
    }
    return value;
}

function readJsonFile(filePath) {
    try {
        return JSON.parse(fs.readFileSync(filePath, 'utf8'));
    } catch (error) {
        if (error.code === 'ENOENT') return {};
        throw new Error(`無法解析既有設定 ${path.basename(filePath)}，為保留資料而停止啟動。`);
    }
}

function writeJsonAtomically(filePath, value) {
    const temporaryPath = `${filePath}.${process.pid}.${crypto.randomBytes(6).toString('hex')}.tmp`;
    const contents = `${JSON.stringify(value, null, 2)}\n`;
    let created = false;
    try {
        const descriptor = fs.openSync(temporaryPath, 'wx', 0o600);
        created = true;
        fs.writeFileSync(descriptor, contents, 'utf8');
        fs.fsyncSync(descriptor);
        fs.closeSync(descriptor);
        fs.renameSync(temporaryPath, filePath);
        fs.chmodSync(filePath, 0o600);
    } catch (error) {
        if (created) {
            try { fs.unlinkSync(temporaryPath); } catch { /* 僅清理由本次啟動建立的暫存檔。 */ }
        }
        throw error;
    }
}

function ensureSecureSettings() {
    const jwtSecret = requireSecret('FUXA_SECRET_CODE', 48);
    requireSecret('INDUSTRIAL_SHARED_SECRET', 48);
    const settings = readJsonFile(settingsPath);
    if (!settings || Array.isArray(settings) || typeof settings !== 'object') {
        throw new Error('既有 FUXA 使用者設定不是 JSON 物件，為保留資料而停止啟動。');
    }

    Object.assign(settings, {
        secureEnabled: true,
        secureOnlyEditor: false,
        nodeRedEnabled: true,
        nodeRedAuthMode: 'secure',
        nodeRedUnsafeModules: false,
        swagger: false,
        swaggerEnabled: false,
        secretCode: jwtSecret,
    });
    writeJsonAtomically(settingsPath, settings);
}

function sqliteRun(database, sql, parameters = []) {
    return new Promise((resolve, reject) => {
        database.run(sql, parameters, function onRun(error) {
            if (error) reject(error);
            else resolve(this);
        });
    });
}

function sqliteGet(database, sql, parameters = []) {
    return new Promise((resolve, reject) => {
        database.get(sql, parameters, (error, row) => {
            if (error) reject(error);
            else resolve(row);
        });
    });
}

function sqliteAll(database, sql, parameters = []) {
    return new Promise((resolve, reject) => {
        database.all(sql, parameters, (error, rows) => {
            if (error) reject(error);
            else resolve(rows);
        });
    });
}

function openDatabase(sqlite3, filePath, flags) {
    return new Promise((resolve, reject) => {
        const database = new sqlite3.Database(filePath, flags, error => {
            if (error) reject(error);
            else resolve(database);
        });
    });
}

function closeDatabase(database) {
    return new Promise((resolve, reject) => {
        database.close(error => error ? reject(error) : resolve());
    });
}

async function inspectExistingUsersDatabase(sqlite3) {
    let database;
    try {
        database = await openDatabase(sqlite3, usersDbPath, sqlite3.OPEN_READONLY);
        const tables = await sqliteAll(database, "SELECT name FROM sqlite_master WHERE type = 'table'");
        const tableNames = new Set(tables.map(row => row.name));
        if (!tableNames.has('users') || !tableNames.has('roles')) {
            throw new Error('既有 FUXA 使用者資料庫缺少 users 或 roles 資料表；未修改資料。');
        }
        const administrator = await sqliteGet(database, 'SELECT username, groups FROM users WHERE groups = -1 LIMIT 1');
        if (!administrator) {
            throw new Error('既有 FUXA 使用者資料庫沒有管理者帳號；未修改資料。');
        }
    } finally {
        if (database) await closeDatabase(database);
    }
}

async function createInitialUsersDatabase(sqlite3, bcrypt) {
    const password = requireSecret('FUXA_ADMIN_PASSWORD', 20);
    if (Buffer.byteLength(password, 'utf8') > 72) {
        throw new Error('FUXA_ADMIN_PASSWORD 超過 FUXA bcrypt 支援的 72 位元組上限。');
    }

    const temporaryPath = path.join(appDataDir, `.users-bootstrap-${process.pid}-${crypto.randomBytes(8).toString('hex')}.db`);
    let temporaryCreated = false;
    let database;
    try {
        const descriptor = fs.openSync(temporaryPath, 'wx', 0o600);
        temporaryCreated = true;
        fs.closeSync(descriptor);

        database = await openDatabase(sqlite3, temporaryPath, sqlite3.OPEN_READWRITE);
        await sqliteRun(database, 'PRAGMA journal_mode = DELETE');
        await sqliteRun(database, 'PRAGMA synchronous = FULL');
        await sqliteRun(database, 'BEGIN IMMEDIATE');
        await sqliteRun(database, 'CREATE TABLE users (username TEXT PRIMARY KEY, fullname TEXT, password TEXT, groups INTEGER, info TEXT)');
        await sqliteRun(database, 'CREATE TABLE roles (name TEXT PRIMARY KEY, value TEXT)');
        await sqliteRun(
            database,
            'INSERT INTO users (username, fullname, password, groups, info) VALUES (?, ?, ?, ?, ?)',
            ['admin', 'Administrator Account', bcrypt.hashSync(password, 10), -1, null],
        );
        await sqliteRun(database, 'COMMIT');
        await closeDatabase(database);
        database = null;
        fs.chmodSync(temporaryPath, 0o600);
        fs.renameSync(temporaryPath, usersDbPath);
        temporaryCreated = false;
        console.log('[FUXA 安全啟動] 已使用環境變數建立首次管理者帳號。');
    } catch (error) {
        if (database) {
            try { await sqliteRun(database, 'ROLLBACK'); } catch { /* 忽略回滾失敗並保留原始錯誤。 */ }
            try { await closeDatabase(database); } catch { /* 忽略關閉失敗並保留原始錯誤。 */ }
        }
        if (temporaryCreated) {
            try { fs.unlinkSync(temporaryPath); } catch { /* 僅移除本次建立的暫存資料庫。 */ }
        }
        throw new Error('建立首次 FUXA 管理者資料庫失敗；正式資料未覆寫。');
    }
}

async function ensureInitialAdmin() {
    const sqlite3 = fuxaRequire('sqlite3').verbose();
    const bcrypt = fuxaRequire('bcryptjs');
    fs.mkdirSync(appDataDir, { recursive: true, mode: 0o700 });

    if (fs.existsSync(usersDbPath)) {
        await inspectExistingUsersDatabase(sqlite3);
        return;
    }

    await createInitialUsersDatabase(sqlite3, bcrypt);
}

function ensureInitialNodeRedFlow() {
    fs.mkdirSync(nodeRedDir, { recursive: true, mode: 0o700 });
    const destination = path.join(nodeRedDir, 'flows.json');
    const source = path.join(sourceDir, 'flows.json');
    if (!fs.existsSync(destination) && fs.existsSync(source)) {
        fs.copyFileSync(source, destination, fs.constants.COPYFILE_EXCL);
        fs.chmodSync(destination, 0o600);
        console.log('[FUXA 安全啟動] 已安裝首次內嵌 Node-RED flow。');
    }
    require('./upgrade-alarm-clear.cjs')(destination);
    require('./upgrade-restore-guard.cjs')(destination);
    require('./upgrade-control-receipts.cjs')(destination);
}

function projectHasUserContent(project) {
    if (!project || typeof project !== 'object' || Array.isArray(project)) return true;
    const allowedKeys = new Set([
        'version', 'server', 'devices', 'hmi', 'charts', 'graphs', 'alarms', 'recipes',
        'notifications', 'scripts', 'reports', 'texts', 'languages', 'plugin', 'mapsLocations',
        'clientAccess', 'ar', 'name',
    ]);
    if (Object.keys(project).some(key => !allowedKeys.has(key))) return true;
    if (project.name) return true;

    const devices = project.devices && typeof project.devices === 'object' ? project.devices : {};
    const nonServerDevices = Object.entries(devices).filter(([id, device]) => {
        if (id === '0' && device?.type === 'FuxaServer') return false;
        return true;
    });
    if (nonServerDevices.length) return true;

    const server = project.server || devices['0'];
    if (server && (server.type !== 'FuxaServer' || Object.keys(server.tags || {}).length > 0)) return true;

    const hmi = project.hmi || {};
    if (Object.keys(hmi).some(key => key !== 'views' && key !== 'layout')) return true;
    if (Array.isArray(hmi.views) && hmi.views.length > 0) return true;
    if (hmi.layout && Object.keys(hmi.layout).length > 0) return true;

    for (const key of ['charts', 'graphs', 'alarms', 'recipes', 'notifications', 'scripts', 'reports', 'texts', 'plugin', 'mapsLocations']) {
        if (Array.isArray(project[key]) && project[key].length > 0) return true;
        if (project[key] && !Array.isArray(project[key]) && Object.keys(project[key]).length > 0) return true;
    }
    return false;
}

async function requestJson(url, method, body, token) {
    const headers = { accept: 'application/json' };
    if (body !== undefined) headers['content-type'] = 'application/json';
    if (token) headers['x-access-token'] = token;
    const response = await fetch(url, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: AbortSignal.timeout(5000),
    });
    const text = await response.text();
    let json;
    try { json = text ? JSON.parse(text) : null; } catch { json = null; }
    return { status: response.status, json };
}

async function initializeProjectIfBlank() {
    const projectPath = path.join(sourceDir, 'project.json');
    const markerPath = path.join(appDataDir, '.smartline-project-initialized');
    if (fs.existsSync(markerPath) || !fs.existsSync(projectPath)) return;

    let projectDefinition;
    try {
        projectDefinition = JSON.parse(fs.readFileSync(projectPath, 'utf8'));
    } catch {
        console.warn('[FUXA 安全啟動] 原生 HMI 專案檔無法解析；保留現有 FUXA 專案，需由管理者檢查匯入檔。');
        return;
    }

    const password = process.env.FUXA_ADMIN_PASSWORD;
    if (!password) return;
    const portValue = readJsonFile(settingsPath).uiPort || 1881;
    const port = Number(portValue);
    if (!Number.isInteger(port) || port < 1 || port > 65535) return;
    const baseUrl = `http://127.0.0.1:${port}`;

    let ready = false;
    for (let attempt = 0; attempt < 60; attempt += 1) {
        try {
            const response = await requestJson(`${baseUrl}/api/version`, 'GET');
            if (response.status === 200) {
                ready = true;
                break;
            }
        } catch { /* FUXA 啟動期間暫時無法連線。 */ }
        await new Promise(resolve => setTimeout(resolve, 1000));
    }
    if (!ready) {
        console.warn('[FUXA 安全啟動] 專案初始化檢查逾時；FUXA 程序仍會繼續啟動。');
        return;
    }

    try {
        const signIn = await requestJson(`${baseUrl}/api/signin`, 'POST', { username: 'admin', password });
        const token = signIn.json?.data?.token;
        if (signIn.status !== 200 || !token) {
            console.warn('[FUXA 安全啟動] 未以目前環境憑證登入；跳過自動匯入並保留現有專案。');
            return;
        }

        const current = await requestJson(`${baseUrl}/api/project`, 'GET', undefined, token);
        if (current.status !== 200 || projectHasUserContent(current.json)) {
            if (current.status === 200) {
                fs.writeFileSync(markerPath, 'existing-project-preserved\n', { mode: 0o600, flag: 'wx' });
            }
            console.log('[FUXA 安全啟動] 已保留既有原生專案；不執行覆寫匯入。');
            return;
        }

        const imported = await requestJson(`${baseUrl}/api/project`, 'POST', projectDefinition, token);
        if (imported.status >= 200 && imported.status < 300) {
            fs.writeFileSync(markerPath, 'initial-project-imported\n', { mode: 0o600, flag: 'wx' });
            console.log('[FUXA 安全啟動] 已匯入首次原生 HMI 專案。');
        } else {
            console.warn(`[FUXA 安全啟動] 原生 HMI 自動匯入回覆 HTTP ${imported.status}；保留專案資料。`);
        }
    } catch {
        console.warn('[FUXA 安全啟動] 原生 HMI 專案檢查未完成；FUXA 程序仍會繼續啟動。');
    }
}

async function start() {
    if (!fs.existsSync(path.join(serverDir, 'main.js')) || !fs.existsSync(path.join(serverDir, 'package.json'))) {
        fail('啟動目錄不是官方 FUXA server 工作目錄；請確認固定 image 的工作路徑。');
    }

    try {
        ensureSecureSettings();
        await ensureInitialAdmin();
        ensureInitialNodeRedFlow();
    } catch (error) {
        fail(error.message);
    }

    const child = spawn(process.execPath, ['main.js'], { cwd: serverDir, stdio: 'inherit' });
    child.once('error', error => fail(`無法啟動 FUXA：${error.message}`));
    child.once('exit', (code, signal) => {
        process.exitCode = code ?? (signal ? 1 : 0);
    });

    for (const signal of ['SIGINT', 'SIGTERM']) {
        process.once(signal, () => {
            if (!child.killed) child.kill(signal);
        });
    }

    initializeProjectIfBlank().catch(() => {
        console.warn('[FUXA 安全啟動] HMI 專案自動初始化發生錯誤；FUXA 程序仍會繼續執行。');
    });
}

start().catch(error => fail(error.message));
