import { cn } from "cn";
import type { ReactNode } from "react";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/lib/hooks/use-now";
import type { PanelState } from "@/lib/panel-state";
import { ReviewWorkflows } from "@/modules/reviews/workflows/ReviewWorkflows";
import { axisOf } from "./run-times";
import type { LiveReviewData, ReviewRuns, Selection, WorkflowRun } from "./shared/live-review";

import { ReviewChecks } from "./LiveChecks";
import { ReviewControls, type RepeatAction, type ReviewAction } from "./ReviewControls";
import { ReviewGlance } from "./ReviewGlance";
import { WorkflowRuns } from "./WorkflowRuns";

export type LiveReviewState = PanelState<{
	review: LiveReviewData;
	/** The review was read, and the history of one of its runs was not. */
	runsFailure?: ReviewRuns["failure"];
	/** How many runs have a history that the reader cannot open: it expired, was deleted, or is refused. */
	unavailableRuns?: number;
}>;

export interface LiveReviewProps {
	state: LiveReviewState;
	/** The open run, check or step. The route keeps it in the address. */
	selected?: Selection;
	onSelect: (selection?: Selection) => void;
	/** The open run, check or step with its record. */
	detail?: ReactNode;
	/** The live connection dropped. The page shows the last state it read. */
	reconnecting?: boolean;
	cancel?: ReviewAction;
	repeat?: RepeatAction;
	/** What Hephaestus says on the work itself. */
	comments?: ReactNode;
	workflowLink?: (run: WorkflowRun, name: ReactNode) => ReactNode;
}

/**
 * One Hephaestus review while it runs and after it: the work, whether each workflow has its answer,
 * the comments on the work, and the workflow runs with their steps. A test has checks by practice.
 * The same body serves a level of the drawer stack and a page.
 */
export function LiveReview({
	state,
	selected,
	onSelect,
	detail,
	reconnecting = false,
	cancel,
	repeat,
	comments,
	workflowLink,
}: LiveReviewProps) {
	const now = useNow();
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="Couldn’t load this review"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading review…">
				<div className="grid gap-6">
					<Skeleton aria-hidden className="h-6 w-2/3 max-w-xl" />
					<Skeleton aria-hidden className="h-2.5 w-full" />
					<Skeleton aria-hidden className="h-40 w-full" />
					<Skeleton aria-hidden className="h-56 w-full" />
				</div>
			</LoadingRegion>
		);
	}
	const { review, runsFailure, unavailableRuns = 0 } = state;
	const axis = axisOf(review, now);
	const open = selected !== undefined;
	return (
		<div className="@container/review grid min-w-0 gap-6 text-sm">
			<ReviewGlance
				review={review}
				now={now}
				actions={
					(cancel ?? repeat) && (
						<ReviewControls state={review.state} cancel={cancel} repeat={repeat} />
					)
				}
			/>
			{comments}
			{reconnecting && (
				<p role="status" className="text-sm text-muted-foreground">
					Reconnecting…
				</p>
			)}
			<div className="grid min-w-0 items-start gap-6 @5xl/review:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
				<div className={cn("grid min-w-0 gap-6", open && "@max-5xl/review:hidden")}>
					{review.workflows.length > 0 && (
						<Section title="Workflows" level={2}>
							<ReviewWorkflows
								workflows={review.workflows}
								own={review.personal}
								name={({ key, name }) => {
									const run = review.runs.find(({ workflow }) => workflow === key);
									return (
										run && (
											<Button
												variant="ghost"
												size="inline"
												className="min-w-0 shrink justify-start text-start"
												onClick={() => onSelect({ kind: "run", id: run.id })}
											>
												{name}
											</Button>
										)
									);
								}}
							/>
						</Section>
					)}
					{review.checks.length > 0 && (
						<Section title="Review checks" level={2}>
							<ReviewChecks review={review} selected={selected} onSelect={onSelect} />
						</Section>
					)}
					{review.runs.length > 0 && (
						<Section title="Workflow runs" level={2}>
							{runsFailure && (
								<QueryErrorAlert
									title={
										runsFailure.read
											? "We could not refresh the workflow runs. They show the last known state."
											: "Couldn’t load the workflow runs"
									}
									error={runsFailure.error}
									pending={runsFailure.pending}
									onRetry={runsFailure.onRetry}
								/>
							)}
							{unavailableRuns > 0 && (
								<p className="text-muted-foreground">
									{unavailableRuns === 1
										? "The steps of one run are not available."
										: `The steps of ${unavailableRuns} runs are not available.`}
								</p>
							)}
							<WorkflowRuns
								review={review}
								now={now}
								axis={axis}
								selected={selected}
								onSelect={onSelect}
								workflowLink={workflowLink}
							/>
						</Section>
					)}
				</div>
				<div className="grid min-w-0 gap-6 @5xl/review:sticky @5xl/review:top-4">
					{selected && (
						<section
							aria-label="Details"
							className="min-w-0 rounded-lg border bg-card p-4"
							data-agent-hidden=""
						>
							{detail}
						</section>
					)}
				</div>
			</div>
		</div>
	);
}
