'use strict';
const fs = require('node:fs');
const path = require('node:path');

// 只升級已知命令片段，其他節點及使用者 flow 保留；先備份再原子替換。
module.exports = function upgrade(destination) {
    if (!fs.existsSync(destination)) return;
    const original = fs.readFileSync(destination, 'utf8');
    const flows = JSON.parse(original);
    let changed = false;
    for (const node of flows) {
        if (typeof node.func !== 'string' || !node.func.includes('const allowedCommands = new Set')) continue;
        if (node.func.includes('body.expectedOccurrences')) continue;
        const before = "if (body.command === 'CLEAR_ALARM') { const current = state.activeAlarms[body.equipmentCode] || {}; body.codes.forEach";
        if (!node.func.includes(before) || !node.func.includes("'scenarioId', 'commandId']")) throw new Error('工業命令流程與預期不符，停止自動升級。');
        node.func = node.func.replace("'scenarioId', 'commandId']", "'scenarioId', 'commandId', 'expectedOccurrences']")
            .replace(before, "if (body.command === 'CLEAR_ALARM') { const current = state.activeAlarms[body.equipmentCode] || {}; if (body.expectedOccurrences && body.codes.some(code => !current[code] || current[code].occurrenceId !== body.expectedOccurrences[code])) return reply(409, { code: 'ALARM_CHANGED', message: '警報已改變，請重新確認。' }); body.codes.forEach");
        changed = true;
    }
    if (!changed) return;
    const backup = path.join(path.dirname(destination), `flows-before-alarm-clear-${Date.now()}.json`);
    fs.writeFileSync(backup, original, { mode: 0o600, flag: 'wx' });
    const updated = JSON.stringify(flows, null, 2).replaceAll('\u544a\u8b66', '警報');
    fs.writeFileSync(destination + '.upgrade', updated, { mode: 0o600 });
    fs.renameSync(destination + '.upgrade', destination);
};
