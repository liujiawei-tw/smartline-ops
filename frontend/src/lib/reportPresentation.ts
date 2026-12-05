import { timeLabel } from "./presentation";

// 跨入口使用相同的人類可讀欄位，不呈現內部 JSON 或 UUID。
export function draftFieldLabel(key:string):string {
  return ({actionTaken:"實際維修內容",notes:"補充紀錄",result:"處理結果",causeStatus:"原因確認狀態",confirmedCause:"確認原因",startedAt:"開始時間",finishedAt:"結束時間",downtimeMinutes:"停機時間",feedback:"診斷回饋",alarmOccurrenceIds:"關聯警報",sourceActivityIds:"已核對工作來源",equipmentCode:"設備",incidentId:"關聯案件"} as Record<string,string>)[key] || "其他提交資訊";
}
export function draftFieldValue(key:string,value:unknown,alarms?:{occurrenceId:string;code:string;title?:string|null}[]):string {
  if(value==null||value==="")return "未填寫";
  if(key==="result")return ({RESOLVED:"已排除",PARTIAL:"部分完成",FAILED:"未排除",UNKNOWN:"待確認"} as Record<string,string>)[String(value)]||"待核對";
  if(key==="causeStatus")return value==="CONFIRMED"?"已確認":"尚未確認";
  if(key==="startedAt"||key==="finishedAt")return timeLabel(String(value));
  if(key==="downtimeMinutes")return `${value} 分鐘`;
  if(key==="alarmOccurrenceIds"&&Array.isArray(value))return value.length?value.map(id=>{const alarm=alarms?.find(item=>item.occurrenceId===id);return alarm?`${alarm.code} · ${alarm.title||"警報"}`:"請回設備確認關聯警報";}).join("；"):"未關聯警報";
  if(key==="sourceActivityIds"&&Array.isArray(value))return `已核對 ${value.length} 筆工作來源`;
  if(key==="incidentId")return "案件關聯已設定，請以頁首案件為準";
  if(key==="feedback"&&typeof value==="object"){const data=value as {helpful?:boolean;comment?:string};return [data.helpful===true?"有幫助":data.helpful===false?"沒有幫助":"",data.comment].filter(Boolean).join(" · ")||"未填寫";}
  return typeof value==="string"||typeof value==="number"?String(value):"請核對此項內容";
}
