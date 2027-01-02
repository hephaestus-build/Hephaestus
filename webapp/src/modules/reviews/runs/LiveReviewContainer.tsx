import { useMutation } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { Fragment, useState, type ReactElement, type ReactNode } from "react";
import { repeatMyRun, stopMyReview } from "@/api/sdk.gen";
import type { RunSummary } from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { useRequestPracticeReview } from "@/modules/reviews/runs/use-request-practice-review";
import {
	type LiveReviewInput,
	liveReview,
	selectionAddress,
	selectionAt,
} from "./live-review-data";
import { LiveReview, type LiveReviewState } from "./LiveReview";
import type { ReviewPlace } from "./review-place";
import {
	isOpen,
	type LiveReviewAddress,
	type LiveReviewData,
	type ReviewRuns,
	type Selection,
	type WorkflowRun,
} from "./shared/live-review";

/** The open run, check or step, for the section that shows it. */
interface OpenSelection {
	review: LiveReviewData;
	selected: Selection;
	onSelect: (selection?: Selection) => void;
	/** Actions on the open run, such as running its workflow again. */
	runActions?: (run: WorkflowRun) => ReactNode;
}

/** The review that the page shows, read by the parts that answer for it. */
export interface LiveReviewRead {
	review: LiveReviewInput["review"] | undefined;
	/** The workflow runs that the reader may see. */
	runs: readonly RunSummary[];
	failure?: Pick<Extract<LiveReviewState, { status: "error" }>, "error" | "pending" | "onRetry">;
	/**
	 * The review has no workflow run that the reader may see: an earlier review, or one that is not
	 * operational. The host then shows the review without its runs.
	 */
	absent: boolean;
	readAgain: () => Promise<void>;
	/** Cancels a review of the workspace. A reader stops a review of their own work through its run. */
	cancellation: { pending: boolean; failed: boolean; run: () => void };
}

export interface LiveReviewContainerProps extends LiveReviewAddress {
	live: LiveReviewRead;
	/** The workflow runs of the review with their steps. */
	traces: ReviewRuns;
	/** Where the feedback of the review went, one sentence for each destination that has one. */
	feedback: readonly string[];
	/** What Hephaestus says on the reviewed work. */
	comments: (review: LiveReviewData) => ReactNode;
	detail: (open: OpenSelection) => ReactNode;
	/** Shown for a review without a workflow run that the reader may see. */
	fallback: ReactElement;
	/** The place that the address names. Without it the page keeps the place itself. */
	place?: ReviewPlace;
	onPlaceChange?: (place: ReviewPlace) => void;
	/** The answers that the review recorded. They mount again when the review changes its state. */
	answers: ReactNode;
}

function liveState(
	{ failure, review, runs }: LiveReviewRead,
	traces: ReviewRuns,
	feedback: readonly string[],
): LiveReviewState {
	if (failure !== undefined) {
		return { status: "error", ...failure };
	}
	if (review === undefined || runs.length === 0) {
		return { status: "loading" };
	}
	return {
		status: "ready",
		review: liveReview({ review, runs: traces.runs, feedback }),
		unavailableRuns: traces.unavailable,
		runsFailure: traces.failure,
	};
}

/**
 * One Hephaestus review with its workflow runs, read live. The route supplies the sections that other
 * parts own: the traces of the runs, the open detail, and what was said on the work.
 */
