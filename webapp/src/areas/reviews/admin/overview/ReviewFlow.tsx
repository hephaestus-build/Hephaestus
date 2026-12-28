import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import {
	ArrowRightIcon,
	CircleAlertIcon,
	CircleCheckIcon,
	ClockIcon,
	WorkflowIcon,
	PackageOpenIcon,
	ClipboardCheckIcon,
	MessagesSquareIcon,
} from "lucide-react";
import type { ReviewQueue, ReviewFlowHour, ReviewFlowHold, ReviewQueueItem } from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { durationText } from "@/lib/dates";
import { elapsedTime, labels, stageTime } from "./review-flow";
import { delayLabel } from "./WorkspaceRunRow";

const headlines = {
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
const arrow = <ArrowRightIcon aria-hidden className="ms-1 inline size-3.5" />;

function HourBars({
	pace,
	metric,
	scale,
	hold,
}: {
	pace: ReviewFlowHour[];
	metric: "arrived" | "finished" | "open" | "held";
	scale?: number;
	hold?: ReviewFlowHold;
}) {
	const values = pace.map((hour, i) => (metric === "held" ? (hold?.hourly[i] ?? 0) : hour[metric]));
	const max = scale ?? Math.max(1, ...values);
	const name = {
		arrived: "Requested",
		finished: "Finished",
		open: "Open reviews",
		held: "Held changes",
	}[metric];
	const bars = (
		<span
			className={cn(
				"flex h-10 w-full items-end gap-1 rounded-xs text-muted-foreground group-hover:bg-muted group-focus-visible:ring-2 group-focus-visible:ring-ring",
				metric === "finished" && "text-success",
				metric === "held" && "text-warning",
			)}
			aria-hidden
		>
			{pace.map((hour, i) => {
				const n = values[i] ?? 0;
				return (
					<span
						key={hour.start.toISOString()}
						className={cn(
							"h-(--height) min-w-0 flex-1 rounded-t-xs bg-current",
							n > 0 ? "min-h-px" : "min-h-0.5 bg-border",
						)}
						style={{ "--height": `${(100 * n) / max}%` }}
					/>
				);
			})}
		</span>
	);
	if (values.every((n) => n === 0)) {
		return <div className="w-full">{bars}</div>;
	}
	return (
		<Tooltip toggleable type="description">
			<TooltipTrigger aria-label={`${name} by hour`} className="group block w-full cursor-help">
				{bars}
			</TooltipTrigger>
			<TooltipContent>
				<div className="font-medium">{name} by hour</div>
				<dl className="mt-1 grid grid-cols-[1fr_auto] gap-x-6 gap-y-1 tabular-nums">
					{pace.map((h, i) => {
						const end = clock(new Date(h.start.getTime() + 3_600_000));
						return (
							<div key={h.start.toISOString()} className="contents">
								<dt>{metric === "open" ? end : `${clock(h.start)} – ${end}`}</dt>
								<dd className="text-right font-medium">{values[i]?.toLocaleString()}</dd>
							</div>
						);
					})}
				</dl>
			</TooltipContent>
		</Tooltip>
	);
}

function HeldChanges({
	hold,
	pace,
	workspaceSlug,
	asOf,
}: {
	hold: ReviewFlowHold;
	pace: ReviewFlowHour[];
	workspaceSlug: string;
	asOf: Date;
}) {
	const { reason, amount, oldest, hourly } = hold;
	const fix =
		reason === "MODEL" || reason === "BUDGET" || reason === "PAUSED" ? fixes[reason] : undefined;
	const recent = hourly.reduce((n, value) => n + value, 0);
	return (
		<div className="grid gap-x-10 gap-y-3 border-s-2 border-destructive ps-4 @3xl:grid-cols-[1.4fr_1fr]">
			<div className="space-y-2">
				<div className="flex flex-wrap items-baseline gap-x-4 gap-y-1">
					<h3 className="font-semibold">{fix?.[0] ?? "Reviews on hold"}</h3>
					{fix && (
						<InlineLink tone="prose" render={<Link to={fix[2]} params={{ workspaceSlug }} />}>
							{fix[1]}
							{arrow}
						</InlineLink>
					)}
				</div>
				<div className="flex flex-wrap items-baseline gap-x-5 gap-y-1">
					<strong className="text-lg">
						{amount.toLocaleString()} {amount === 1 ? "change" : "changes"} on hold
					</strong>
					<span>Oldest {elapsedTime(oldest, asOf)}</span>
					<span>{recent.toLocaleString()} from the last 6 hours</span>
				</div>
				<p className="text-xs text-muted-foreground">
					Older changes can expire while reviews are on hold.
				</p>
			</div>
			{recent > 0 && (
				<div className="space-y-1 text-xs text-muted-foreground">
					<div>Held changes by arrival time</div>
					<HourBars pace={pace} hold={hold} metric="held" />
					<div className="flex justify-between">
						<span>6 hours ago</span>
						<span>Now</span>
					</div>
				</div>
			)}
		</div>
	);
}

function WorkLink({ item }: { item: ReviewQueueItem }) {
	const Icon = reviewedWorkIcon(item.item.kind, item.item.provider ?? undefined);
	return (
		<InlineLink
			tone="prose"
			title={item.item.title ?? item.item.label}
			render={<DetailStackLink entry={reviewLevel(item.reviewId)} single />}
		>
			<Icon aria-hidden className="me-1 inline size-3.5" />
			{item.item.label}
			{item.item.title != null && <span className="sr-only"> {item.item.title}</span>}
		</InlineLink>
	);
}

function traffic(pace: ReviewFlowHour[]) {
	const total = (
		key: "arrived" | "finished" | "failed" | "other" | "timeouts" | "failedTimeouts",
	) => pace.reduce((n, p) => p[key] + n, 0);
	const failed = total("failed");
	const timeouts = total("timeouts");
	const cancelled = total("other");
	const requested = total("arrived");
	const finished = total("finished");
	const history = requested + finished + failed + cancelled + timeouts > 0;
	return {
		requested,
		finished,
		history,
		failed,
		timeouts,
		cancelled,
		failedTimeouts: total("failedTimeouts"),
	};
}

function reviewStatus(queue: ReviewQueue, { failed, timeouts }: ReturnType<typeof traffic>) {
	const { profile, asOf, heldForBudget, oldestWaitingSince: oldest } = queue;
	const flow = profile?.flow;

	const verdict = flow?.verdict ?? "ACTIVE";
	const stalled = verdict === "STALLED";
	const behind = verdict === "FALLING_BEHIND";
	const high = flow?.stages.find((s) => s.name === "WAITING")?.p90;
	const late = oldest != null && high != null && asOf.getTime() - oldest.getTime() > 1000 * high;
	const slow = flow?.stages.find(
		(s) =>
			s.name !== "WAITING" &&
			s.p90 != null &&
			s.oldest != null &&
			asOf.getTime() - s.oldest.getTime() > s.p90 * 1000,
	);
	const waitHead = queue.head.find(
		(item) =>
			item.status === "QUEUED" &&
			!item.heldForBudget &&
			oldest != null &&
			item.since.getTime() === oldest.getTime(),
	);
	const delay = delayLabel(waitHead?.delayReason);
	const affected = stalled || behind || late || slow !== undefined || delay != null;
	const held = heldForBudget > 0;
	let title = headlines[verdict];
	if (held) {
		title = "Reviews waiting for budget";
	} else if (!stalled && !behind && verdict !== "RECOVERING") {
		if (delay != null) {
			title = delay;
		} else if (late) {
			title = "Longer wait than usual";
		} else if (slow) {
			title =
				slow.name === "FEEDBACK"
					? "Feedback is taking longer than usual"
					: "Review is taking longer than usual";
		} else if (timeouts > 0) {
			title = "Recent timeouts";
		} else if (failed > 0) {
			title = "Recent review failures";
		}
	}
	const warning = affected || timeouts > 0 || failed > 0 || held;
	const healthy = verdict === "KEEPING_UP" || verdict === "RECOVERING";
	let Status = healthy ? CircleCheckIcon : ClockIcon;
	let tone = healthy ? "text-success" : "text-muted-foreground";
	if (warning) {
		Status = CircleAlertIcon;
		tone = stalled || held ? "text-destructive" : "text-warning";
	}
	return { title, Status, tone, delay, waitHead };
}

const stageLayout =
	"grid min-w-0 items-center gap-x-2 gap-y-1 @max-xl:grid-cols-[1fr_auto] @max-xl:border-b @max-xl:pb-2 @max-xl:[&>div:last-child]:col-span-2 @max-xl:[&>div:last-child]:empty:hidden @xl:py-1 @xl:flex @xl:flex-col @xl:items-stretch @xl:border-s @xl:px-3 @xl:first:border-0 @xl:first:ps-0 @xl:last:pe-0";
const stepIcons = {
	WAITING: ClockIcon,
	PREPARING: PackageOpenIcon,
	REVIEW: ClipboardCheckIcon,
	FEEDBACK: MessagesSquareIcon,
};
const stepOrder = ["WAITING", "PREPARING", "REVIEW", "FEEDBACK"] as const;

function ReviewStep({
	name,
	queue,
	workspaceSlug,
	delay,
}: {
	name: (typeof stepOrder)[number];
	queue: ReviewQueue;
	workspaceSlug: string;
	delay: string | null;
}) {
	const flow = queue.profile?.flow;
	const stage = flow?.stages.find((s) => s.name === name);
	const wait = name === "WAITING";
	const amount = wait ? queue.waiting : stage?.amount;
	const since = wait ? queue.oldestWaitingSince : stage?.oldest;
	const over = stage?.aboveUsual ?? 0;
	const stalled = wait && flow?.verdict === "STALLED";
	const stopped = wait && (flow?.holds.length ?? 0) > 0;
	const warning = over > 0 || (wait && (delay != null || flow?.verdict === "FALLING_BEHIND"));
	const Icon = stepIcons[name];
	const active = amount != null && amount > 0;
	const tone = cn(
		!active && "text-muted-foreground",
		warning && "text-warning",
		stalled && "text-destructive",
	);
	return (
		<li
			className={cn(
				stageLayout,
				(warning || stalled) && "rounded-sm bg-warning/5 @max-xl:p-2",
				stalled && "bg-destructive/5",
				stopped && "border-destructive @max-xl:border-t-2 @xl:border-s-2",
			)}
		>
			<div className={cn("flex items-center gap-1.5 font-medium", tone)}>
				<Icon aria-hidden className="size-4 shrink-0" />
				{labels[name]}
			</div>
			<div className={cn("text-xl font-semibold tracking-tight", tone)}>
				{wait && queue.waiting > 0 ? (
					<InlineLink
						tone="prose"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: "reviews", search: { queueState: "WAITING" } }}
							/>
						}
					>
						{queue.waiting.toLocaleString()}
						<span className="sr-only"> waiting</span>
						{arrow}
					</InlineLink>
				) : (
					(amount?.toLocaleString() ?? "—")
				)}
			</div>
			<div className="flex flex-wrap gap-x-4 gap-y-1 text-xs @xl:flex-col">
				{since && active && (
					<span className={cn("font-medium", tone)}>
						{elapsedTime(since, queue.asOf)} {wait ? "longest wait" : "longest"}
					</span>
				)}
				{stage?.p90 != null && active && (
					<span className="text-muted-foreground">90% within {stageTime(stage.p90)}</span>
				)}
				{over > 0 && (
					<span className={cn("font-medium", tone)}>{over.toLocaleString()} longer than usual</span>
				)}
			</div>
		</li>
	);
}

