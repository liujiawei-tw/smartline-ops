import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import upgradeControlReceipts from './upgrade-control-receipts.cjs';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const specificationDir = path.resolve(scriptDir, '../../synthetic-data/specification');
const namespace = Buffer.from('88c9f352bd214e25ab49dc737f5b5f09', 'hex');

function readJson(name) {
    return JSON.parse(fs.readFileSync(path.join(specificationDir, name), 'utf8'));
}

function stableUuid(name, prefix = '') {
    const digest = crypto.createHash('sha1').update(namespace).update(name).digest();
    digest[6] = (digest[6] & 0x0f) | 0x50;
    digest[8] = (digest[8] & 0x3f) | 0x80;
    const hex = digest.subarray(0, 16).toString('hex');
    const uuid = `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`;
    return `${prefix}${uuid}`;
}

function saveJson(name, value) {
    fs.writeFileSync(path.join(scriptDir, name), `${JSON.stringify(value, null, 2)}\n`, 'utf8');
}

function assertSpecification(factory, faultCodes, scenarios) {
    if (factory.lines.length !== 2 || factory.equipment.length !== 6 || factory.models.length !== 6) {
        throw new Error('工廠規格必須包含 2 條產線、6 台設備與 6 個型號。');
    }
    if (faultCodes.length !== 30 || scenarios.length !== 12) {
        throw new Error('故障碼或情境數量與固定規格不符。');
    }
    const models = new Set(factory.models.map(model => model.code));
    const equipment = new Set(factory.equipment.map(item => item.code));
    const allowedByEquipment = new Map();
    for (const item of factory.equipment) {
        if (!models.has(item.modelCode)) throw new Error(`設備 ${item.code} 參照了未知型號。`);
        allowedByEquipment.set(item.code, new Set());
    }
    for (const alarm of faultCodes) {
        if (!models.has(alarm.modelCode)) throw new Error(`故障碼 ${alarm.code} 參照了未知型號。`);
    }
    for (const scenario of scenarios) {
        if (!equipment.has(scenario.equipmentCode)) throw new Error(`情境 ${scenario.scenarioId} 參照了未知設備。`);
        if (!/^S(0[1-9]|1[0-2])$/.test(scenario.scenarioId)) throw new Error(`情境代碼無效：${scenario.scenarioId}`);
    }
}

function toSnakeCase(value) {
    return value.replace(/[A-Z]/g, letter => `_${letter.toLowerCase()}`);
}

function initialMetricValue(metricName, metricSpec, equipmentIndex) {
    if (typeof metricSpec.normal === 'boolean') return metricSpec.normal;
    if (metricSpec.monotonic) return equipmentIndex === 2 ? 10420 : 18640;
    if (Number.isFinite(metricSpec.normalMin) && Number.isFinite(metricSpec.normalMax)) {
        return Number(((metricSpec.normalMin + metricSpec.normalMax) / 2).toFixed(3));
    }
    throw new Error(`找不到指標 ${metricName} 的初始值。`);
}

function tagType(metricSpec, defaultType) {
    if (defaultType) return defaultType;
    return typeof metricSpec.normal === 'boolean' ? 'boolean' : 'number';
}

function addTag(tags, mapping, equipmentCode, metricKey, metricName, type, value, unit, description) {
    const name = `${equipmentCode}.${metricName}`;
    const id = stableUuid(`tag:${name}`, 't_');
    const asString = type === 'boolean' ? String(Boolean(value)) : String(value);
    tags[id] = {
        id,
        name,
        type,
        init: asString,
        format: type === 'number' ? (Number.isInteger(Number(value)) ? 0 : 2) : 0,
        sysType: null,
        daq: { enabled: false, changed: false, interval: 60, restored: false },
        description,
    };
    mapping[metricKey] = { tagId: id, tagName: name, type, initialValue: value, unit };
    return mapping[metricKey];
}

function displayLabel(metricName) {
    const labels = {
        motorTempC: '馬達溫度', motorCurrentA: '馬達電流', speedMps: '輸送速度', driveTempC: '驅動器溫度',
        servoLoadPct: '伺服負載', cycleTimeS: '動作週期', positionDeviationMm: '定位偏差',
        cameraConnected: '相機連線', inspectionCount: '檢測計數', imageQualityPct: '影像品質',
    };
    return labels[metricName] || metricName;
}

function displayValue(value) {
    if (value === null || value === undefined) return '—';
    if (typeof value === 'boolean') return value ? '是' : '否';
    return String(value);
}

