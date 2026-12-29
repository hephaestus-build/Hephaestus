import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import {
	ArrowRightIcon,
	ChevronRightIcon,
	CircleAlertIcon,
	CircleCheckIcon,
	ClockAlertIcon,
	ClockIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import type { ReviewQueue, ReviewFlowHour, ReviewFlow as Flow } from "@/api/types.gen";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { durationText } from "@/lib/dates";
import { formatNumber, formatOptionalNumber } from "@/lib/numbers";
import { elapsedTime, labels, stageTime } from "@/lib/review-flow";
import { oldestWaiting } from "./review-flow";
import { delayLabel } from "./WorkspaceRunRow";

const headlines = {
	IDLE: "No reviews in progress",
	KEEPING_UP: "Reviews are keeping up",
	RECOVERING: "Reviews are catching up",
	STALLED: "No reviews finished in the last 2 hours",
	FALLING_BEHIND: "Reviews are falling behind",
	BLOCKED: "Reviews on hold",
	ACTIVE: "Reviews in progress",
};
const fixes = {
	MODEL: ["No review model available", "Choose a model", "/w/$workspaceSlug/admin/models"],
	BUDGET: ["Reviews need an AI budget", "Check budget", "/w/$workspaceSlug/admin/usage"],
	PAUSED: [
		"Automatic reviews paused",
		"Review settings",
		"/w/$workspaceSlug/admin/practices/review",
	],
} as const;
function holdAction(reason: string) {
	return reason === "MODEL" || reason === "BUDGET" || reason === "PAUSED"
		? fixes[reason]
		: undefined;
}

const clock = (date: Date) =>
	date.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
const arrow = <ArrowRightIcon aria-hidden className="ms-1 inline size-3.5" />;

export function traffic(pace: ReviewFlowHour[]) {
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

export function reviewStatus(queue: ReviewQueue, { failed, timeouts }: ReturnType<typeof traffic>) {
	const { profile, heldForBudget } = queue;
	const flow = profile?.flow;

	const verdict = flow?.verdict ?? (queue.running + queue.waiting > 0 ? "ACTIVE" : "IDLE");
	const stalled = verdict === "STALLED";
	const behind = verdict === "FALLING_BEHIND";
	const late = flow?.stages.some((stage) => stage.name === "WAITING" && stage.delayed) ?? false;
	const slow = flow?.stages.find((stage) => stage.name !== "WAITING" && stage.delayed);
	const delay = delayLabel(oldestWaiting(queue)?.delayReason);
	const affected = stalled || behind || late || slow !== undefined || delay != null;
	const held = heldForBudget > 0;
	let title = headlines[verdict];
	if (held) {
		title = "Reviews on hold due to budget limits";
	} else if (!stalled && !behind && verdict !== "RECOVERING") {
		if (delay != null) {
			title = delay;
		} else if (late) {
			title = "Reviews are waiting longer than usual";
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
	let tone = "text-muted-foreground";
	if (warning) {
		Status = CircleAlertIcon;
		tone = stalled || held ? "text-destructive" : "text-warning";
	}
	return { title, Status, tone, delay, idle: verdict === "IDLE" && !warning };
}

function History({
	flow,
	workspaceSlug,
	totals,
}: {
	flow: Flow;
	workspaceSlug: string;
	totals: ReturnType<typeof traffic>;
}) {
	const { pace, holds, growingSince, drainSeconds } = flow;

	const { failed, failedTimeouts, cancelled, timeouts } = totals;
	const held = pace.map((_, i) => holds.reduce((n, h) => n + (h.hourly[i] ?? 0), 0));
	const recent = held.reduce((n, value) => n + value, 0);
	const stalled = growingSince != null && pace.slice(-2).every((hour) => hour.finished === 0);
	const max = Math.max(1, ...pace.flatMap((h) => [h.arrived, h.finished]), ...held);
	const open = pace.at(-1)?.open;
	const first = pace[0];
	const initial = first && first.open - first.arrived + first.finished + first.failed + first.other;
	const levels = initial == null ? [] : [initial, ...pace.map((hour) => hour.open)];
	const peak = Math.max(1, ...levels);
	const series = totals.history
		? [
				{
					label: "Requested",
					value: totals.requested,
					color: "bg-muted-foreground/50",
					counts: pace.map((h) => h.arrived),
				},
				{
					label: "Finished",
					value: totals.finished,
					color: "bg-foreground/85",
					counts: pace.map((h) => h.finished),
				},
			]
		: [];
	if (recent > 0) {
		series.push({ label: "Changes held", value: recent, color: "bg-warning", counts: held });
	}
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle render={<h3>Last 6 hours</h3>} />
			</CardHeader>
			<CardContent className="@container flex flex-1 flex-col">
				<div className="grid flex-1 grid-cols-1 gap-y-2 @2xl:grid-cols-[auto_minmax(0,1fr)] @2xl:items-center @2xl:gap-x-8">
					{series.length > 0 && (
						<>
							<dl className="flex flex-wrap gap-x-6 gap-y-2 @2xl:max-w-72">
								{series.map((s) => (
									<div key={s.label}>
										<dt className="flex items-center gap-1.5 text-xs text-muted-foreground">
											<span className={cn("size-2 rounded-xs", s.color)} />
											{s.label}
										</dt>
										<dd className="text-xl font-semibold tracking-tight">
											{s.value.toLocaleString()}
										</dd>
									</div>
								))}
							</dl>
							<div className="flex min-w-0 flex-col">
								<div
									className="flex min-h-16 flex-1 items-end border-b @2xl:h-16 @2xl:flex-none"
									role="group"
									aria-label="Reviews by hour"
								>
									{pace.map((h, i) => {
										const start = clock(h.start);
										const end = clock(new Date(h.start.getTime() + 3_600_000));
										const values = series.map((s) => s.counts[i] ?? 0);
										return (
											<Tooltip key={h.start.toISOString()} toggleable type="description">
												<TooltipTrigger
													className="group relative flex-1 cursor-help self-stretch"
													aria-label={`From ${start} to ${end}`}
												>
													<span
														aria-hidden
														className="absolute inset-0 flex items-end justify-center gap-0.5 rounded-xs group-hover:bg-muted group-focus-visible:ring-2 group-focus-visible:ring-ring"
													>
														{series.map((s, k) => (
															<span
																key={s.label}
																className={cn(
																	"h-(--height) w-1/4 max-w-5 rounded-t-xs",
																	s.color,
																	(values[k] ?? 0) > 0 && "min-h-px",
																)}
																style={{ "--height": `${(100 * (values[k] ?? 0)) / max}%` }}
															/>
														))}
													</span>
												</TooltipTrigger>
												<TooltipContent>
													<div className="font-medium">
														{start} – {end}
													</div>
													<dl className="mt-1 grid grid-cols-[1fr_auto] gap-x-5 text-right tabular-nums">
														{series.map((s, k) => (
															<div key={s.label} className="contents">
																<dt className="text-left">{s.label}</dt>
																<dd>{values[k]?.toLocaleString()}</dd>
															</div>
														))}
														{holds.length > 1 &&
															holds.map((hold) => (
																<div key={hold.reason} className="contents">
																	<dt className="text-left">
																		{holdAction(hold.reason)?.[0] ?? "On hold"}
																	</dt>
																	<dd>{formatOptionalNumber(hold.hourly[i])}</dd>
																</div>
															))}
														<dt className="text-left">Open at end of hour</dt>
														<dd>{h.open.toLocaleString()}</dd>
														{h.failed > 0 && (
															<>
																<dt className="text-left">Failed</dt>
																<dd>{h.failed}</dd>
															</>
														)}
													</dl>
												</TooltipContent>
											</Tooltip>
										);
									})}
								</div>
							</div>
						</>
					)}
					{initial != null && open != null && (totals.history || open > 0) && (
						<>
							<div className={cn("space-y-1", stalled && "text-destructive")}>
								<div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1">
									<span className="font-medium">Open reviews</span>
									<span className="inline-flex items-center gap-2 text-lg font-semibold">
										{formatNumber(initial)}
										<ArrowRightIcon aria-hidden className="size-4" />
										<span className="sr-only">to</span>
										{formatNumber(open)}
									</span>
								</div>
								{growingSince && <div className="text-xs">Rising since {clock(growingSince)}</div>}
								{drainSeconds != null && (
									<div className="text-xs text-muted-foreground">
										About {durationText(drainSeconds)} to clear at this pace
									</div>
								)}
							</div>
							<svg
								aria-hidden
								className={cn("h-10 w-full", stalled && "text-destructive")}
								preserveAspectRatio="none"
								viewBox="0 0 96 28"
							>
								<polyline
									fill="none"
									stroke="currentColor"
									strokeWidth="1.5"
									vectorEffect="non-scaling-stroke"
									strokeLinejoin="round"
									points={levels.map((n, i) => `${i * 16},${26 - (n * 24) / peak}`).join(" ")}
								/>
							</svg>
						</>
					)}
					<div className="flex justify-between text-xs text-muted-foreground @2xl:col-start-2">
						<span>6 hours ago</span>
						<span>Now</span>
					</div>
				</div>
				{failed + timeouts + cancelled > 0 && (
					<div className="mt-3 flex flex-wrap gap-x-3 gap-y-1 border-t pt-3 text-xs">
						{failed > 0 && (
							<InlineLink
								tone="prose"
								render={
									<ReviewListLink
										workspaceSlug={workspaceSlug}
										destination={{
											list: "reviews",
											search: { status: ["FAILED"], liveOnly: true },
										}}
									/>
								}
							>
								<span className="font-semibold text-destructive">
									{failed.toLocaleString()} failed
								</span>
								<span className="sr-only"> · All failed reviews</span>
								{arrow}
							</InlineLink>
						)}
						{failedTimeouts > 0 && (
							<span>
								{failedTimeouts.toLocaleString()} of {failed.toLocaleString()} reached the time
								limit
							</span>
						)}
						{timeouts > failedTimeouts && (
							<span>
								{(timeouts - failedTimeouts).toLocaleString()} {failedTimeouts > 0 ? "other " : ""}
								timed out
							</span>
						)}
						{cancelled > 0 && <span>{cancelled.toLocaleString()} canceled</span>}
					</div>
				)}
			</CardContent>
		</Card>
	);
}

function Stages({ queue, workspaceSlug }: { queue: ReviewQueue; workspaceSlug: string }) {
	const flow = queue.profile?.flow;
	return (
		<ol
			aria-label="Review stages"
			className="grid overflow-hidden rounded-lg bg-muted/50 @4xl:grid-cols-4"
		>
			{Object.entries(labels).map(([name, label], index) => {
				const stage = flow?.stages.find((s) => s.name === name);
				const wait = name === "WAITING";
				const amount = wait ? queue.waiting : stage?.amount;
				const since = wait ? queue.oldestWaitingSince : stage?.oldest;
				const high = stage?.p90;
				const over = stage?.aboveUsual ?? 0;
				const slow = stage?.delayed === true;
				const stalled = wait && flow?.verdict === "STALLED";
				const tone = cn(
					(amount ?? 0) === 0 && "text-muted-foreground",
					slow && "text-warning",
					stalled && "text-destructive",
				);
				return (
					<li
						key={name}
						className={cn(
							"relative grid grid-cols-[3rem_minmax(0,1fr)] items-center gap-x-2 gap-y-0.5 px-3 py-3 @4xl:block @4xl:px-5 @4xl:py-4",
							slow && "bg-warning/5",
							stalled && "bg-destructive/5",
						)}
					>
						{index > 0 && (
							<ChevronRightIcon
								aria-hidden
								className="absolute start-7 top-0 z-10 size-4 -translate-y-1/2 rotate-90 text-muted-foreground @4xl:start-0 @4xl:top-1/2 @4xl:-translate-x-1/2 @4xl:rotate-0"
							/>
						)}
						<div
							className={cn(
								"row-span-3 text-center text-2xl font-semibold tracking-tight @4xl:me-2 @4xl:inline-block",
								tone,
							)}
						>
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
									<span className={tone}>{formatNumber(queue.waiting)}</span>
									<span className="sr-only"> waiting</span>
								</InlineLink>
							) : (
								formatOptionalNumber(amount)
							)}
						</div>
						<span className={cn("inline-flex items-center gap-1 font-medium", tone)}>
							{label}
							{slow && <ClockAlertIcon aria-hidden className="size-3.5" />}
						</span>
						{since && (amount ?? 0) > 0 && (
							<div className="text-xs text-pretty @4xl:mt-1">
								{(amount ?? 0) > 1 && (
									<span className={slow ? "text-foreground" : "sr-only"}>Longest </span>
								)}
								<span className="font-medium text-foreground">
									{elapsedTime(since, queue.asOf)}
								</span>
								{high != null && (
									<span className={slow ? "text-foreground" : "text-muted-foreground"}>
										, usually under <span className="whitespace-nowrap">{stageTime(high)}</span>
									</span>
								)}
							</div>
						)}
						{over > 0 && (amount ?? 0) > 1 && (
							<div className={cn("text-xs font-medium @4xl:mt-1", tone)}>
								{formatNumber(over)} over the usual time
							</div>
						)}
					</li>
				);
			})}
		</ol>
	);
}

export function ReviewFlow({
	queue,
	workspaceSlug,
	runs,
	compact = false,
	otherWorkIdle = false,
	headline = true,
}: {
	queue: ReviewQueue;
	workspaceSlug: string;
	runs?: ReactNode;
	compact?: boolean;
	otherWorkIdle?: boolean;
	/** False where a line above already gives the status in words. */
	headline?: boolean;
}) {
	const flow = queue.profile?.flow;
	const totals = traffic(flow?.pace ?? []);
	const { title, Status, tone, delay, idle } = reviewStatus(queue, totals);
	const holds = flow?.holds ?? [];
	const active = queue.running + queue.waiting > 0;
	const quiet = otherWorkIdle && idle;
	const last =
		quiet && flow ? [...flow.pace].reverse().find((hour) => hour.finished > 0) : undefined;
	const showHistory =
		flow != null &&
		(totals.history ||
			flow.pace.some((h) => h.open > 0) ||
			holds.some((h) => h.hourly.some((count) => count > 0)));
	const history = showHistory && (
		<History flow={flow} workspaceSlug={workspaceSlug} totals={totals} />
	);
	return (
		<div className="@container grid gap-4 text-sm tabular-nums">
			{(headline || active || holds.length > 0 || queue.heldForBudget > 0) && (
				<Card size="sm">
					{holds.map(({ reason, amount, oldest }) => {
						const fix = holdAction(reason);
						return (
							<CardHeader key={reason}>
								<CardTitle
									render={
										<h3 className="flex flex-wrap items-center justify-between gap-2">
											<span className="flex items-center gap-2">
												<CircleAlertIcon className="size-4 shrink-0 text-destructive" aria-hidden />
												{fix?.[0] ?? "Reviews on hold"}
											</span>
											{fix && (
												<InlineLink
													tone="prose"
													render={<Link to={fix[2]} params={{ workspaceSlug }} />}
												>
													{fix[1]}
													{arrow}
												</InlineLink>
											)}
										</h3>
									}
								/>
								<CardDescription>
									<div className="flex flex-wrap items-baseline gap-x-4 gap-y-1">
										<strong className="text-foreground">
											{amount.toLocaleString()} {amount === 1 ? "change" : "changes"} on hold
										</strong>
										<span>Oldest {elapsedTime(oldest, queue.asOf)}</span>
										{otherWorkIdle && !active && <span>Nothing is running</span>}
										<span>Older changes can expire while reviews are on hold.</span>
									</div>
								</CardDescription>
							</CardHeader>
						);
					})}
					{headline && holds.length === 0 && (
						<CardHeader>
							<CardTitle
								render={
									<h3 className="flex items-center gap-2">
										<Status aria-hidden className={cn("size-4 shrink-0", tone)} />
										{quiet ? "No reviews running or queued" : title}
									</h3>
								}
							/>
							{last && (
								<CardDescription>
									Last review finished between {clock(last.start)} and{" "}
									{clock(new Date(last.start.getTime() + 3_600_000))}.
								</CardDescription>
							)}
							{delay != null && delay !== title && <CardDescription>{delay}</CardDescription>}
						</CardHeader>
					)}
					{active && (
						<CardContent>
							<Stages queue={queue} workspaceSlug={workspaceSlug} />
						</CardContent>
					)}
					{queue.heldForBudget > 0 && (
						<CardContent>
							<div className="flex flex-wrap items-center gap-x-6 gap-y-1 text-xs">
								<InlineLink
									tone="prose"
									render={
										<ReviewListLink
											workspaceSlug={workspaceSlug}
											destination={{ list: "reviews", search: { queueState: "HELD" } }}
										/>
									}
								>
									{queue.heldForBudget.toLocaleString()} on hold{arrow}
								</InlineLink>
								{!holds.some((h) => h.reason === "BUDGET") && (
									<InlineLink
										tone="prose"
										render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
									>
										Check budget{arrow}
									</InlineLink>
								)}
							</div>
						</CardContent>
					)}
				</Card>
			)}
			{runs == null ? (
				history
			) : (
				<div
					className={cn(
						"grid gap-4",
						!compact && showHistory && "@4xl:grid-cols-[minmax(0,1.7fr)_minmax(19rem,1fr)]",
					)}
				>
					{runs}
					{history}
				</div>
			)}
		</div>
	);
}
