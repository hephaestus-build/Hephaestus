import { Link } from "@tanstack/react-router";
import { ArrowRightIcon, CircleAlertIcon, CircleCheckIcon, ClockIcon } from "lucide-react";
import type {
	ReviewQueue,
	ReviewFlowHour,
	ReviewFlowHold,
	ReviewQueueItem,
	ReviewQueueState,
} from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { durationText } from "@/lib/dates";
import { elapsedTime, stageTime } from "./review-flow";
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

function Hours({
	pace,
	hold,
	growingSince,
}: {
	pace: ReviewFlowHour[];
	hold?: ReviewFlowHold;
	growingSince?: Date;
}) {
	const values = hold?.hourly ?? pace.map((h) => h.open);
	const max = Math.max(1, ...values);
	return (
		<div className="min-w-0 space-y-2">
			<div className="flex flex-wrap justify-between gap-1 text-xs text-muted-foreground">
				<span>
					{hold ? "Held changes by arrival time" : "Open reviews at the end of each hour"}
				</span>
				{growingSince && <span>Rising since {clock(growingSince)}</span>}
			</div>
			<div
				role="group"
				aria-label={hold ? "Held changes by hour" : "Reviews by hour"}
				className="flex"
			>
				{pace.map((p, i) => {
					const n = values[i] ?? 0;
					const time = clock(p.start);
					const range = `${time} – ${clock(new Date(p.start.getTime() + 3_600_000))}`;
					return (
						<Tooltip key={p.start.toISOString()} toggleable type="description">
							<TooltipTrigger
								className="group min-w-0 flex-1"
								aria-label={
									hold ? `${range}, ${n} changes still on hold` : `${range}, ${n} open reviews`
								}
							>
								<span className="flex flex-col items-center gap-1 rounded-xs px-0.5 group-hover:bg-muted group-focus-visible:ring-2 group-focus-visible:ring-ring">
									<span className="flex h-10 w-full items-end border-b">
										<span
											className="h-(--bar-height) w-full rounded-t-xs bg-muted-foreground group-hover:bg-foreground group-focus-visible:bg-foreground"
											style={{ "--bar-height": `${(100 * n) / max}%` }}
										/>
									</span>
									<span className="text-xs font-medium">{n.toLocaleString()}</span>
								</span>
							</TooltipTrigger>
							<TooltipContent>
								<div className="font-medium">{range}</div>
								{hold ? (
									<span>{n.toLocaleString()} changes still on hold</span>
								) : (
									<dl className="grid grid-cols-[1fr_auto] gap-x-4">
										<dt>Requested</dt>
										<dd>{p.arrived}</dd>
										<dt>Finished, including partial</dt>
										<dd>{p.finished}</dd>
										<dt>Failed</dt>
										<dd>{p.failed}</dd>
										<dt>Cancelled</dt>
										<dd>{p.other}</dd>
										{p.timeouts > 0 && (
											<>
												<dt>Timed out</dt>
												<dd>{p.timeouts}</dd>
											</>
										)}
										<dt>Open at end</dt>
										<dd>{p.open}</dd>
									</dl>
								)}
							</TooltipContent>
						</Tooltip>
					);
				})}
			</div>
			<div className="flex justify-between text-xs text-muted-foreground">
				<span>{hold ? "6 hours ago" : "5 hours ago"}</span>
				<span>Now</span>
			</div>
		</div>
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
			{recent > 0 && <Hours pace={pace} hold={hold} />}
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
	const total = (key: "arrived" | "finished" | "failed" | "other" | "timeouts") =>
		pace.reduce((n, p) => p[key] + n, 0);
	const failed = total("failed");
	const timeouts = total("timeouts");
	const cancelled = total("other");
	const requested = total("arrived");
	const finished = total("finished");
	const history = requested + finished + failed + cancelled + timeouts > 0;
	return { requested, finished, history, failed, timeouts, cancelled };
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
	const inspect = affected || verdict === "RECOVERING" || failed > 0 || timeouts > 0;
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
	return { title, Status, tone, inspect, high, delay, waitHead, held };
}

function RecentFailures({
	totals: { failed, timeouts },
	workspaceSlug,
}: {
	totals: ReturnType<typeof traffic>;
	workspaceSlug: string;
}) {
	if (failed === 0 && timeouts === 0) {
		return null;
	}
	return (
		<div className="flex flex-wrap items-baseline gap-x-4 gap-y-1">
			{failed > 0 && <strong className="text-destructive">{failed.toLocaleString()} failed</strong>}
			{timeouts > 0 && <span className="text-warning">{timeouts.toLocaleString()} timed out</span>}
			<span className="text-xs text-muted-foreground">Last 6 hours</span>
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
					All failed reviews{arrow}
				</InlineLink>
			)}
		</div>
	);
}

