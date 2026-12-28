import { Link } from "@tanstack/react-router";
import { CircleCheckIcon, ClockIcon, PauseIcon, TriangleAlertIcon } from "lucide-react";
import type {
	ActiveComparison,
	MentoringActivity,
	ReviewQueue,
	WorkspaceRunDay,
} from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	oldestWaitSeconds,
	waitsLong,
	queueItemState,
	type QueueItemState,
} from "@/areas/reviews/admin/practice-reviews/review-queue";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import type { ReviewQueueState } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";

import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { durationText } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { delayLabel, RunFacts, RunRow, WorkspaceRunRow } from "./WorkspaceRunRow";

export type MentoringState = PanelState<{ activity: MentoringActivity }>;
interface WorkspaceNowProps {
	workspaceSlug: string;
	queue: ReviewQueueState;
	/** Daily run totals for the last 30 days, independent of the Activity period. */
	baseline?: WorkspaceRunDay[];
	mentoring: MentoringState;
	comparisons: PanelState<{ comparisons: ActiveComparison[] }>;
}

function averageRun(days: WorkspaceRunDay[] | undefined, operation: string | null) {
	if (!days || operation === null) {
		return;
	}
	let count = 0;
	let elapsed = 0;
	for (const day of days) {
		if (day.operation === operation && day.outcome === "COMPLETED" && day.elapsed !== undefined) {
			count += day.amount;
			elapsed += day.elapsed;
		}
	}
	return count >= 5 && elapsed > 0 ? elapsed / count : undefined;
}

function stateOf(running: boolean, hold?: string): QueueItemState {
	if (running) {
		return "running";
	}
	return hold === "BUDGET" ? "held" : "waiting";
}

function testStatus(test: ActiveComparison["tests"][number]) {
	if (test.state === "QUEUED") {
		return delayLabel(test.hold) ?? "waiting";
	}
	return test.state === "COMPLETE" ? "completed" : test.state.toLowerCase();
}
const lanes = [
	{ state: "running", query: "RUNNING", label: "running", Icon: Spinner },
	{ state: "waiting", query: "WAITING", label: "waiting", Icon: ClockIcon },
	{ state: "held", query: "HELD", label: "on hold", Icon: PauseIcon },
] as const;