export function LiveReviewContainer({
	live,
	traces,
	feedback,
	comments,
	detail,
	fallback,
	place,
	onPlaceChange,
	answers,
	workspaceSlug,
	reviewId,
	own,
}: LiveReviewContainerProps) {
	const navigate = useNavigate();
	const [kept, keep] = useState<ReviewPlace>({});
	const stop = useMutation({
		mutationFn: async (run: string) =>
			stopMyReview({ path: { workspaceSlug, review: reviewId, run }, throwOnError: true }),
		retry: false,
		onSuccess: live.readAgain,
	});
	const request = useRequestPracticeReview(workspaceSlug);
	const itemId = live.review?.item.id;
	const state = liveState(live, traces, feedback);
	const review = state.status === "ready" ? state.review : undefined;

	// The answers are complete when the review ends, so they are read again then.
	const answersNow = <Fragment key={review?.state}>{answers}</Fragment>;
	if (live.absent) {
		return (
			<>
				{fallback}
				{answersNow}
			</>
		);
	}
	const selected = review && selectionAt(review, place ?? kept);
	const select = (next?: Selection) => {
		const target = { step: undefined, ...selectionAddress(next) };
		(onPlaceChange ?? keep)(target);
	};

	let cancelAction: Parameters<typeof LiveReview>[0]["cancel"];
	const { stoppable } = traces;
	const stopping = review?.state === "stopping";
	// No run can stop twice, but the button that has the focus stays until the review has stopped.
	if (own && (stoppable !== undefined || stopping)) {
		cancelAction = {
			pending: stop.isPending,
			failed: stop.isError ? "Couldn’t cancel the review." : undefined,
			run: () => {
				if (stoppable !== undefined) {
					stop.mutate(stoppable);
				}
			},
		};
	} else if (!own) {
		cancelAction = {
			...live.cancellation,
			failed: live.cancellation.failed ? "Couldn’t cancel the review." : undefined,
		};
	}

	return (
		<>
			<LiveReview
				state={state}
				selected={selected}
				onSelect={select}
				reconnecting={traces.reconnecting}
				cancel={cancelAction}
				comments={review && comments(review)}
				repeat={
					itemId === undefined
						? undefined
						: {
								pending: request.asking === itemId,
								run: (question) => {
									void request.askAndSettle(itemId, question).then((outcome) => {
										if (outcome?.status === "SUBMITTED" && outcome.reviewId !== undefined) {
											void navigate({
												to: "/w/$workspaceSlug/reviews/$reviewId",
												params: { workspaceSlug, reviewId: outcome.reviewId },
												search: { view: own ? undefined : "workspace" },
											});
										}
									});
								},
							}
				}
				workflowLink={
					own
						? undefined
						: (run, name): ReactNode => {
								const summary = live.runs.find((item) => item.run === run.id);
								return summary?.workflow !== undefined && summary.version !== undefined ? (
									<InlineLink
										render={
											<Link
												to="/w/$workspaceSlug/admin/workflows/$workflow"
												params={{ workspaceSlug, workflow: summary.workflow }}
												search={{ version: summary.version }}
											/>
										}
									>
										{name}
									</InlineLink>
								) : (
									name
								);
							}
				}
				detail={
					review &&
					selected &&
					detail({
						review,
						selected,
						onSelect: select,
						runActions: own
							? (run) =>
									!isOpen(run.state) && (
										<Repeat
											key={run.id}
											workspaceSlug={workspaceSlug}
											review={reviewId}
											run={run.id}
										/>
									)
							: undefined,
					})
				}
			/>
			{answersNow}
		</>
	);
}

/** Asks the workflow of an ended run again, on the work as it is now. */
function Repeat({
	workspaceSlug,
	review,
	run,
}: {
	workspaceSlug: string;
	review: string;
	run: string;
}) {
	const action = useMutation({
		mutationFn: async () => {
			const { data } = await repeatMyRun({
				path: { workspaceSlug, review, run },
				throwOnError: true,
			});
			return data;
		},
		retry: false,
	});
	if (action.data?.reviewId !== undefined) {
		return (
			<ReviewLink workspaceSlug={workspaceSlug} reviewId={action.data.reviewId}>
				Open new review
			</ReviewLink>
		);
	}
	return (
		<>
			<Button
				size="sm"
				variant="outline"
				pending={action.isPending}
				onClick={() => action.mutate()}
			>
				{action.isPending ? "Requesting review…" : "Run this workflow again"}
			</Button>
			{(action.isError || action.isSuccess) && (
				<span role="alert" className="text-sm">
					{action.data?.reasonLabel?.text ?? "Couldn’t run this workflow again."}
				</span>
			)}
		</>
	);
}
