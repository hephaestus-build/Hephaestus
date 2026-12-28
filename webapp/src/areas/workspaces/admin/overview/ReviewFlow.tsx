import {Link} from "@tanstack/react-router";
import {ArrowDownRightIcon,ArrowUpRightIcon,CircleAlertIcon,CircleCheckIcon,ClockIcon,ClipboardCheckIcon,MessagesSquareIcon,PackageOpenIcon} from "lucide-react";
import {InlineLink} from "@/components/ui/inline-link";
import {Tooltip,TooltipContent,TooltipTrigger} from "@/components/ui/tooltip";
import {durationText} from "@/lib/dates";
import type {loads} from "./review-flow-fixtures";
type Queue=typeof loads.healthy;
const steps=[PackageOpenIcon,ClipboardCheckIcon,MessagesSquareIcon];
const labels:Record<string,string>={PREPARING:"Preparing work",REVIEW:"Reviewing",FEEDBACK:"Preparing feedback"};
const headlines:Record<string,string>={IDLE:"No reviews in progress",KEEPING_UP:"Keeping up",RECOVERING:"Catching up",STALLED:"No reviews finished in two hours",FALLING_BEHIND:"Falling behind",BLOCKED:"Reviews on hold",ACTIVE:"Reviews in progress"};
const fixes={
 MODEL:["No review model available","Choose a model","/w/$workspaceSlug/admin/models"],
 BUDGET:["Reviews need budget","Check budget","/w/$workspaceSlug/admin/usage"],
 PAUSED:["Automatic reviews paused","Review settings","/w/$workspaceSlug/admin/practices/review"],
} as const;
function Pace({pace}:{pace:Queue["profile"]["flow"]["pace"]}){
 const max=Math.max(1,...pace.flatMap(p=>[p.arrived,p.finished]));
 const recent=pace.slice(-2);
 const keys=["arrived","finished"] as const;
 const clock=(date:Date)=>date.toLocaleTimeString(undefined,{hour:"numeric",minute:"2-digit"});
 return <div className="min-w-0">
 <div className="flex items-center justify-between gap-2 text-xs text-muted-foreground"><span>Last 2 hours</span>
 {keys.map(key=><span key={key} className="inline-flex items-center gap-1"><span className={key==="arrived"?"size-2 bg-muted-foreground":"size-2 rounded-full bg-success"}/>{key==="arrived"?"Requested":"Finished"}<b className="ms-0.5 text-sm text-foreground">{recent.reduce((n,p)=>p[key]+n,0)}</b></span>)}</div>
 <div role="group" aria-label="Reviews by hour" className="mt-2 flex h-14 gap-1 border-b">
 {pace.map(p=><Tooltip key={p.start.toISOString()} toggleable type="description"><TooltipTrigger className="flex h-full flex-1 items-end justify-center gap-0.5 rounded-xs hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring" aria-label={clock(p.start)+" · "+p.arrived+" requested, "+p.finished+" finished"}>
 {keys.map(key=><span key={key} className={key==="arrived"?"w-1/3 max-w-4 rounded-t-xs bg-muted-foreground":"w-1/3 max-w-4 rounded-t-xs bg-success"} style={{height:100*p[key]/max+"%"}}/>)}
 </TooltipTrigger><TooltipContent><div className="font-medium">{clock(p.start)} – {clock(new Date(p.start.getTime()+3600000))}</div><dl className="grid grid-cols-[1fr_auto] gap-x-4"><dt>Requested</dt><dd>{p.arrived}</dd><dt>Finished</dt><dd>{p.finished}</dd><dt>Other endings</dt><dd>{p.other}</dd><dt>Still open</dt><dd>{p.open}</dd></dl></TooltipContent></Tooltip>)}
 </div><div className="mt-1 flex justify-between text-xs text-muted-foreground"><span>6 hours ago</span><span>Now</span></div>
 </div>
}
export function ReviewFlow({queue,workspaceSlug}:{queue:Queue;workspaceSlug:string}){
 const {flow}=queue.profile;
 const {pace,verdict,holds,stages,growingSince,drainSeconds,timeouts}=flow;
 const since=(date:Date)=>durationText((queue.asOf.getTime()-date.getTime())/1000);
 const issue=holds[0]?.reason;
 const fix=issue==="MODEL"||issue==="PAUSED"||issue==="BUDGET"?fixes[issue]:undefined;
 const trouble=verdict==="STALLED"||verdict==="FALLING_BEHIND"||!!fix||timeouts>=3;
 const Icon=trouble?CircleAlertIcon:CircleCheckIcon;
 const showPace=queue.running+queue.waiting>0||pace.some(p=>p.arrived+p.finished+p.other>0);
 return <div className="@container space-y-3 text-sm tabular-nums">
 <div className="flex flex-wrap items-center gap-x-4 gap-y-1">
 <h3 className="inline-flex items-center gap-2 font-semibold"><Icon aria-hidden className={trouble?"size-4 text-warning":"size-4 text-success"}/>{fix?.[0]??headlines[verdict]}</h3>
 {timeouts>=3&&<span className="font-medium text-warning">{timeouts} timeouts in 2 hours</span>}
 {growingSince&&<span className="inline-flex items-center gap-1 text-muted-foreground"><ArrowUpRightIcon className="size-4" aria-hidden/>Backlog growing for {since(growingSince)}</span>}
 {drainSeconds!=null&&<span className="inline-flex items-center gap-1 text-muted-foreground"><ArrowDownRightIcon className="size-4" aria-hidden/>About {durationText(drainSeconds)} to clear at this pace</span>}
 {fix&&<InlineLink tone="action" render={<Link to={fix[2]} params={{workspaceSlug}}/>}>{fix[1]}</InlineLink>}
 </div>
 {holds.map(h=><div key={h.reason} className="flex flex-wrap items-baseline gap-x-3"><strong className="text-xl">{h.amount.toLocaleString()}</strong><span>changes on hold</span><span className="text-muted-foreground">Oldest {since(h.oldest)}</span></div>)}
 {showPace&&<div className="grid items-start gap-x-10 gap-y-3 @3xl:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]">
 <Pace pace={pace}/>
 <dl className="grid grid-cols-[minmax(0,1fr)_auto_auto] items-center gap-x-3 gap-y-2">
 <dt className="flex items-center gap-2 font-medium"><ClockIcon className="size-4" aria-hidden/>Waiting</dt><dd className="text-right font-semibold">{queue.waiting.toLocaleString()}</dd><dd className="text-right text-xs text-muted-foreground">{queue.oldestWaitingSince&&<>Oldest {since(queue.oldestWaitingSince)}</>}</dd>
 {stages.map((s,i)=>{const Step=steps[i]??ClipboardCheckIcon;return <div className="contents" key={s.name}><dt className="flex items-center gap-2"><Step aria-hidden className="size-4 text-muted-foreground"/>{labels[s.name]}</dt><dd className="text-right font-semibold">{s.amount}</dd><dd className="text-right text-xs text-muted-foreground">{s.amount>0&&s.median!=null&&<>Usually {durationText(s.median)}</>}</dd></div>})}
 </dl></div>}
 </div>
}