/** Review totals include work beyond the visible queue. Each saved comparison occupies one row. */
export function WorkspaceNow({
	workspaceSlug,
	queue,
	mentoring,
	comparisons,
	baseline,
}: WorkspaceNowProps) {
	const reviews = queue.status === "ready" ? queue.queue : undefined;
	const activity = mentoring.status === "ready" ? mentoring.activity : undefined;
	const tests = comparisons.status === "ready" ? comparisons.comparisons : undefined;
	const profile = reviews?.profile;
	const next = profile?.next ?? [];
	// The queue head is oldest first. Its delayed jobs still explain a wait even when they cannot run next.
	const seen = new Set<string>();
	const visible = reviews
		? [...next, ...reviews.head]
				.filter((item) => {
					const state = queueItemState(item);
					if (
						state === "waiting" &&
						next.length > 0 &&
						item.delayReason == null &&
						!next.includes(item)
					) {
						return false;
					}
					const key = state + item.reviewId;
					if (seen.has(key)) {
						return false;
					}
					seen.add(key);
					return true;
				})
				.map((item) => ({
					state: queueItemState(item),
					row: (
						<WorkspaceRunRow
							key={item.jobId}
							queue={reviews}
							averageSeconds={averageRun(
								baseline,
								item.operation === "MENTORING" ? "FEEDBACK" : item.operation,
							)}
							item={item}
							openReview={(id) => <DetailStackLink entry={reviewLevel(id)} single />}
						/>
					),
				}))
		: [];
	const other = [
		...(activity?.active.map((run, i) => {
			const state = stateOf(run.state === "LEASED", run.hold);
			const turn = run.operation !== "FEEDBACK";
			return {
				state,

				row: (
					<RunRow
						key={JSON.stringify([run.since, run.operation, run.participant, i])}
						kind={turn ? "Mentor reply" : "Mentor after review"}
						state={state}
						since={run.since}
						asOf={activity.asOf}
						averageSeconds={averageRun(baseline, run.operation)}
						reason={delayLabel(run.hold)}
						details={<RunFacts run={run} />}
					>
						{run.participant ?? (turn ? "Participant unavailable" : "Preparing support")}
					</RunRow>
				),
			};
		}) ?? []),
		...(tests?.map((group) => {
			const pending = group.tests.filter((test) => test.state === "QUEUED");
			const hold =
				pending.length > 0 && pending.every((test) => test.hold === pending[0]?.hold)
					? pending[0]?.hold
					: undefined;
			const state = stateOf(group.running, hold);
			const asOf = activity?.asOf ?? reviews?.asOf ?? new Date();
			return {
				state,

				row: (
					<RunRow
						key={group.comparisonId}
						kind="Calibration"
						state={state}
						reason={delayLabel(hold)}
						since={group.startedAt}
						asOf={asOf}
						details={
							<ul className="space-y-1 text-xs">
								{group.tests.map((test, i) => (
									<li
										key={test.startedAt.toISOString() + i}
										className="flex flex-wrap items-baseline gap-x-2"
									>
										<span>
											Test {i + 1} · {testStatus(test)}
										</span>
										<RunFacts run={test} />
									</li>
								))}
							</ul>
						}
					>
						{group.tests.length === 1 ? "Testing saved work" : "Comparing versions on saved work"}
					</RunRow>
				),
			};
		}) ?? []),
	];
	const rows = [...visible, ...other];
	const oldest = reviews && oldestWaitSeconds(reviews);
	const groups = lanes
		.map(({ state, query, label, Icon }) => {
			const listed = rows.filter((row) => row.state === state);
			const reviewCount = (state === "held" ? reviews?.heldForBudget : reviews?.[state]) ?? 0;
			const more = Math.max(0, reviewCount - visible.filter((row) => row.state === state).length);
			const total = listed.length + more;
			const heldReviews = state === "held" && total === reviewCount;
			const noun = total === 1 ? "review" : "reviews";
			const title = heldReviews ? `${total} ${noun} on hold` : `${total} ${label}`;
			return { state, query, label, Icon, listed, reviewCount, more, total, title, heldReviews };
		})
		.filter((g) => g.total > 0);
	const idle = reviews && activity && tests && groups.length === 0;
	const hourly =
		profile && (profile.arrived > 0 || profile.finished > 0 || reviews.waiting > 0)
			? profile
			: undefined;
	return (
		<Section
			title="Now"
			actions={
				hourly ? (
					<span className="flex flex-wrap gap-x-2 text-xs text-muted-foreground tabular-nums">
						<span>Reviews in the last hour</span>
						<span className="font-medium text-foreground">
							{hourly.arrived} requested · {hourly.finished} finished
						</span>
					</span>
				) : undefined
			}
		>
			<div className="@container flex min-h-14 flex-col justify-center gap-3">
				{idle === true && (
					<p className="flex items-center gap-2 text-sm text-muted-foreground">
						<CircleCheckIcon aria-hidden className="size-4" />
						Nothing waits or runs.
					</p>
				)}
				<div className="divide-y empty:hidden">
					{groups.map(
						({ state, query, label, Icon, listed, reviewCount, more, title, heldReviews }) => (
							<section
								key={state}
								className="grid min-w-0 items-start gap-x-6 text-sm tabular-nums @4xl:grid-cols-[11rem_minmax(0,1fr)]"
							>
								<div className="flex flex-wrap items-center gap-x-3 gap-y-1 pt-3 @4xl:flex-col @4xl:items-start @4xl:pb-3">
									<h3 className="flex items-center gap-2 font-semibold">
										<Icon
											aria-hidden
											className={state === "held" ? "size-4 text-warning" : "size-4"}
										/>
										{heldReviews && more > 0 ? (
											<InlineLink
												tone="action"
												render={
													<ReviewListLink
														workspaceSlug={workspaceSlug}
														destination={{ list: "reviews", search: { queueState: query } }}
													/>
												}
											>
												{title}
											</InlineLink>
										) : (
											title
										)}
									</h3>
									{state === "waiting" && oldest !== undefined && reviews && (
										<span className="inline-flex items-center gap-1 text-xs text-muted-foreground @4xl:text-balance">
											{waitsLong(reviews) && (
												<>
													<TriangleAlertIcon aria-hidden className="size-3.5 text-warning" />
													<span className="sr-only">Long wait. </span>
												</>
											)}
											<span>
												Oldest review wait{" "}
												<span className="whitespace-nowrap">{durationText(oldest)}</span>
											</span>
										</span>
									)}
									{more > 0 && state !== "held" && profile && (
										<QueueBreakdown profile={profile} state={query} count={reviewCount} />
									)}
								</div>
								<div className="min-w-0">
									{state === "held" && (
										<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 py-3 has-[+ul]:pb-0">
											<span>Waiting for budget</span>
											<InlineLink
												size="sm"
												tone="action"
												render={
													<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />
												}
											>
												Check budget
											</InlineLink>
										</div>
									)}
									{state === "waiting" && next.length > 1 && (
										<p className="pt-3 text-xs font-medium text-muted-foreground">
											Next in the review queue
										</p>
									)}
									{listed.length > 0 && (
										<ul aria-label={`${label} operations`} className="divide-y divide-border/60">
											{listed.map(({ row }) => row)}
										</ul>
									)}
									{more > 0 && !heldReviews && (
										<InlineLink
											tone="action"
											className="my-3"
											render={
												<ReviewListLink
													workspaceSlug={workspaceSlug}
													destination={{ list: "reviews", search: { queueState: query } }}
												/>
											}
										>
											View {reviewCount === 1 ? "1 review" : `all ${reviewCount} reviews`} {label}
										</InlineLink>
									)}
								</div>
							</section>
						),
					)}
				</div>
				{queue.status !== "ready" && <ReadStatus state={queue} name="the queue" />}
				{mentoring.status !== "ready" && <ReadStatus state={mentoring} name="mentoring" />}
				{comparisons.status !== "ready" && <ReadStatus state={comparisons} name="Calibration" />}
			</div>
		</Section>
	);
}
function QueueBreakdown({
	profile,
	state,
	count,
}: {
	profile: NonNullable<ReviewQueue["profile"]>;
	state: string;
	count: number;
}) {
	const groups = profile.groups.filter((group) => group.state === state);
	if (groups.length === 0) {
		return null;
	}
	const sum = (field: "amount" | "underMinute" | "oneToFive" | "fiveOrMore") =>
		groups.reduce((n, g) => n + g[field], 0);
	const ages = [
		["Under 1 min", sum("underMinute")],
		["1–4 min", sum("oneToFive")],
		["5 min or more", sum("fiveOrMore")],
	] as const;
	const labels = { REVIEW: "Review", MENTORING: "Mentoring", CALIBRATION: "Calibration" };
	return (
		<div className="flex w-full flex-wrap gap-x-5 gap-y-2 py-1 text-xs text-muted-foreground @4xl:flex-col">
			<dl className="grid grow grid-cols-[1fr_auto] items-baseline gap-x-3 gap-y-1">
				{groups.map((g) => (
					<div key={g.operation} className="contents">
						<dt>{labels[g.operation]}</dt>
						<dd className="font-medium text-foreground">{g.amount}</dd>
					</div>
				))}
				{count > sum("amount") && (
					<>
						<dt>Other</dt>
						<dd>{count - sum("amount")}</dd>
					</>
				)}
			</dl>
			{state === "WAITING" && (
				<dl
					aria-label="Review queue wait times"
					className="grid grow grid-cols-[1fr_auto] items-baseline gap-x-3 gap-y-1"
				>
					{ages.map(
						([label, amount]) =>
							amount > 0 && (
								<div key={label} className="contents">
									<dt>{label}</dt>
									<dd className="font-medium text-foreground">{amount}</dd>
								</div>
							),
					)}
				</dl>
			)}
		</div>
	);
}
function ReadStatus({ state, name }: { state: PanelState<never>; name: string }) {
	return state.status === "loading" ? (
		<Skeleton className="h-6 w-40" role="status" aria-label={`Loading ${name}`} />
	) : (
		<QueryErrorAlert
			title={`We could not load ${name}`}
			error={state.error}
			pending={state.pending}
			onRetry={state.onRetry}
		/>
	);
}