/** Lead with the exception. A quiet queue needs only its pace and links to the current work. */
export function ReviewFlow({
	queue,
	workspaceSlug,
}: {
	queue: ReviewQueue;
	workspaceSlug: string;
}) {
	const { profile, asOf, waiting, running, heldForBudget, oldestWaitingSince: oldest } = queue;
	const flow = profile?.flow;
	const next = profile?.next[0];
	const pace = flow?.pace ?? [];
	const totals = traffic(pace);
	const { requested, finished, history, cancelled } = totals;
	const { title, Status, tone, inspect, high, delay, waitHead, held } = reviewStatus(queue, totals);
	const showChart = inspect && pace.filter((p) => p.open > 0).length > 1;
	const holds = flow?.holds ?? [];
	const counts = (state: ReviewQueueState, n: number, label: string) => (
		<InlineLink
			tone="prose"
			render={
				<ReviewListLink
					workspaceSlug={workspaceSlug}
					destination={{ list: "reviews", search: { queueState: state } }}
				/>
			}
		>
			{n.toLocaleString()} {label}
			{arrow}
		</InlineLink>
	);
	const aged =
		profile?.groups.filter((g) => g.state === "WAITING").reduce((n, g) => n + g.fiveOrMore, 0) ?? 0;
	const showQueue = running + waiting + heldForBudget > 0 || history;
	const showWait = oldest != null && inspect;
	return (
		<div className="@container space-y-3 text-sm tabular-nums empty:hidden">
			{holds.map((hold) => (
				<HeldChanges
					key={hold.reason}
					hold={hold}
					asOf={asOf}
					pace={pace}
					workspaceSlug={workspaceSlug}
				/>
			))}
			{showQueue && (
				<>
					<div className="flex flex-wrap items-center gap-x-6 gap-y-2">
						<h3 className="inline-flex items-center gap-2 font-semibold">
							<Status aria-hidden className={`size-4 ${tone}`} />
							{title}
						</h3>
						{history && (
							<div className="order-last flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-muted-foreground @4xl:order-none">
								<span>Last 6 hours</span>
								<span>
									<b className="font-medium text-foreground">{requested.toLocaleString()}</b>{" "}
									requested
								</span>
								<span>
									<b className="font-medium text-foreground">{finished.toLocaleString()}</b>{" "}
									finished
								</span>
								{cancelled > 0 && <span>{cancelled} cancelled</span>}
							</div>
						)}
						{!inspect && oldest && (
							<span className="text-xs text-muted-foreground">
								Longest wait {elapsedTime(oldest, asOf)}
							</span>
						)}
						<div className="flex flex-wrap items-center gap-x-5 gap-y-2 empty:hidden @2xl:ms-auto">
							{waiting > 0 && counts("WAITING", waiting, "waiting")}
							{running > 0 && counts("RUNNING", running, "running")}
							{held && counts("HELD", heldForBudget, "on hold")}
						</div>
					</div>
					{(inspect || held) && (
						<div
							className={
								showChart
									? "grid items-start gap-x-10 gap-y-3 border-t pt-3 @2xl:grid-cols-[1.2fr_1fr]"
									: "space-y-2"
							}
						>
							<div className="space-y-2">
								{showWait && (
									<div className="flex flex-wrap items-baseline gap-x-4 gap-y-1">
										<strong className="text-lg">{elapsedTime(oldest, asOf)} longest wait</strong>
										{high != null && (
											<span className="text-xs text-muted-foreground">
												90% usually start within {stageTime(high)}
											</span>
										)}
									</div>
								)}
								{flow?.drainSeconds != null && (
									<span className="block">
										About {durationText(flow.drainSeconds)} to clear at this pace
									</span>
								)}
								{showWait && (
									<div className="flex flex-wrap items-baseline gap-x-5 gap-y-1 empty:hidden">
										{aged > 0 && <span>{aged.toLocaleString()} waiting 5 min or more</span>}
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
										{delay != null && delay !== title && (
											<span className="text-warning">{delay}</span>
										)}
									</div>
								)}
								<RecentFailures totals={totals} workspaceSlug={workspaceSlug} />
								{held && (
									<InlineLink
										tone="prose"
										render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
									>
										Check budget{arrow}
									</InlineLink>
								)}
							</div>
							{showChart && <Hours pace={pace} growingSince={flow?.growingSince} />}
						</div>
					)}
				</>
			)}
		</div>
	);
}
