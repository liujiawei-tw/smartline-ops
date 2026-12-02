'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const flows = JSON.parse(fs.readFileSync('industrial/fuxa/flows.json', 'utf8'));
const command = flows.find(n => n.type === 'function' && n.func.includes('const allowedCommands = new Set'));
const execute = new Function('msg', 'flow', 'global', 'env', 'node', command.func);
function run(expected) {
    const state = { registered: true, activeAlarms: { 'CV-001': {
        'CV-E003': { occurrenceId: 'current' }, 'CV-E007': { occurrenceId: 'other' }
    } } };
    const result = execute({ req: { headers: { 'x-industrial-secret': 'test' } }, res: {}, payload: {
        command: 'CLEAR_ALARM', equipmentCode: 'CV-001', codes: ['CV-E003'], expectedOccurrences: { 'CV-E003': expected }
    } }, { get: () => state, set: () => {} }, { get: name => name === 'crypto' ? require('node:crypto') : { writeFileSync: () => {} } },
    { get: () => 'test' }, { error: () => {} });
    return { result, state };
}
const stale = run('old-occurrence');
assert.equal(stale.result[0].statusCode, 409);
assert.ok(stale.state.activeAlarms['CV-001']['CV-E003']);
const success = run('current');
assert.equal(success.result[0].statusCode, 202);
assert.equal(success.state.activeAlarms['CV-001']['CV-E003'], undefined);
assert.ok(success.state.activeAlarms['CV-001']['CV-E007']);
console.log('PASS：舊 occurrence 拒絕解除；指定警報解除保留其他警報。');