function ReviewVolume({
	pace,
	metric,
	total,
	max,
}: {
	pace: ReviewFlowHour[];
	metric: "arrived" | "finished";
	total: number;
	max: number;
}) {
	const incoming = metric === "arrived";
	const Icon = incoming ? WorkflowIcon : CircleCheckIcon;
	return (
		<li className={cn(stageLayout, total === 0 && "text-muted-foreground")}>
			<div className="flex items-center gap-1.5 font-medium">
				<Icon
					aria-hidden
					className={cn("size-4 shrink-0", !incoming && total > 0 && "text-success")}
				/>
				{incoming ? "Requested" : "Finished"}
			</div>
			<div className="flex flex-wrap items-baseline justify-between gap-x-2">
				<span className="text-xl font-semibold tracking-tight">
					{pace.length > 0 ? total.toLocaleString() : "—"}
				</span>
				{pace.length > 0 && <span className="text-xs text-muted-foreground">Last 6 h</span>}
			</div>
			{pace.length > 0 && (
				<div className="w-full">
					<HourBars pace={pace} metric={metric} scale={max} />
				</div>
			)}
		</li>
	);
}

function RecentFailures({
	totals,
	workspaceSlug,
}: {
	totals: ReturnType<typeof traffic>;
	workspaceSlug: string;
}) {
	const { failed, failedTimeouts, timeouts, cancelled } = totals;
	if (failed + timeouts + cancelled === 0) {
		return null;
	}
	return (
		<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-xs @3xl:ms-auto @3xl:max-w-64 @3xl:justify-end">
			{failed > 0 && (
				<InlineLink
					tone="prose"
					render={
						<ReviewListLink
							workspaceSlug={workspaceSlug}
							destination={{ list: "reviews", search: { status: ["FAILED"], liveOnly: true } }}
						/>
					}
				>
					<span className="font-semibold text-destructive">{failed.toLocaleString()} failed</span>
					<span className="sr-only"> · All failed reviews</span>
					{arrow}
				</InlineLink>
			)}
			{cancelled > 0 && <span>{cancelled.toLocaleString()} cancelled</span>}
			<span className="text-muted-foreground">Last 6 hours</span>
			{failedTimeouts > 0 && (
				<span className="text-warning">
					{failedTimeouts.toLocaleString()} of {failed.toLocaleString()} reached the time limit
				</span>
			)}
			{timeouts > failedTimeouts && (
				<span className="text-warning">
					{(timeouts - failedTimeouts).toLocaleString()} {failedTimeouts > 0 ? "other " : ""}timed
					out
				</span>
			)}
		</div>
	);
}