function buildProject(factory, faultCodes) {
    const models = new Map(factory.models.map(model => [model.code, model]));
    const faultCodesByModel = new Map();
    for (const fault of faultCodes) {
        if (!faultCodesByModel.has(fault.modelCode)) faultCodesByModel.set(fault.modelCode, []);
        faultCodesByModel.get(fault.modelCode).push(fault);
    }

    const serverTags = {};
    const equipmentMapping = {};
    const viewItems = {};
    const svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="1440" height="920" viewBox="0 0 1440 920">'];
    svg.push('<rect width="1440" height="920" fill="#f3f6fa"/>');
    svg.push('<text x="32" y="48" fill="#142536" font-family="sans-serif" font-size="28" font-weight="700">SmartLine-Ops｜模擬產線總覽</text>');
    svg.push('<text x="32" y="76" fill="#536578" font-family="sans-serif" font-size="15">模擬產線，不連接實體設備</text>');

    for (const [index, equipment] of factory.equipment.entries()) {
        const model = models.get(equipment.modelCode);
        const x = 24 + (index % 3) * 472;
        const y = 104 + Math.floor(index / 3) * 400;
        const viewId = stableUuid(`view:${equipment.code}`);
        const itemMapping = { equipmentCode: equipment.code, lineCode: equipment.lineCode, modelCode: equipment.modelCode, metrics: {} };
        const gaugeSpecs = [];
        const values = {};

        svg.push(`<rect x="${x}" y="${y}" width="448" height="370" rx="16" fill="#ffffff" stroke="#d4dee8" stroke-width="2"/>`);
        svg.push(`<text x="${x + 20}" y="${y + 34}" fill="#142536" font-family="sans-serif" font-size="20" font-weight="700">${equipment.code}｜${equipment.name}</text>`);
        svg.push(`<text x="${x + 20}" y="${y + 58}" fill="#536578" font-family="sans-serif" font-size="13">${equipment.lineCode} · ${equipment.modelCode}</text>`);

        const statusInfo = addTag(serverTags, {}, equipment.code, 'operatingState', 'operating_state', 'string', 'RUNNING', '', `${equipment.name} 運轉狀態`);
        const alarmCountInfo = addTag(serverTags, {}, equipment.code, 'alarmCount', 'alarm_count', 'number', 0, '項', `${equipment.name} 警報數`);
        const alarmLevelInfo = addTag(serverTags, {}, equipment.code, 'alarmLevel', 'alarm_level', 'string', 'NONE', '', `${equipment.name} 警報等級`);
        const heartbeatInfo = addTag(serverTags, {}, equipment.code, 'heartbeat', 'heartbeat', 'boolean', true, '', `${equipment.name} 資料心跳`);
        itemMapping.operatingState = statusInfo;
        itemMapping.alarmCount = alarmCountInfo;
        itemMapping.alarmLevel = alarmLevelInfo;
        itemMapping.heartbeat = heartbeatInfo;

        let metricIndex = 0;
        for (const [metricName, metricSpec] of Object.entries(model.specs)) {
            const value = initialMetricValue(metricName, metricSpec, index);
            const name = toSnakeCase(metricName);
            const info = addTag(serverTags, {}, equipment.code, `metrics.${metricName}`, name, tagType(metricSpec), value, metricSpec.unit, `${equipment.name} ${displayLabel(metricName)}（${metricSpec.unit}）`);
            itemMapping.metrics[metricName] = info;
            values[metricName] = value;
            gaugeSpecs.push({ label: displayLabel(metricName), info, value, unit: metricSpec.unit, digits: metricSpec.unit === 'count' ? 0 : 2, row: metricIndex });
            metricIndex += 1;
        }

        const alarmDetails = {};
        const modelFaults = faultCodesByModel.get(equipment.modelCode) || [];
        for (const [alarmIndex, alarm] of modelFaults.entries()) {
            const alarmInfo = addTag(serverTags, {}, equipment.code, `alarms.${alarm.code}`, `alarm.${alarm.code}`, 'boolean', false, '', `${equipment.code} ${alarm.code} ${alarm.title}`);
            alarmDetails[alarm.code] = { ...alarmInfo, title: alarm.title, severity: alarm.severity };
            gaugeSpecs.push({ label: alarm.code, info: alarmInfo, value: false, unit: '', digits: 0, row: 4 + alarmIndex });
        }
        itemMapping.alarms = alarmDetails;
        equipmentMapping[equipment.code] = itemMapping;

        const createGauge = (label, info, value, unit, digits, row, column = 0) => {
            const gaugeId = stableUuid(`gauge:${equipment.code}:${info.tagName}`);
            const cellX = x + 20 + column * 206;
            const cellY = y + 98 + row * 36;
            svg.push(`<text x="${cellX}" y="${cellY}" fill="#536578" font-family="sans-serif" font-size="13">${label}</text>`);
            svg.push(`<text id="${gaugeId}" type="svg-ext-value" x="${cellX + 104}" y="${cellY}" fill="#142536" font-family="sans-serif" font-size="14" font-weight="600"><tspan>${displayValue(value)}</tspan></text>`);
            viewItems[gaugeId] = {
                id: gaugeId,
                type: 'svg-ext-value',
                name: label,
                label: 'Value',
                hide: false,
                lock: true,
                property: {
                    variableId: info.tagId,
                    variableValue: value === null ? '' : String(value),
                    ranges: [{ type: 'output', text: unit || '', fractionDigits: digits }],
                    events: [],
                    actions: [],
                    readonly: true,
                },
            };
        };

        const hmiGauges = [
            { label: '狀態', info: statusInfo, value: 'RUNNING', unit: '', digits: 0 },
            { label: '警報等級', info: alarmLevelInfo, value: 'NONE', unit: '', digits: 0 },
            { label: '警報數', info: alarmCountInfo, value: 0, unit: '項', digits: 0 },
            { label: '心跳', info: heartbeatInfo, value: true, unit: '', digits: 0 },
            ...gaugeSpecs,
        ];
        hmiGauges.forEach((gauge, gaugeIndex) => createGauge(gauge.label, gauge.info, gauge.value, gauge.unit, gauge.digits, Math.floor(gaugeIndex / 2), gaugeIndex % 2));
    }
    svg.push('</svg>');

    const viewId = stableUuid('view:main');
    const view = {
        id: viewId,
        name: '產線總覽',
        profile: { width: 1440, height: 920, bkcolor: '#f3f6fa', margin: 0, align: 'topCenter', viewRenderDelay: 0 },
        items: viewItems,
        variables: {},
        svgcontent: svg.join(''),
        type: 'svg',
        property: { events: [] },
    };
    const project = {
        version: '1.01',
        name: 'SmartLine-Ops 模擬產線',
        server: { id: '0', name: 'FUXA Server', enabled: true, type: 'FuxaServer', polling: 1000, property: {}, tags: serverTags },
        devices: {},
        hmi: {
            layout: {
                start: viewId,
                autoresize: true,
                navigation: { items: [], bkcolor: '#f4f5f7', fgcolor: '#1d1d1d', mode: 'item.navsmode-none', type: 'item.navtype-text' },
                header: { title: 'SmartLine-Ops', alarms: 'item.notifymode-hide', infos: 'item.notifymode-hide', bkcolor: '#ffffff', fgcolor: '#142536', height: 46, buttonHeight: 36, items: [], itemsAnchor: 'left', loginInfo: 'username', language: 'nothing' },
                showdev: true,
                hidenavigation: true,
                zoom: 'item.zoommode-autoresize',
                inputdialog: 'false',
                theme: '',
                loginonstart: true,
                loginoverlaycolor: 'none',
                show_connection_error: true,
                customStyles: '',
            },
            views: [view],
        },
        charts: [], graphs: [], alarms: [], recipes: [], notifications: [], scripts: [], reports: [], texts: [],
        languages: {}, plugin: [], mapsLocations: [], clientAccess: {},
    };

    const mapping = {
        version: '1.0.0',
        fuxaVersion: '1.3.6',
        source: ['factory-spec.json', 'fault-codes.json', 'simulation-scenarios.json'],
        serverDeviceId: '0',
        equipment: equipmentMapping,
    };
    return { project, mapping };
}

