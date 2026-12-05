'use strict';
// 生成器與已保存 flow 共用同一變更；僅修改既定控制 handler，不覆寫使用者其他節點。
const fs = require('node:fs');
const path = require('node:path');
function replaceExact(source, before, after) {
    if (source.split(before).length !== 2) throw new Error('控制 flow 與既有契約不符；拒絕覆寫自訂內容。');
    return source.replace(before, after);
}
function patch(source) {
    if (source.includes('CONTROL_RECEIPT_PROTOCOL_V1')) return source;
    let next = replaceExact(source, "'SCENARIO', 'RESTORE', 'RESET']);", "'SCENARIO', 'RESTORE', 'RESET', 'RECONCILE_CONTROL']);");
    next = replaceExact(next, "const state = flow.get('industrialState');\nif (!state || !state.registered) return reply(503, { code: 'SIMULATOR_NOT_READY', message: '模擬設備尚未完成連線。' });", "const originalState = flow.get('industrialState');\nif (!originalState || !originalState.registered) return reply(503, { code: 'SIMULATOR_NOT_READY', message: '模擬設備尚未完成連線。' });\n// 回執與模擬狀態在同一份原子替換的持久資料保存；先保存再回覆、再送快照。\nconst CONTROL_RECEIPT_PROTOCOL_V1 = true;\nconst state = JSON.parse(JSON.stringify(originalState));\nconst commandId = body.commandId;\nif (typeof commandId !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(commandId))\n  return reply(400, { code: 'INVALID_COMMAND_ID', message: '命令識別碼無效。' });\nstate.controlReceipts = state.controlReceipts || {};\nif (typeof state.controlReceipts !== 'object' || Array.isArray(state.controlReceipts))\n  return reply(503, { code: 'INVALID_RECEIPTS', message: '控制回執資料異常。' });\nconst priorReceipt = state.controlReceipts[commandId];\nfunction persistControlState() {\n  const fs = global.get('fsSync');\n  const target = '/usr/src/app/FUXA/server/_appdata/industrial-state.json';\n  const temporary = target + '.control-' + crypto.randomUUID() + '.tmp';\n  let fd;\n  try {\n    fd = fs.openSync(temporary, 'wx', 0o600);\n    fs.writeFileSync(fd, JSON.stringify(state), 'utf8');\n    fs.fsyncSync(fd); fs.closeSync(fd); fd = undefined;\n    fs.renameSync(temporary, target);\n  } catch (error) {\n    if (fd !== undefined) try { fs.closeSync(fd); } catch {}\n    try { fs.unlinkSync(temporary); } catch {}\n    node.error('控制狀態及回執未能保存。', msg); return false;\n  }\n  flow.set('industrialState', state);\n  return true;\n}\nfunction controlResponse(statusCode, payload) {\n  const response = { req: msg.req, res: msg.res, statusCode, headers: { 'Content-Type': 'application/json; charset=utf-8' }, payload };\n  return [response, { force: true }];\n}\n// 無論原命令是否已到達，先以同一 commandId 查得終態或封存。封存後遲到請求不可執行。\n// 舊版未留證據的命令只標記 SEALED，不宣稱當時一定未執行。\nif (body.command === 'RECONCILE_CONTROL') {\n  if (Object.keys(body).some(key => key !== 'command' && key !== 'commandId'))\n    return reply(400, { code: 'INVALID_COMMAND', message: '回執核對參數無效。' });\n  if (!priorReceipt) {\n    state.controlReceipts[commandId] = { outcome: 'SEALED' };\n    if (!persistControlState()) return reply(503, { code: 'STATE_PERSISTENCE_FAILED', message: '控制回執未能保存。' });\n  } else if (!['APPLIED','SEALED'].includes(priorReceipt.outcome)) {\n    return reply(503, { code: 'INVALID_RECEIPT', message: '控制回執狀態無效。' });\n  }\n  return controlResponse(200, { commandId, outcome: state.controlReceipts[commandId].outcome, runId: state.runId, sequence: state.sequence });\n}\nfunction canonical(value) {\n  if (Array.isArray(value)) return value.map(canonical);\n  if (value && typeof value === 'object') return Object.fromEntries(Object.keys(value).sort().map(key => [key, canonical(value[key])]));\n  return value;\n}\nconst fingerprint = crypto.createHash('sha256').update(JSON.stringify(canonical(body))).digest('hex');\nif (priorReceipt) {\n  if (priorReceipt.outcome !== 'APPLIED' || priorReceipt.fingerprint !== fingerprint)\n    return reply(409, { code: 'COMMAND_ALREADY_FINALIZED', message: '此命令已封存或參數不一致，請重新核對設備。' });\n  return controlResponse(202, { commandId, accepted: true });\n}");
    return replaceExact(next, "state.updatedAt = now;\nflow.set('industrialState', state);\ntry { global.get('fsSync').writeFileSync('/usr/src/app/FUXA/server/_appdata/industrial-state.json', JSON.stringify(state), { mode: 0o600 }); } catch (error) { node.error('無法保存模擬狀態，已拒絕接受控制。', msg); return reply(503, { code: 'STATE_PERSISTENCE_FAILED', message: '模擬狀態暫時無法保存。' }); }\nconst commandId = typeof body.commandId === 'string' && body.commandId ? body.commandId : cryptoModule.randomUUID();\nconst response = { req: msg.req, res: msg.res, statusCode: 202, headers: { 'Content-Type': 'application/json; charset=utf-8' }, payload: { commandId, accepted: true } };\nreturn [response, { force: true }];", "state.updatedAt = now;\nstate.controlReceipts[commandId] = { outcome: 'APPLIED', fingerprint };\nif (!persistControlState()) return reply(503, { code: 'STATE_PERSISTENCE_FAILED', message: '模擬狀態及回執未能保存。' });\nreturn controlResponse(202, { commandId, accepted: true });");
}
function upgrade(destination) {
    if (!fs.existsSync(destination)) return;
    const original = fs.readFileSync(destination, 'utf8');
    const flows = JSON.parse(original);
    const handlers = flows.filter(node => typeof node.func === 'string' && node.func.includes('const allowedCommands = new Set'));
    if (handlers.length !== 1) throw new Error('控制 flow 不是唯一的既定 handler；保留原檔。');
    const node = handlers[0], updated = patch(node.func);
    if (updated === node.func) return;
    node.func = updated;
    const backup = path.join(path.dirname(destination), 'flows-before-control-receipts-' + Date.now() + '.json');
    fs.writeFileSync(backup, original, { mode: 0o600, flag: 'wx' });
    const temp = destination + '.control-upgrade';
    fs.writeFileSync(temp, JSON.stringify(flows, null, 2), { mode: 0o600, flag: 'wx' });
    fs.renameSync(temp, destination);
}
module.exports = upgrade;
module.exports.patch = patch;