function Backlog({ pace, growingSince }: { pace: ReviewFlowHour[]; growingSince?: Date }) {
	const open = pace.at(-1)?.open;
	if (open == null || pace.every((h) => h.open === 0)) {
		return null;
	}
	return (
		<div className="flex items-center gap-4 text-xs">
			<div className="min-w-32 space-y-1">
				<div className="font-medium">
					{open.toLocaleString()} open {open === 1 ? "review" : "reviews"}
				</div>
				<div className="text-muted-foreground">
					{growingSince ? `Rising since ${clock(growingSince)}` : "End of each hour"}
				</div>
			</div>
			<div className="w-36 max-w-full flex-1">
				<HourBars pace={pace} metric="open" />
			</div>
		</div>
	);
}

/** The ends count events in six hours. The four stages between them show current work. */
export function ReviewFlow({
	queue,
	workspaceSlug,
}: {
	queue: ReviewQueue;
	workspaceSlug: string;
}) {
	const { profile, asOf, running, heldForBudget } = queue;
	const flow = profile?.flow;
	const pace = flow?.pace ?? [];
	const totals = traffic(pace);
	const { title, Status, tone, delay, waitHead } = reviewStatus(queue, totals);
	const next = profile?.next[0];
	const max = Math.max(1, ...pace.flatMap((h) => [h.arrived, h.finished]));
	const holds = flow?.holds ?? [];
	const quiet =
		queue.waiting + running + heldForBudget === 0 && !totals.history && holds.length === 0;
	return (
		<div className="@container space-y-3 text-sm tabular-nums">
			{holds.map((hold) => (
				<HeldChanges
					key={hold.reason}
					hold={hold}
					asOf={asOf}
					pace={pace}
					workspaceSlug={workspaceSlug}
				/>
			))}
			<div className="flex flex-wrap items-center justify-between gap-2 empty:hidden">
				{holds.length === 0 && !quiet && (
					<h3 className="inline-flex items-center gap-2 font-semibold">
						<Status aria-hidden className={cn("size-4", tone)} />
						{title}
					</h3>
				)}
				{running > 0 && (
					<InlineLink
						className="ms-auto"
						tone="prose"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: "reviews", search: { queueState: "RUNNING" } }}
							/>
						}
					>
						{running.toLocaleString()} running{arrow}
					</InlineLink>
				)}
			</div>
			<ol
				aria-label="Review stages"
				className="grid gap-y-3 @xl:grid-cols-3 @5xl:grid-cols-[repeat(4,1fr)_minmax(11.5rem,1fr)_1fr]"
			>
				<ReviewVolume pace={pace} metric="arrived" total={totals.requested} max={max} />
				{stepOrder.map((name) => (
					<ReviewStep
						key={name}
						name={name}
						queue={queue}
						workspaceSlug={workspaceSlug}
						delay={delay}
					/>
				))}
				<ReviewVolume pace={pace} metric="finished" total={totals.finished} max={max} />
			</ol>
			<div className="flex flex-wrap items-center gap-x-6 gap-y-3 text-xs empty:hidden">
				<Backlog pace={pace} growingSince={flow?.growingSince} />
				{waitHead && (
					<span>
						Oldest <WorkLink item={waitHead} />
					</span>
				)}
				{next && next.jobId !== waitHead?.jobId && (
					<span>
						Next up <WorkLink item={next} />
					</span>
				)}
				{delay != null && delay !== title && <span className="text-warning">{delay}</span>}
				{flow?.drainSeconds != null && (
					<span>About {durationText(flow.drainSeconds)} to clear at this pace</span>
				)}
				{heldForBudget > 0 && (
					<>
						<InlineLink
							tone="prose"
							render={
								<ReviewListLink
									workspaceSlug={workspaceSlug}
									destination={{ list: "reviews", search: { queueState: "HELD" } }}
								/>
							}
						>
							{heldForBudget.toLocaleString()} on hold{arrow}
						</InlineLink>
						<InlineLink
							tone="prose"
							render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
						>
							Check budget{arrow}
						</InlineLink>
					</>
				)}
				<RecentFailures totals={totals} workspaceSlug={workspaceSlug} />
			</div>
		</div>
	);
}