function nodeId(name) {
    return stableUuid(`flow-node:${name}`).replaceAll('-', '').slice(0, 16);
}

function functionNode(id, z, name, func, outputs, x, y, wires = []) {
    return {
        id, z, type: 'function', name, func, outputs, noerr: 0, initialize: '', finalize: '', libs: [],
        x, y, wires,
    };
}

function buildFlow(factory, faultCodes, scenarios, mapping) {
    const flowTabId = nodeId('tab');
    const ids = Object.fromEntries([
        'startup', 'timer', 'initializer', 'route', 'runRequest', 'registrationAck', 'registrationCatch', 'registrationRetry',
        'buildSnapshot', 'setTag', 'snapshotRequest', 'commandsIn', 'commandHandler', 'httpResponse',
    ].map(name => [name, nodeId(name)]));

    const runtimeConfig = {
        equipment: factory.equipment.map(equipment => {
            const model = factory.models.find(item => item.code === equipment.modelCode);
            return {
                ...equipment,
                metrics: Object.fromEntries(Object.entries(model.specs).map(([name, metric]) => [name, {
                    normalMin: metric.normalMin,
                    normalMax: metric.normalMax,
                    normal: metric.normal,
                    monotonic: metric.monotonic === true,
                    unit: metric.unit,
                }])),
                tagMapping: mapping.equipment[equipment.code],
                alarmCodes: faultCodes.filter(code => code.modelCode === equipment.modelCode).map(code => code.code),
            };
        }),
        faultCodes: Object.fromEntries(faultCodes.map(fault => [`${fault.modelCode}:${fault.code}`, { severity: fault.severity, title: fault.title }])),
        scenarios,
    };
    const embeddedConfig = JSON.stringify(runtimeConfig);
    const tagIdsByName = Object.fromEntries(Object.values(mapping.equipment).flatMap(item => [
        ...Object.values(item.metrics), item.operatingState, item.alarmCount, item.alarmLevel, item.heartbeat,
        ...Object.values(item.alarms),
    ].map(tag => [tag.tagName, tag.tagId])));
    const embeddedTagIdsByName = JSON.stringify(tagIdsByName);

    const routeFunction = `// 只有註冊成功後才送快照；暫停時仍接受控制命令觸發的單次快照。\nconst state = flow.get('industrialState');\nconst crypto = global.get('crypto');\nconst secret = env.get('INDUSTRIAL_SHARED_SECRET');\nif (!state) return null;\nif (!secret) { node.error('缺少工業服務密鑰，拒絕發送內部請求。', msg); return null; }\nconst backend = env.get('INDUSTRIAL_BACKEND_URL') || 'http://backend:8080';\nif (!state.registered) {\n  if (state.registrationPending) return null;\n  state.registrationPending = true;\n  flow.set('industrialState', state);\n  const register = { method: 'POST', url: backend + '/api/internal/industrial/runs', headers: { 'X-Industrial-Secret': secret }, payload: { runId: state.runId, startedAt: state.startedAt } };\n  return [register, null];\n}\nif (msg.force === true || state.running) return [null, { force: msg.force === true }];\nreturn null;`;

    const registrationAck = `// 後端接受 run 後才送完整快照；失敗時由 3 秒排程重試。\nconst state = flow.get('industrialState');\nif (!state) return null;\nconst code = Number(msg.statusCode || 0);\nstate.registrationPending = false;\nif (code >= 200 && code < 300) { state.registered = true; flow.set('industrialState', state); return { force: true }; }\nflow.set('industrialState', state);\nreturn null;`;

    const registrationRetry = `// 網路錯誤只解除 pending，讓下一個心跳重新註冊，不記錄密鑰或 request body。\nconst state = flow.get('industrialState');\nif (state) { state.registrationPending = false; flow.set('industrialState', state); }\nnode.warn('工業 run 註冊失敗，將於下一個週期重試。');\nreturn null;`;

    const tagUpdater = `// 依固定 export 的 Tag ID 更新 FUXA Server Tags，避免名稱解析略過 FUXA Server。\nconst fuxa = global.get('fuxa');\nconst tagIds = ${embeddedTagIdsByName};\nconst tagId = tagIds[msg.topic];\nif (!fuxa || typeof fuxa.setTag !== 'function') { node.error('FUXA Tag 更新介面不存在。', msg); return null; }\nif (!tagId) { node.error('Tag mapping 找不到名稱：' + String(msg.topic), msg); return null; }\nPromise.resolve(fuxa.setTag(tagId, msg.payload)).catch(error => node.error('FUXA Tag 更新失敗：' + error.message, msg));\nreturn null;`;

    const commandHandler = `// 控制 API 僅供後端容器呼叫，先驗證內部服務密鑰與固定命令格式。\nconst cfg = ${embeddedConfig};\nconst crypto = global.get('crypto');\nconst expected = env.get('INDUSTRIAL_SHARED_SECRET') || '';\nconst provided = String(msg.req && msg.req.headers && msg.req.headers['x-industrial-secret'] || '');\nfunction sameSecret(left, right) { if (!left || left.length !== right.length) return false; let diff = 0; for (let i = 0; i < left.length; i += 1) diff |= left.charCodeAt(i) ^ right.charCodeAt(i); return diff === 0; }\nfunction reply(statusCode, payload) { const response = { req: msg.req, res: msg.res, statusCode, headers: { 'Content-Type': 'application/json; charset=utf-8' }, payload }; return [response, null]; }\nif (!sameSecret(expected, provided)) return reply(401, { code: 'UNAUTHORIZED', message: '未授權的工業控制請求。' });\nconst body = msg.payload;\nif (!body || typeof body !== 'object' || Array.isArray(body)) return reply(400, { code: 'INVALID_COMMAND', message: '控制命令格式錯誤。' });
if (Object.keys(body).some(key => !['command', 'equipmentCode', 'codes', 'scenarioId', 'commandId', 'expectedOccurrences'].includes(key))) return reply(400, { code: 'INVALID_COMMAND', message: '控制命令包含不支援欄位。' });\nconst allowedCommands = new Set(['START', 'PAUSE', 'RAISE_ALARM', 'CLEAR_ALARM', 'SCENARIO', 'RESTORE', 'RESET']);\nif (!allowedCommands.has(body.command)) return reply(400, { code: 'INVALID_COMMAND', message: '不支援的控制命令。' });\nconst state = flow.get('industrialState');\nif (!state || !state.registered) return reply(503, { code: 'SIMULATOR_NOT_READY', message: '模擬設備尚未完成連線。' });\nconst equipmentByCode = new Map(cfg.equipment.map(item => [item.code, item]));\nif (body.command === 'RAISE_ALARM' || body.command === 'CLEAR_ALARM') {\n  const target = equipmentByCode.get(body.equipmentCode);\n  if (!target || !Array.isArray(body.codes) || body.codes.length < 1 || body.codes.length > 5 || new Set(body.codes).size !== body.codes.length || body.codes.some(code => !target.alarmCodes.includes(code))) return reply(400, { code: 'INVALID_ALARM', message: '設備或故障碼不符合型號規格。' });\n}\nif (body.command === 'SCENARIO' && !cfg.scenarios.some(item => item.scenarioId === body.scenarioId)) return reply(400, { code: 'INVALID_SCENARIO', message: '情境代碼無效。' });\nif (body.command === 'RESTORE' && body.equipmentCode && !equipmentByCode.has(body.equipmentCode)) return reply(400, { code: 'INVALID_EQUIPMENT', message: '設備代碼無效。' });\nconst cryptoModule = crypto;\nconst now = new Date().toISOString();\nconst allEquipment = cfg.equipment;\nfunction addAlarm(code, faultCode) { const current = state.activeAlarms[code] || {}; if (!current[faultCode]) current[faultCode] = { occurrenceId: cryptoModule.randomUUID(), raisedAt: now }; state.activeAlarms[code] = current; }\nif (body.command === 'START') state.running = true;\nif (body.command === 'PAUSE') state.running = false;\nif (body.command === 'RAISE_ALARM') body.codes.forEach(code => addAlarm(body.equipmentCode, code));\nif (body.command === 'CLEAR_ALARM') { const current = state.activeAlarms[body.equipmentCode] || {}; if (body.expectedOccurrences && body.codes.some(code => !current[code] || current[code].occurrenceId !== body.expectedOccurrences[code])) return reply(409, { code: 'ALARM_CHANGED', message: '警報已改變，請重新確認。' }); body.codes.forEach(code => { delete current[code]; }); state.activeAlarms[body.equipmentCode] = current; }\nif (body.command === 'SCENARIO') {\n  const scenario = cfg.scenarios.find(item => item.scenarioId === body.scenarioId);\n  state.scenarioActivatedAt = state.scenarioActivatedAt || {};
  if (!state.activeScenarios.includes(scenario.scenarioId)) { state.activeScenarios.push(scenario.scenarioId); state.scenarioActivatedAt[scenario.scenarioId] = now; }\n  scenario.alarmCodes.forEach(code => addAlarm(scenario.equipmentCode, code));\n  (scenario.relatedEquipment || []).forEach(related => (related.alarmCodes || []).forEach(code => addAlarm(related.equipmentCode, code)));\n  for (const equipment of allEquipment) { const initial = state.counters[equipment.code] || 0; const values = equipment.code === scenario.equipmentCode ? scenario.metrics : null; if (values && Number.isFinite(values.inspectionCount)) state.counters[equipment.code] = Math.max(initial, values.inspectionCount); }\n}\nif (body.command === 'RESTORE') {\n  // 預覽恢復只接受同一組警報；空集合可防止新警報被恢復命令清除。\n  if (body.expectedOccurrences !== undefined) {\n    const expected = body.expectedOccurrences;\n    if (!body.equipmentCode || !expected || typeof expected !== 'object' || Array.isArray(expected)) return reply(400, { code: 'INVALID_RESTORE_GUARD', message: '恢復確認需指定設備及有效警報快照。' });\n    const current = state.activeAlarms[body.equipmentCode] || {};\n    const codes = Object.keys(current);\n    if (codes.length !== Object.keys(expected).length || codes.some(code => !current[code] || current[code].occurrenceId !== expected[code])) return reply(409, { code: 'ALARM_CHANGED', message: '警報已改變，請重新確認恢復範圍。' });\n  }\n  const targets = body.equipmentCode ? [body.equipmentCode] : allEquipment.map(item => item.code);\n  const touchedScenarioIds = new Set();\n  for (const target of targets) { for (const scenario of cfg.scenarios) { if (scenario.equipmentCode === target || (scenario.relatedEquipment || []).some(item => item.equipmentCode === target)) touchedScenarioIds.add(scenario.scenarioId); } state.activeAlarms[target] = {}; }\n  state.activeScenarios = state.activeScenarios.filter(id => !touchedScenarioIds.has(id));
  state.scenarioActivatedAt = state.scenarioActivatedAt || {};
  for (const id of touchedScenarioIds) delete state.scenarioActivatedAt[id];\n}\nif (body.command === 'RESET') {\n  state.running = true; state.activeScenarios = []; state.scenarioActivatedAt = {}; state.activeAlarms = {}; state.counters = {};\n  for (const equipment of allEquipment) state.activeAlarms[equipment.code] = {};\n  state.runId = cryptoModule.randomUUID(); state.startedAt = now; state.sequence = 0; state.registered = false; state.registrationPending = false;\n}\nstate.updatedAt = now;\nflow.set('industrialState', state);\ntry { global.get('fsSync').writeFileSync('/usr/src/app/FUXA/server/_appdata/industrial-state.json', JSON.stringify(state), { mode: 0o600 }); } catch (error) { node.error('無法保存模擬狀態，已拒絕接受控制。', msg); return reply(503, { code: 'STATE_PERSISTENCE_FAILED', message: '模擬狀態暫時無法保存。' }); }\nconst commandId = typeof body.commandId === 'string' && body.commandId ? body.commandId : cryptoModule.randomUUID();\nconst response = { req: msg.req, res: msg.res, statusCode: 202, headers: { 'Content-Type': 'application/json; charset=utf-8' }, payload: { commandId, accepted: true } };\nreturn [response, { force: true }];`;

    const snapshotFunction = `// 每次以完整 active alarm 集合同步後端，並用官方 FUXA set-tag 節點更新 HMI。\nconst cfg = ${embeddedConfig};\nconst state = flow.get('industrialState');\nconst crypto = global.get('crypto');\nconst fsSync = global.get('fsSync');\nconst expected = env.get('INDUSTRIAL_SHARED_SECRET') || '';\nif (!state || !state.registered) return null;\nif (!expected) { node.error('缺少工業服務密鑰，拒絕發送內部請求。', msg); return null; }\nconst now = new Date();\nconst observedAt = now.toISOString();\nstate.sequence += 1; state.tick += 1;\nconst activeScenarios = state.activeScenarios.map(id => cfg.scenarios.find(item => item.scenarioId === id)).filter(Boolean);\nconst tagMessages = [];\nconst snapshots = [];\nfor (const equipment of cfg.equipment) {\n  const alarms = state.activeAlarms[equipment.code] || {};\n  const metricOverrides = {}; let operatingState = 'RUNNING'; let offlineSince = null;\n  for (const scenario of activeScenarios) {\n    if (scenario.equipmentCode === equipment.code) { Object.assign(metricOverrides, scenario.metrics || {}); operatingState = scenario.operatingState || operatingState; if (scenario.scenarioId === 'S12') offlineSince = state.scenarioActivatedAt?.S12 || state.startedAt; }\n    for (const related of scenario.relatedEquipment || []) { if (related.equipmentCode === equipment.code) { Object.assign(metricOverrides, related.metrics || {}); operatingState = related.operatingState || operatingState; if (scenario.scenarioId === 'S12') offlineSince = state.scenarioActivatedAt?.S12 || state.startedAt; } }\n  }\n  const alarmCodes = Object.keys(alarms);\n  const hasFault = alarmCodes.some(code => cfg.faultCodes[equipment.modelCode + ':' + code]?.severity === 'FAULT');\n  if (hasFault) operatingState = 'STOPPED';\n  const offline = offlineSince && now.getTime() - new Date(offlineSince).getTime() >= 15000;\n  if (offline) operatingState = 'OFFLINE';\n  const metrics = {};\n  for (const [name, specification] of Object.entries(equipment.metrics)) {\n    let value;\n    if (Object.prototype.hasOwnProperty.call(metricOverrides, name)) value = metricOverrides[name];\n    else if (typeof specification.normal === 'boolean') value = specification.normal;\n    else if (specification.monotonic) {\n      if (!Number.isFinite(state.counters[equipment.code])) state.counters[equipment.code] = equipment.code === 'VS-001' ? 10420 : 18640;\n      if (operatingState === 'RUNNING' && metricOverrides.cameraConnected !== false) state.counters[equipment.code] += 1;\n      value = state.counters[equipment.code];\n    } else { const low = specification.normalMin; const high = specification.normalMax; const step = ((state.tick % 7) - 3) / 100; value = Number(((low + high) / 2 + (high - low) * step).toFixed(3)); }\n    metrics[name] = value;\n  }\n  const severity = alarmCodes.some(code => cfg.faultCodes[equipment.modelCode + ':' + code]?.severity === 'FAULT') ? 'FAULT' : alarmCodes.length ? 'WARNING' : 'NONE';\n  const heartbeat = !offline;\n  const mapping = equipment.tagMapping;\n  for (const [metricName, value] of Object.entries(metrics)) { const tag = mapping.metrics[metricName]; if (tag) tagMessages.push({ topic: tag.tagName, payload: value }); }\n  tagMessages.push({ topic: mapping.operatingState.tagName, payload: operatingState });\n  tagMessages.push({ topic: mapping.alarmCount.tagName, payload: alarmCodes.length });\n  tagMessages.push({ topic: mapping.alarmLevel.tagName, payload: severity });\n  tagMessages.push({ topic: mapping.heartbeat.tagName, payload: heartbeat });\n  for (const code of equipment.alarmCodes) tagMessages.push({ topic: mapping.alarms[code].tagName, payload: Object.prototype.hasOwnProperty.call(alarms, code) });\n  if (!offline) {\n    snapshots.push({ equipmentCode: equipment.code, operatingState, metrics, activeAlarms: alarmCodes.map(code => ({ code, occurrenceId: alarms[code].occurrenceId, raisedAt: alarms[code].raisedAt })) });\n  }\n}\nconst snapshot = { eventId: crypto.randomUUID(), runId: state.runId, sequence: state.sequence, observedAt, equipment: snapshots };\nstate.lastObservedAt = observedAt;\nflow.set('industrialState', state);\ntry { const temporary = '/usr/src/app/FUXA/server/_appdata/industrial-state.json.tmp'; fsSync.writeFileSync(temporary, JSON.stringify(state), { mode: 0o600 }); fsSync.renameSync(temporary, '/usr/src/app/FUXA/server/_appdata/industrial-state.json'); } catch (error) { node.error('無法保存目前模擬狀態，停止送出快照。', msg); return null; }\nconst backend = env.get('INDUSTRIAL_BACKEND_URL') || 'http://backend:8080';\nconst request = { method: 'POST', url: backend + '/api/internal/industrial/snapshots', headers: { 'X-Industrial-Secret': expected }, payload: snapshot };\nreturn [tagMessages, request];`;

    const initializer = `// 以持久化的警報/情境恢復狀態；每次啟動建立新 run，並先向後端註冊。\nconst cfg = ${embeddedConfig};\nconst fsSync = global.get('fsSync');\nconst path = '/usr/src/app/FUXA/server/_appdata/industrial-state.json';\nconst crypto = global.get('crypto');\nlet state = flow.get('industrialState');\nif (!state) {\n  try {\n    if (fsSync.existsSync(path)) { state = JSON.parse(fsSync.readFileSync(path, 'utf8')); }\n    else state = { activeAlarms: {}, activeScenarios: [], scenarioActivatedAt: {}, counters: {}, running: true, tick: 0 };\n  } catch (error) { node.error('持久化模擬狀態無法解析；為避免清除既有警報，暫停快照。', msg); return null; }\n  if (!state || typeof state !== 'object' || !state.activeAlarms || !Array.isArray(state.activeScenarios) || !state.counters) { node.error('持久化模擬狀態結構無效；為避免清除既有警報，暫停快照。', msg); return null; }\n  state.scenarioActivatedAt = state.scenarioActivatedAt || {};
  for (const equipment of cfg.equipment) { state.activeAlarms[equipment.code] = state.activeAlarms[equipment.code] || {}; for (const code of Object.keys(state.activeAlarms[equipment.code])) if (!equipment.alarmCodes.includes(code)) { node.error('持久化狀態包含未定義故障碼，暫停快照。', msg); return null; } }\n  if (state.activeScenarios.some(id => !cfg.scenarios.some(scenario => scenario.scenarioId === id))) { node.error('持久化狀態包含未定義情境，暫停快照。', msg); return null; }\n  state.runId = crypto.randomUUID(); state.startedAt = new Date().toISOString(); state.sequence = 0; state.registered = false; state.registrationPending = false; state.running = state.running !== false; state.tick = Number.isInteger(state.tick) ? state.tick : 0;\n  flow.set('industrialState', state);\n  try { fsSync.writeFileSync(path, JSON.stringify(state), { mode: 0o600 }); } catch (error) { node.error('無法保存模擬狀態，暫停快照。', msg); return null; }\n}\nmsg.force = false;\nreturn msg;`;

    const nodes = [
        { id: flowTabId, type: 'tab', label: 'SmartLine-Ops 模擬產線', disabled: false, info: '固定 3 秒快照；狀態與服務密鑰不寫入 flow export。' },
        { id: ids.startup, z: flowTabId, type: 'inject', name: '啟動時同步', props: [{ p: 'payload' }], repeat: '', crontab: '', once: true, onceDelay: '0.5', topic: '', payload: '', payloadType: 'date', x: 160, y: 120, wires: [[ids.initializer]] },
        { id: ids.timer, z: flowTabId, type: 'inject', name: '3 秒快照週期', props: [{ p: 'payload' }], repeat: '3', crontab: '', once: false, onceDelay: 0.1, topic: '', payload: '', payloadType: 'date', x: 160, y: 200, wires: [[ids.initializer]] },
        functionNode(ids.initializer, flowTabId, '恢復模擬狀態', initializer, 1, 390, 200, [[ids.route]]),
        functionNode(ids.route, flowTabId, '註冊 run 或產生快照', routeFunction, 2, 630, 160, [[ids.runRequest], [ids.buildSnapshot]]),
        { id: ids.runRequest, z: flowTabId, type: 'http request', name: '註冊 run', method: 'use', ret: 'obj', paytoqs: 'ignore', url: '', tls: '', persist: false, proxy: '', insecureHTTPParser: false, authType: '', senderr: false, headers: [], x: 850, y: 120, wires: [[ids.registrationAck]] },
        functionNode(ids.registrationAck, flowTabId, '處理 run 回覆', registrationAck, 1, 1060, 120, [[ids.buildSnapshot]]),
        { id: ids.registrationCatch, z: flowTabId, type: 'catch', name: 'run 註冊網路錯誤', scope: [ids.runRequest], uncaught: false, x: 850, y: 180, wires: [[ids.registrationRetry]] },
        functionNode(ids.registrationRetry, flowTabId, '允許重試註冊', registrationRetry, 1, 1060, 180, [[]]),
        functionNode(ids.buildSnapshot, flowTabId, '組合快照與 FUXA tags', snapshotFunction, 2, 1280, 240, [[ids.setTag], [ids.snapshotRequest]]),
        functionNode(ids.setTag, flowTabId, '寫入 FUXA 原生 tags', tagUpdater, 1, 1530, 200, [[]]),
        { id: ids.snapshotRequest, z: flowTabId, type: 'http request', name: '送出完整 snapshot', method: 'use', ret: 'obj', paytoqs: 'ignore', url: '', tls: '', persist: false, proxy: '', insecureHTTPParser: false, authType: '', senderr: false, headers: [], x: 1530, y: 280, wires: [[]] },
        { id: ids.commandsIn, z: flowTabId, type: 'http in', name: '後端內部模擬控制', url: '/industrial/commands', method: 'post', upload: false, swaggerDoc: '', x: 160, y: 360, wires: [[ids.commandHandler]] },
        functionNode(ids.commandHandler, flowTabId, '驗證並套用控制命令', upgradeControlReceipts.patch(commandHandler), 2, 440, 360, [[ids.httpResponse], [ids.route]]),
        { id: ids.httpResponse, z: flowTabId, type: 'http response', name: '回覆後端控制請求', statusCode: '', headers: {}, x: 700, y: 360, wires: [] },
    ];
    return nodes;
}

const factory = readJson('factory-spec.json');
const faultCodes = readJson('fault-codes.json');
const scenarios = readJson('simulation-scenarios.json');
assertSpecification(factory, faultCodes, scenarios);
const { project, mapping } = buildProject(factory, faultCodes);
const flows = buildFlow(factory, faultCodes, scenarios, mapping);
saveJson('project.json', project);
saveJson('tag-mapping.json', mapping);
saveJson('flows.json', flows);
console.log(`已產生 FUXA 專案、tag mapping 與 flow；設備 ${factory.equipment.length} 台，故障碼 ${faultCodes.length} 筆，tags ${Object.keys(project.server.tags).length} 個，flow nodes ${flows.length} 個。`);
