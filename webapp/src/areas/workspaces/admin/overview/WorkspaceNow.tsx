import { Link } from "@tanstack/react-router";
import { CircleCheckIcon, ClockIcon, PauseIcon, TriangleAlertIcon } from "lucide-react";
import type { ActiveComparison, MentoringActivity } from "@/api/types.gen";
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
	mentoring: MentoringState;
	comparisons: PanelState<{ comparisons: ActiveComparison[] }>;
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
export function WorkspaceNow({ workspaceSlug, queue, mentoring, comparisons }: WorkspaceNowProps) {
	const reviews = queue.status === "ready" ? queue.queue : undefined;
	const activity = mentoring.status === "ready" ? mentoring.activity : undefined;
	const tests = comparisons.status === "ready" ? comparisons.comparisons : undefined;
	const visible =
		reviews?.head.map((item) => ({
			state: queueItemState(item),
			row: (
				<WorkspaceRunRow
					key={item.jobId}
					queue={reviews}
					item={item}
					openReview={(id) => <DetailStackLink entry={reviewLevel(id)} single />}
				/>
			),
		})) ?? [];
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
			return { state, query, label, Icon, listed, reviewCount, more, total };
		})
		.filter((g) => g.total > 0);
	const idle = reviews && activity && tests && groups.length === 0;
	const recentHour = reviews !== undefined && (reviews.finishedLastHour > 0 || waitsLong(reviews));
	const finished = recentHour ? reviews.finishedLastHour : reviews?.finishedLastDay;
	return (
		<Section
			title="Now"
			actions={
				finished !== undefined && (finished > 0 || recentHour) ? (
					<span className="text-sm text-muted-foreground tabular-nums">
						{finished} {finished === 1 ? "review" : "reviews"} finished in the last{" "}
						{recentHour ? "hour" : "24 hours"}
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
					{groups.map(({ state, query, label, Icon, listed, reviewCount, more, total }) => (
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
									{total} {label}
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
								{state === "held" && (
									<InlineLink
										size="sm"
										tone="action"
										render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
									>
										Check budget
									</InlineLink>
								)}
							</div>
							<div className="min-w-0">
								{listed.length > 0 && (
									<ul aria-label={`${label} operations`} className="divide-y divide-border/60">
										{listed.map(({ row }) => row)}
									</ul>
								)}
								{more > 0 && (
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
					))}
				</div>
				{queue.status !== "ready" && <ReadStatus state={queue} name="the queue" />}
				{mentoring.status !== "ready" && <ReadStatus state={mentoring} name="mentoring" />}
				{comparisons.status !== "ready" && <ReadStatus state={comparisons} name="Calibration" />}
			</div>
		</Section>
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
