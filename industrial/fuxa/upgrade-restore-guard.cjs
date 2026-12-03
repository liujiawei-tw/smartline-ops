'use strict';
const GUARD = "  // 預覽恢復只接受同一組警報；空集合可防止新警報被恢復命令清除。\n  if (body.expectedOccurrences !== undefined) {\n    const expected = body.expectedOccurrences;\n    if (!body.equipmentCode || !expected || typeof expected !== 'object' || Array.isArray(expected)) return reply(400, { code: 'INVALID_RESTORE_GUARD', message: '恢復確認需指定設備及有效警報快照。' });\n    const current = state.activeAlarms[body.equipmentCode] || {};\n    const codes = Object.keys(current);\n    if (codes.length !== Object.keys(expected).length || codes.some(code => !current[code] || current[code].occurrenceId !== expected[code])) return reply(409, { code: 'ALARM_CHANGED', message: '警報已改變，請重新確認恢復範圍。' });\n  }\n";
const fs = require('node:fs');
const path = require('node:path');

// 只修改已知 RESTORE 入口；先備份並保留其他使用者節點。
module.exports = function upgrade(destination) {
    if (!fs.existsSync(destination)) return;
    const original = fs.readFileSync(destination, 'utf8');
    const flows = JSON.parse(original);
    let changed = false;
    for (const node of flows) {
        if (typeof node.func !== 'string' || !node.func.includes('const allowedCommands = new Set')) continue;
        if (node.func.includes('INVALID_RESTORE_GUARD')) continue;
        const before = "if (body.command === 'RESTORE') {\n  const targets =";
        if (!node.func.includes(before) || !node.func.includes("'expectedOccurrences'")) throw new Error('工業恢復流程與預期不符，停止自動升級。');
        node.func = node.func.replace(before, "if (body.command === 'RESTORE') {\n" + GUARD + "  const targets =");
        changed = true;
    }
    if (!changed) return;
    const backup = path.join(path.dirname(destination), `flows-before-restore-guard-${Date.now()}.json`);
    fs.writeFileSync(backup, original, { mode: 0o600, flag: 'wx' });
    fs.writeFileSync(destination + '.upgrade', JSON.stringify(flows, null, 2), { mode: 0o600 });
    fs.renameSync(destination + '.upgrade', destination);
};
