import { cn } from "cn";
import type { ReactNode } from "react";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import type { PanelState } from "@/lib/panel-state";
import {
	CommentsOnWork,
	type CommentsFailure,
	type RemoveAction,
	type SettleAction,
} from "./CommentsOnWork";
import {
	axisOf,
	type Check,
	type LiveReviewData,
	type Selection,
	type WorkComment,
	type WorkflowRun,
} from "./live-review";
import { ReviewControls, type RepeatAction, type ReviewAction } from "./ReviewControls";
import { ReviewDetail } from "./ReviewDetail";
import { ReviewGlance } from "./ReviewGlance";
import { ReviewResults } from "./ReviewResults";
import { WorkflowRuns } from "./WorkflowRuns";

/** The review was read, and the history of one of its runs was not. */
export interface RunsFailure {
	/** Every run was read before, so the page shows the last state of each one. */
	read: boolean;
	error: unknown;
	pending: boolean;
	onRetry: () => void;
}

export type LiveReviewState = PanelState<{
	review: LiveReviewData;
	runsFailure?: RunsFailure;
	/** How many runs have a history that the reader cannot open: it expired, was deleted, or is refused. */
	unavailableRuns?: number;
}>;

export interface LiveReviewProps {
	state: LiveReviewState;
	/** The open run, check or step. The route keeps it in the address. */
	selected?: Selection;
	onSelect: (selection?: Selection) => void;
	/** The stored record of the open step or check. */
	record?: ReactNode;
	/** The live connection dropped. The page shows the last state it read. */
	reconnecting?: boolean;
	cancel?: ReviewAction;
	repeat?: RepeatAction;
	/** What Hephaestus says on the work itself. Absent for a reader who may not read it. */
	comments?: readonly WorkComment[];
	commentsFailure?: CommentsFailure;
	/** Present for a reader who may say whether an unconfirmed comment is on the work. */
	settle?: SettleAction;
	/** Present for a reader who may have a comment removed. Only a comment with a `removalKey` offers it. */
	remove?: RemoveAction;
	checkActions?: (check: Check) => ReactNode;
	workflowLink?: (run: WorkflowRun, name: ReactNode) => ReactNode;
}

/**
 * One Hephaestus review while it runs and after it: the work, the results by practice and
 * workflow, the comments on the work, and the workflow runs with their steps.
 * The same body serves a level of the drawer stack and a page.
 */
export function LiveReview({
	state,
	selected,
	onSelect,
	record,
	reconnecting = false,
	cancel,
	repeat,
	comments,
	commentsFailure,
	settle,
	remove,
	checkActions,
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
			<CommentsOnWork
				work={review.work}
				comments={comments}
				failure={commentsFailure}
				settle={settle}
				remove={remove}
			/>
			{reconnecting && (
				<p role="status" className="text-sm text-muted-foreground">
					Reconnecting…
				</p>
			)}
			<div className="grid min-w-0 items-start gap-6 @5xl/review:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
				<div className={cn("grid min-w-0 gap-6", open && "@max-5xl/review:hidden")}>
					{review.checks.length > 0 && (
						<Section title="Review results" level={2}>
							<ReviewResults review={review} selected={selected} onSelect={onSelect} />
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
							<ReviewDetail
								review={review}
								selected={selected}
								now={now}
								onSelect={onSelect}
								record={record}
								checkActions={checkActions}
							/>
						</section>
					)}
				</div>
			</div>
		</div>
	);
}
