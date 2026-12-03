'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const flows = JSON.parse(fs.readFileSync('industrial/fuxa/flows.json', 'utf8'));
const command = flows.find(n => n.type === 'function' && n.func.includes('const allowedCommands = new Set'));
const execute = new Function('msg', 'flow', 'global', 'env', 'node', command.func);
function run(active, expected, guarded = true) {
  const state = { registered: true, activeScenarios: [], activeAlarms: { 'CV-001': active }, counters: {} };
  const payload = { command: 'RESTORE', equipmentCode: 'CV-001' };
  if (guarded) payload.expectedOccurrences = expected;
  const result = execute({ req: { headers: { 'x-industrial-secret': 'test' } }, res: {}, payload },
    { get: () => state, set: () => {} },
    { get: name => name === 'crypto' ? require('node:crypto') : { writeFileSync: () => {} } },
    { get: () => 'test' }, { error: () => {} });
  return { result, state };
}
const alarm = () => ({ 'CV-E003': { occurrenceId: 'current' } });
const changed = run(alarm(), {});
assert.equal(changed.result[0].statusCode, 409);
assert.equal(changed.state.activeAlarms['CV-001']['CV-E003'].occurrenceId, 'current');
assert.equal(run(alarm(), { 'CV-E003': 'old' }).result[0].statusCode, 409);
assert.equal(run({}, {}).result[0].statusCode, 202);
assert.equal(run(alarm(), { 'CV-E003': 'current' }).result[0].statusCode, 202);
assert.equal(run(alarm(), null).result[0].statusCode, 400);
assert.equal(run(alarm(), undefined, false).result[0].statusCode, 202);
// 升級只改命令節點並保留備份；重跑不再次修改。
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'smartline-restore-'));
try {
  const target = path.join(dir, 'flows.json');
  const old = structuredClone(flows);
  const before = old.find(n => n.id === command.id);
  before.func = before.func.replace(/  \/\/ 預覽恢復[\s\S]*?(?=  const targets =)/, '');
  fs.writeFileSync(target, JSON.stringify(old));
  require('../../industrial/fuxa/upgrade-restore-guard.cjs')(target);
  const once = fs.readFileSync(target, 'utf8');
  assert.ok(once.includes('INVALID_RESTORE_GUARD'));
  assert.equal(JSON.parse(once).find(n => n.id === command.id).func, command.func);
  assert.ok(fs.readdirSync(dir).some(name => name.startsWith('flows-before-restore-guard-')));
  require('../../industrial/fuxa/upgrade-restore-guard.cjs')(target);
  assert.equal(fs.readFileSync(target, 'utf8'), once);
} finally { fs.rmSync(dir, { recursive: true }); }
console.log('PASS：恢復快照相符才接受；新／復發警報拒絕；舊 RESTORE 保留；持久化流程備份升級冪等。');
