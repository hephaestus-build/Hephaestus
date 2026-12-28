import { Link } from "@tanstack/react-router";
import {
	ArrowDownRightIcon,
	CircleAlertIcon,
	CircleCheckIcon,
	ClockIcon,
	ClipboardCheckIcon,
	MessagesSquareIcon,
	PackageOpenIcon,
} from "lucide-react";
import type { ReviewQueue, ReviewFlowHour } from "@/api/types.gen";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { durationText } from "@/lib/dates";
import { elapsedTime, labels, stageTime } from "./review-flow";

const steps: Record<string, typeof ClockIcon> = {
	WAITING: ClockIcon,
	PREPARING: PackageOpenIcon,
	REVIEW: ClipboardCheckIcon,
	FEEDBACK: MessagesSquareIcon,
};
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
const clock = (date: Date) =>
	date.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });

function Pace({ pace, growingSince }: { pace: ReviewFlowHour[]; growingSince?: Date }) {
	const max = Math.max(1, ...pace.flatMap((p) => [p.arrived, p.finished + p.failed + p.other]));
	const peak = Math.max(1, ...pace.map((p) => p.open));
	const total = (key: "arrived" | "finished" | "failed" | "other") =>
		pace.reduce((n, p) => p[key] + n, 0);
	const line = pace.map((p, i) => [i * 100 + 50, 30 - (28 * p.open) / peak].join(",")).join(" ");
	return (
		<div className="min-w-0">
			<div className="flex flex-wrap items-center justify-between gap-1 text-xs text-muted-foreground">
				<span>Last 6 hours</span>
				{(
					[
						["arrived", "Requested", "bg-foreground"],
						["finished", "Finished", "bg-success"],
						["failed", "Failed", "bg-destructive"],
						["other", "Cancelled", "bg-muted-foreground"],
					] as const
				).map(([key, title, tone]) =>
					(key === "failed" || key === "other") && total(key) === 0 ? null : (
						<span key={key} className="inline-flex items-center gap-1">
							<span className={`size-2 rounded-xs ${tone}`} />
							{title}
							<b className="ms-0.5 text-sm text-foreground">{total(key).toLocaleString()}</b>
						</span>
					),
				)}
			</div>
			<div role="group" aria-label="Reviews by hour" className="relative mt-2 flex">
				{pace.map((p) => (
					<Tooltip key={p.start.toISOString()} toggleable type="description">
						<TooltipTrigger
							className="group min-w-0 flex-1"
							aria-label={`${clock(p.start)} · ${p.arrived} requested, ${p.finished} finished, ${
								p.failed
							} failed, ${p.other} cancelled, ${p.open} open`}
						>
							<span className="flex w-full flex-col items-center rounded-xs group-hover:bg-muted group-focus-visible:ring-2 group-focus-visible:ring-ring">
								<span className="flex h-14 w-full items-end justify-center gap-1 border-b">
									<span
										className="h-(--bar-height) w-1/3 max-w-4 rounded-t-xs bg-foreground"
										style={{ "--bar-height": `${(100 * p.arrived) / max}%` }}
									/>
									<span className="flex h-full w-1/3 max-w-4 flex-col justify-end">
										<span
											className="h-(--bar-height) bg-muted-foreground"
											style={{ "--bar-height": `${(100 * p.other) / max}%` }}
										/>
										<span
											className="h-(--bar-height) rounded-t-xs bg-destructive"
											style={{ "--bar-height": `${(100 * p.failed) / max}%` }}
										/>
										<span
											className="h-(--bar-height) bg-success"
											style={{ "--bar-height": `${(100 * p.finished) / max}%` }}
										/>
									</span>
								</span>
								<span className="mt-10 text-xs font-medium">{p.open.toLocaleString()}</span>
							</span>
						</TooltipTrigger>
						<TooltipContent>
							<div className="font-medium">
								{clock(p.start)} – {clock(new Date(p.start.getTime() + 3_600_000))}
							</div>
							<dl className="grid grid-cols-[1fr_auto] gap-x-4">
								<dt>Requested</dt>
								<dd>{p.arrived}</dd>
								<dt>Finished, including partial</dt>
								<dd>{p.finished}</dd>
								<dt>Failed</dt>
								<dd>{p.failed}</dd>
								<dt>Cancelled</dt>
								<dd>{p.other}</dd>
								<dt>Open at end</dt>
								<dd>{p.open}</dd>
							</dl>
						</TooltipContent>
					</Tooltip>
				))}
				<svg
					aria-hidden
					className="pointer-events-none absolute top-15 h-8 w-full"
					viewBox="0 0 600 32"
					preserveAspectRatio="none"
				>
					<polygon points={`50,32 ${line} 550,32`} className="fill-foreground/5" />
					<polyline
						points={line}
						fill="none"
						className="stroke-foreground"
						vectorEffect="non-scaling-stroke"
						strokeWidth={1.5}
					/>
				</svg>
			</div>
			<div className="mt-1 flex justify-between text-xs text-muted-foreground">
				<span>Open after each hour</span>
				{growingSince && <span>Rising since {clock(growingSince)}</span>}
				<span>Now</span>
			</div>
		</div>
	);
}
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
	const peak = Math.max(1, queue.waiting, ...stages.map((s) => s.amount));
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
				<div className="grid items-start gap-x-10 gap-y-4 @4xl:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]">
					<Pace
						pace={pace}
						growingSince={behind || verdict === "STALLED" ? flow.growingSince : undefined}
					/>
					<div className="grid grid-cols-[minmax(0,1fr)_auto_auto_auto] items-center gap-x-2 gap-y-2 @sm:gap-x-4">
						<div className="contents text-xs text-muted-foreground">
							<span>Stage</span>
							<span className="text-right">Now</span>
							<span className="text-right">Longest</span>
							<Tooltip toggleable type="description">
								<TooltipTrigger className="text-right">
									<span className="underline decoration-dotted underline-offset-4">90% within</span>
								</TooltipTrigger>
								<TooltipContent>
									Time for 9 in 10 successful first attempts over the last 30 days.
								</TooltipContent>
							</Tooltip>
						</div>
						{stages.map((s) => {
							const Step = steps[s.name] ?? ClipboardCheckIcon;
							const wait = s.name === "WAITING";
							const amount = wait ? queue.waiting : s.amount;
							const oldest = wait ? queue.oldestWaitingSince : s.oldest;
							const over =
								oldest != null &&
								((wait && blocked) ||
									(s.p90 != null && queue.asOf.getTime() - oldest.getTime() > 1000 * s.p90));
							return (
								<div
									className="col-span-full grid grid-cols-subgrid items-center gap-y-1"
									key={s.name}
								>
									<span className="flex items-center gap-2 wrap-anywhere">
										<Step aria-hidden className="hidden size-4 text-muted-foreground @sm:block" />
										{labels[s.name]}
									</span>
									<b className={over ? "text-right text-warning" : "text-right"}>
										{amount.toLocaleString()}
									</b>
									<span className={over ? "text-right font-semibold text-warning" : "text-right"}>
										{oldest ? since(oldest) : "—"}
									</span>
									<span className="text-right text-muted-foreground">
										{s.p90 == null ? "—" : stageTime(s.p90)}
									</span>
									<span className="col-span-full h-1 rounded-full bg-muted">
										<span
											className={
												over
													? "block h-full w-(--share) rounded-full bg-warning"
													: "block h-full w-(--share) rounded-full bg-muted-foreground"
											}
											style={{ "--share": `${(100 * amount) / peak}%` }}
										/>
									</span>
								</div>
							);
						})}
					</div>
				</div>
			)}
		</div>
	);
}
