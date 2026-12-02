import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const directory = path.dirname(fileURLToPath(import.meta.url));
const read = name => JSON.parse(fs.readFileSync(path.join(directory, name), 'utf8'));
const assert = (condition, message) => { if (!condition) throw new Error(message); };

const project = read('project.json');
const mapping = read('tag-mapping.json');
const flows = read('flows.json');
const equipment = Object.values(mapping.equipment);
const tags = project.server?.tags || {};
const nodesById = new Map(flows.map(node => [node.id, node]));

assert(project.version === '1.01', 'FUXA project version 欄位錯誤。');
assert(project.server?.id === '0' && project.server?.type === 'FuxaServer', 'FUXA Server device 未建立。');
assert(equipment.length === 6, 'Tag mapping 必須包含六台設備。');
assert(Object.keys(tags).length === 73, 'FUXA Server tags 數量與固定型號規格不符。');
assert(flows.length === 15, 'Node-RED flow 節點數量與產生器預期不同。');
assert(new Set(flows.map(node => node.id)).size === flows.length, 'Node-RED flow 存在重複節點 ID。');
const tagWriter = flows.find(node => node.name === '寫入 FUXA 原生 tags');
assert(tagWriter?.type === 'function' && tagWriter.func.includes('fuxa.setTag'), '缺少依固定 Tag ID 更新 FUXA Server Tags 的節點。');
assert(flows.some(node => node.type === 'http in' && node.method === 'post' && node.url === '/industrial/commands'), '缺少內部模擬控制 HTTP-in 節點。');

const alarmTags = [];
for (const item of equipment) {
    assert(Object.keys(item.alarms).length === 5, `${item.equipmentCode} 必須有五個型號告警 Tag。`);
    for (const tag of Object.values(item.metrics)) assert(tags[tag.tagId]?.name === tag.tagName, `缺少 metric Tag ${tag.tagName}。`);
    for (const tag of Object.values(item.alarms)) {
        assert(tags[tag.tagId]?.name === tag.tagName, `缺少 alarm Tag ${tag.tagName}。`);
        alarmTags.push(tag.tagName);
    }
}
assert(alarmTags.length === 30, '必須產生三十個型號故障碼 Tag。');

const view = project.hmi?.views?.[0];
assert(view?.type === 'svg' && Object.keys(view.items).length === 73, 'FUXA 原生 SVG HMI 或 Gauge binding 數量錯誤。');
for (const item of Object.values(view.items)) {
    assert(tags[item.property?.variableId], `HMI Gauge 未綁定有效 Tag：${item.id}`);
    assert(view.svgcontent.includes(`id="${item.id}" type="svg-ext-value"`), `HMI SVG 缺少原生 value Gauge：${item.id}`);
}

for (const node of flows) {
    if (Array.isArray(node.wires)) {
        for (const output of node.wires) {
            for (const targetId of output) assert(nodesById.has(targetId), `Flow 節點 ${node.id} 連到不存在的節點 ${targetId}。`);
        }
    }
    if (node.type === 'function') {
        try { new Function('msg', 'node', 'flow', 'global', 'env', node.func); }
        catch (error) { throw new Error(`Flow function「${node.name}」語法錯誤：${error.message}`); }
    }
}

const exported = JSON.stringify({ project, mapping, flows });
for (const forbidden of ['FUXA_ADMIN_PASSWORD', 'FUXA_SECRET_CODE', '123456']) {
    assert(!exported.includes(forbidden), `匯出檔不可包含機密設定或預設管理密碼字串：${forbidden}`);
}
assert(exported.includes('/api/internal/industrial/runs'), 'Flow 缺少 run 註冊 API。');
assert(exported.includes('/api/internal/industrial/snapshots'), 'Flow 缺少 snapshot API。');
assert(exported.includes("env.get('INDUSTRIAL_SHARED_SECRET')"), 'Flow 未從環境變數讀取服務密鑰。');
assert(exported.includes('S12') && exported.includes('15000'), 'Flow 缺少 S12 心跳超時行為。');

console.log('PASS：FUXA project、73 個 Tag、30 個告警 Tag、六台設備、SVG bindings、Node-RED flow wiring/function syntax 與 export secret scan。');
