import { Link } from "react-router";
import { timeLabel } from "../../lib/presentation";
import type { IncidentActivity } from "../../types";

const KIND: Record<IncidentActivity["kind"], string> = {
  NOTE: "工作紀錄", CHECK_RESULT: "排查結果", AI_DIAGNOSIS: "AI 建議",
  STATE_CHANGE: "狀態更新", ALARM_LINK: "關聯警報", RECORD_CONFIRMED: "正式報告",
  REPORT_REQUESTED: "報修／現場觀察", DELIVERY_VERIFIED: "交付確認", CONTROL_ACTION: "設備控制", SUBMISSION_RECOVERED:"原提交續作",
};

export function ActivityTimeline({ activities, hasMore, loadingMore, onLoadMore, recordPath }: {
  activities: IncidentActivity[]; hasMore: boolean; loadingMore: boolean; onLoadMore: () => void;
  recordPath: (recordId: string) => string;
}) {
  if (!activities.length) return <div className="mr-empty-inline">尚無維修歷程</div>;
  return <>
    {hasMore && <div className="mr-older-row"><button className="button button-secondary" type="button" onClick={onLoadMore} disabled={loadingMore}>{loadingMore ? "載入中…" : "載入較早的歷程"}</button></div>}
    <ol className="mr-timeline">
      {activities.map((activity) => {
        const payload = activity.payload || {};
        const summary = activity.kind==="SUBMISSION_RECOVERED"?(typeof payload.summary==="string"?payload.summary:"已完成原紀錄剩餘步驟。"):typeof payload.text === "string" ? payload.text
          : typeof payload.description === "string" ? payload.description
          : typeof payload.note === "string" ? payload.note
            : typeof payload.result === "string" ? `檢查結果：${checkLabel(payload.result)}`
              : typeof payload.toStatus === "string" ? `事件狀態更新為「${statusLabel(payload.toStatus)}」`
                : activity.kind === "ALARM_LINK" && typeof payload.code === "string" ? `關聯警報 ${payload.code}`
                  : activity.kind === "RECORD_CONFIRMED" ? "已確認並建立正式維修報告"
                    : activity.kind === "DELIVERY_VERIFIED" ? "已確認設備交付"
                      : activity.kind === "CONTROL_ACTION" && typeof payload.message === "string" ? payload.message : "維修事件已更新";
        const recordId = typeof payload.recordId === "string" ? payload.recordId : undefined;
        return <li className={`mr-timeline-item kind-${activity.kind.toLowerCase()}`} key={activity.id}>
          <span className="mr-timeline-marker" aria-hidden="true" />
          <article className="mr-timeline-content">
            <div className="mr-timeline-heading"><strong>{KIND[activity.kind]}</strong>{activity.kind === "AI_DIAGNOSIS" && <span className="mr-ai-label">AI 建議</span>}<span className="mr-timeline-actor">{activity.actor || "系統"}</span></div>
            <p>{summary}</p>
            {recordId && <Link to={recordPath(recordId)} className="mr-inline-link">查看正式報告</Link>}
            <time dateTime={activity.occurredAt}>{timeLabel(activity.occurredAt)}</time>
          </article>
        </li>;
      })}
    </ol>
  </>;
}

function checkLabel(value: string) { return ({ NORMAL: "正常", ABNORMAL: "異常", SKIPPED: "未檢查" })[value] || value; }
function statusLabel(value: string) { return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "維修完成・待交付", CLOSED: "已結案" })[value] || value; }
