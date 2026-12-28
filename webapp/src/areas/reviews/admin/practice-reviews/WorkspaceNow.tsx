import { Link } from "@tanstack/react-router";
import { ActivityIcon, CircleCheckIcon } from "lucide-react";
import type { ActiveComparison, MentoringActivity, PracticeComparison } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent } from "@/components/ui/card";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { durationText } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { queueTotal } from "./review-queue";
import { ReviewQueueNow, type ReviewQueueState } from "./ReviewQueueNow";
import { delayLabel } from "./WorkspaceRunRow";

export type MentoringState = PanelState<{ activity: MentoringActivity }>;
interface WorkspaceNowProps {
	workspaceSlug: string;
	queue: ReviewQueueState;
	mentoring: MentoringState;
	comparisons: PanelState<{ comparisons: ActiveComparison[] }>;
	selected?: string;
	onSelect: (id: string | undefined) => void;
	comparison: PanelState<{ tests: PracticeComparison["tests"] }>;
}

/** Runs in this workspace at the last read. A comparison expands only when the reader asks for its tests. */
export function WorkspaceNow({
	workspaceSlug,
	queue,
	mentoring,
	comparisons,
	selected,
	onSelect,
	comparison,
}: WorkspaceNowProps) {
	const emptyQueue = queue.status === "ready" && queueTotal(queue.queue) === 0;
	const idle =
		emptyQueue &&
		mentoring.status === "ready" &&
		mentoring.activity.active.length === 0 &&
		comparisons.status === "ready" &&
		comparisons.comparisons.length === 0;
	const held =
		(queue.status === "ready" && queue.queue.heldForBudget > 0) ||
		(mentoring.status === "ready" &&
			mentoring.activity.active.some((row) => row.hold === "BUDGET"));
	return (
		<Section
			title="Now"
			actions={
				held ? (
					<InlineLink
						tone="action"
						render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
					>
						Check budget
					</InlineLink>
				) : undefined
			}
		>
			<Card size="sm">
				<CardContent className="@container flex min-h-14 flex-col justify-center gap-3">
					{idle && (
						<p className="flex items-center gap-2 text-sm text-muted-foreground">
							<CircleCheckIcon aria-hidden className="size-4" />
							Nothing waits or runs.
						</p>
					)}
					{!emptyQueue && <ReviewQueueNow embedded workspaceSlug={workspaceSlug} state={queue} />}
					{mentoring.status === "ready" ? (
						mentoring.activity.active.map((row) => {
							const running = row.state === "LEASED";
							const turns = row.count === 1 ? "turn" : "turns";
							const deliveries = row.count === 1 ? "feedback run" : "feedback runs";
							const reason = delayLabel(row.hold);
							let label = reason === null ? "Queued" : `Delayed · ${reason}`;
							if (row.hold === "BUDGET") {
								label = "On hold for budget";
							}
							return (
								<div
									key={JSON.stringify([row.operation, row.state, row.hold])}
									className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm"
								>
									<span className="mr-auto font-medium">
										Mentoring · {row.count} {row.operation === "TURN" ? turns : deliveries}
									</span>
									<span className="inline-flex items-center gap-1.5">
										{running && (
											<ActivityIcon aria-hidden className="size-3.5 motion-safe:animate-pulse" />
										)}
										{running ? "Running" : label}
									</span>
									<span className="text-muted-foreground tabular-nums">
										{row.count > 1 ? "Oldest · " : ""}
										{durationText(
											Math.max(0, mentoring.activity.asOf.getTime() - row.since.getTime()) / 1000,
										)}
									</span>
								</div>
							);
						})
					) : (
						<ReadStatus state={mentoring} name="mentoring" />
					)}
					{comparisons.status === "ready" ? (
						comparisons.comparisons.map(({ comparisonId, startedAt, running }) => {
							const open = selected === comparisonId;
							return (
								<Collapsible
									key={comparisonId}
									open={open}
									onOpenChange={(expanded) => onSelect(expanded ? comparisonId : undefined)}
								>
									<CollapsibleSummary className="w-full flex-wrap">
										Calibration comparison
										<time
											className="mr-auto text-muted-foreground"
											dateTime={startedAt.toISOString()}
										>
											{startedAt.toLocaleString(undefined, {
												dateStyle: "short",
												timeStyle: "short",
											})}
										</time>
										<span className="inline-flex items-center gap-1.5">
											{running && (
												<ActivityIcon aria-hidden className="size-3.5 motion-safe:animate-pulse" />
											)}
											{running ? "Running" : "Queued"}
										</span>
									</CollapsibleSummary>
									<CollapsibleContent className="space-y-2 border-l pl-4 text-sm">
										<p className="text-muted-foreground">
											Tests use saved work. They send no feedback and leave live results and
											standing unchanged.
										</p>
										{comparison.status === "ready" ? (
											<ul className="divide-y">
												{comparison.tests.map((test, index) => (
													<li className="flex flex-wrap gap-3 py-2" key={test.reviewId}>
														<span className="mr-auto">
															{test.version === undefined
																? `Test ${index + 1}`
																: `Version ${test.version}`}{" "}
															{test.model}
														</span>
														{test.state.toLowerCase()}{" "}
														{test.elapsedSeconds !== undefined && durationText(test.elapsedSeconds)}
													</li>
												))}
											</ul>
										) : (
											<ReadStatus state={comparison} name="tests" />
										)}
									</CollapsibleContent>
								</Collapsible>
							);
						})
					) : (
						<ReadStatus state={comparisons} name="Calibration" />
					)}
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
