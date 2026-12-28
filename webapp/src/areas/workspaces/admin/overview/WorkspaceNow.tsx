import { Link } from "@tanstack/react-router";
import { CircleCheckIcon } from "lucide-react";
import type { ActiveComparison, MentoringActivity } from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	queueTotal,
	queueItemState,
	type QueueItemState,
} from "@/areas/reviews/admin/practice-reviews/review-queue";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import type { ReviewQueueState } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableHead, TableHeader, TableRow } from "@/components/ui/table";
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

/** One comparison occupies one row. The count and the table use exactly the same rows. */
export function WorkspaceNow({ workspaceSlug, queue, mentoring, comparisons }: WorkspaceNowProps) {
	const reviews = queue.status === "ready" ? queue.queue : undefined;
	const activity = mentoring.status === "ready" ? mentoring.activity : undefined;
	const tests = comparisons.status === "ready" ? comparisons.comparisons : undefined;
	const rows = [
		...(reviews?.head.map((item) => ({
			state: queueItemState(item),
			row: (
				<WorkspaceRunRow
					key={item.jobId}
					queue={reviews}
					item={item}
					openReview={(id) => <DetailStackLink entry={reviewLevel(id)} single />}
				/>
			),
		})) ?? []),
		...(activity?.active.map((run, i) => {
			const state = stateOf(run.state === "LEASED", run.hold);
			const turn = run.operation !== "FEEDBACK";
			return {
				state,
				row: (
					<RunRow
						key={JSON.stringify([run.since, run.operation, run.participant, i])}
						kind={turn ? "Mentoring turn" : "Feedback"}
						state={state}
						since={run.since}
						asOf={activity.asOf}
						reason={delayLabel(run.hold)}
						details={<RunFacts run={run} />}
					>
						{run.participant ?? (turn ? "Mentor reply" : "Feedback delivery")}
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
						kind="Calibration comparison"
						state={state}
						reason={delayLabel(hold)}
						since={group.startedAt}
						asOf={asOf}
						details={
							<>
								<p className="text-sm">
									Tests on saved work send no feedback and leave live results and standing
									unchanged.
								</p>
								<ul className="divide-y">
									{group.tests.map((test, i) => (
										<li
											className="flex flex-wrap items-center gap-x-4 gap-y-1 py-2"
											key={test.startedAt.toISOString() + i}
										>
											<span>Test {i + 1}</span>
											<span className="capitalize">{test.state.toLowerCase()}</span>
											<span>{delayLabel(test.hold)}</span>
											<RunFacts run={test} />
											<span className="ml-auto tabular-nums">
												{durationText(
													Math.max(
														0,
														(test.completedAt ?? asOf).getTime() - test.startedAt.getTime(),
													) / 1000,
												)}
											</span>
										</li>
									))}
								</ul>
							</>
						}
					>
						{group.tests.length} {group.tests.length === 1 ? "test" : "tests"} on saved work
					</RunRow>
				),
			};
		}) ?? []),
	];
	const held = rows.some((row) => row.state === "held");
	const more = reviews ? Math.max(0, queueTotal(reviews) - reviews.head.length) : 0;
	const idle = reviews && activity && tests && rows.length === 0 && more === 0;
	return (
		<Section
			title="Now"
			actions={
				<div className="flex flex-wrap gap-3 text-sm tabular-nums">
					{(["running", "waiting", "held"] as const).map((state) => {
						const total = rows.filter((row) => row.state === state).length;
						return total > 0 ? (
							<span key={state}>
								{total} {state === "held" ? "on hold" : state}
							</span>
						) : null;
					})}
					{held && (
						<InlineLink
							tone="action"
							render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
						>
							Check budget
						</InlineLink>
					)}
				</div>
			}
		>
			<Card size="sm">
				<CardContent className="@container flex min-h-14 flex-col justify-center gap-3">
					{idle === true && (
						<p className="flex items-center gap-2 text-sm text-muted-foreground">
							<CircleCheckIcon aria-hidden className="size-4" />
							Nothing waits or runs.
						</p>
					)}
					{rows.length > 0 && (
						<Table aria-label="Current runs">
							<TableHeader>
								<TableRow variant="static">
									<TableHead className="w-full pl-1">Run</TableHead>
									<TableHead className="px-0">State</TableHead>
									<TableHead className="px-0 text-right">Elapsed</TableHead>
								</TableRow>
							</TableHeader>
							{rows.map(({ row }) => row)}
						</Table>
					)}
					{more > 0 && (
						<InlineLink
							tone="action"
							render={
								<ReviewListLink
									workspaceSlug={workspaceSlug}
									destination={{ list: "reviews", search: { status: ["RUNNING", "QUEUED"] } }}
								/>
							}
						>
							View all active reviews ({more} more)
						</InlineLink>
					)}
					{queue.status !== "ready" && <ReadStatus state={queue} name="the queue" />}
					{mentoring.status !== "ready" && <ReadStatus state={mentoring} name="mentoring" />}
					{comparisons.status !== "ready" && <ReadStatus state={comparisons} name="Calibration" />}
				</CardContent>
			</Card>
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
