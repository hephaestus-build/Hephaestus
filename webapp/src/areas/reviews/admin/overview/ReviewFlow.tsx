import { Link } from "@tanstack/react-router";
import { ArrowDownRightIcon, CircleAlertIcon, CircleCheckIcon, ClockIcon } from "lucide-react";
import type { ReviewQueue } from "@/api/types.gen";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { ReviewFlowChart } from "@/components/patterns/metrics/ReviewFlowChart";
import { InlineLink } from "@/components/ui/inline-link";
import { durationText } from "@/lib/dates";
import { elapsedTime } from "@/lib/review-flow";

const headlines: Record<string, string> = {
	IDLE: "No reviews in progress",
	KEEPING_UP: "Keeping up",
	RECOVERING: "Catching up",
	STALLED: "No reviews finished in two hours",
	FALLING_BEHIND: "Falling behind",
	BLOCKED: "Reviews on hold",
	ACTIVE: "Reviews in progress",
};
const fixes = {
	MODEL: ["No review model available", "Choose a model", "/w/$workspaceSlug/admin/models"],
	BUDGET: ["Reviews need budget", "Check budget", "/w/$workspaceSlug/admin/usage"],
	PAUSED: [
		"Automatic reviews paused",
		"Review settings",
		"/w/$workspaceSlug/admin/practices/review",
	],
} as const;
export function ReviewFlow({
	queue,
	workspaceSlug,
}: {
	queue: ReviewQueue;
	workspaceSlug: string;
}) {
	const flow = queue.profile?.flow;
	if (!flow) {
		return null;
	}
	const { pace, verdict, holds, stages, drainSeconds, timeouts } = flow;
	const since = (date: Date) => elapsedTime(date, queue.asOf);
	const issue = holds.length === 1 ? holds[0]?.reason : undefined;
	const fix =
		issue === "MODEL" || issue === "PAUSED" || issue === "BUDGET" ? fixes[issue] : undefined;
	const blocked = verdict === "STALLED" || verdict === "BLOCKED";
	const behind = verdict === "FALLING_BEHIND";
	let Icon = blocked || behind ? CircleAlertIcon : CircleCheckIcon;
	let color = behind ? "text-warning" : "text-success";
	if (verdict === "ACTIVE" || verdict === "IDLE") {
		Icon = ClockIcon;
		color = "text-muted-foreground";
	}
	if (blocked) {
		color = "text-destructive";
	}
	const showPace =
		queue.running + queue.waiting > 0 ||
		pace.some((p) => p.arrived + p.finished + p.failed + p.other > 0);
	return (
		<div className="@container space-y-4 text-sm tabular-nums">
			<div className="flex flex-wrap items-center gap-x-4 gap-y-1">
				<h3 className="inline-flex items-center gap-2 font-semibold">
					<Icon aria-hidden className={`size-4 ${color}`} />
					{fix?.[0] ?? headlines[verdict]}
				</h3>
				{(verdict === "KEEPING_UP" || verdict === "RECOVERING" || (behind && timeouts < 3)) && (
					<span className="text-xs text-muted-foreground">Last 2 hours</span>
				)}
				{timeouts >= 3 && (
					<span className="font-medium text-warning">{timeouts} timeouts in 2 hours</span>
				)}
				{drainSeconds != null && (
					<span className="inline-flex items-center gap-1 text-muted-foreground">
						<ArrowDownRightIcon className="size-4" aria-hidden />
						About {durationText(drainSeconds)} to clear at this pace
					</span>
				)}
				{fix && (
					<InlineLink tone="action" render={<Link to={fix[2]} params={{ workspaceSlug }} />}>
						{fix[1]}
					</InlineLink>
				)}
				{verdict === "STALLED" && (
					<InlineLink
						tone="action"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: "reviews", search: { queueState: "WAITING" } }}
							/>
						}
					>
						Open waiting reviews
					</InlineLink>
				)}
			</div>
			{holds.map((h) => (
				<div key={h.reason} className="space-y-2">
					{holds.length > 1 &&
						(h.reason === "PAUSED" || h.reason === "MODEL" || h.reason === "BUDGET") && (
							<div className="flex gap-3">
								<strong>{fixes[h.reason][0]}</strong>
								<InlineLink
									tone="action"
									render={<Link to={fixes[h.reason][2]} params={{ workspaceSlug }} />}
								>
									{fixes[h.reason][1]}
								</InlineLink>
							</div>
						)}
					<dl className="flex flex-wrap gap-x-6 gap-y-2">
						{[
							["Changes on hold", h.amount.toLocaleString()],
							["From last 6 hours", h.recent.toLocaleString()],
							["Oldest change", since(h.oldest)],
						].map(([label, value]) => (
							<div key={label}>
								<dt className="text-xs text-muted-foreground">{label}</dt>
								<dd className="text-xl font-semibold">{value}</dd>
							</div>
						))}
					</dl>
				</div>
			))}
			{holds.length > 0 && (
				<p className="text-xs text-muted-foreground">
					Older changes can expire while reviews are on hold.
				</p>
			)}
			{showPace && (
				<ReviewFlowChart
					pace={pace}
					asOf={queue.asOf}
					blocked={blocked}
					growingSince={behind || verdict === "STALLED" ? flow.growingSince : undefined}
					stages={stages.map((stage) =>
						stage.name === "WAITING"
							? { ...stage, amount: queue.waiting, oldest: queue.oldestWaitingSince ?? undefined }
							: stage,
					)}
				/>
			)}
		</div>
	);
}
