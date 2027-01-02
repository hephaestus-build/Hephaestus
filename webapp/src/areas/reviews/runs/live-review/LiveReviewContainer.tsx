import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { Fragment, useState, type ReactElement, type ReactNode } from "react";
import {
	cancelReviewMutation,
	getMyEvaluationTraceQueryKey,
	getReviewQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { repeatMyCheck, stopMyReview } from "@/api/sdk.gen";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import type { Check, LiveReviewData, Selection } from "./live-review";
import { liveReview, selectionAddress, selectionAt, type ReviewRuns } from "./live-review-data";
import { LiveReview, type LiveReviewState } from "./LiveReview";
import type { ReviewPlace } from "./review-place";
import type { LiveReviewAddress, LiveReviewRead } from "./use-live-review";

/** The open run, check or step, for the section that shows it. */
interface OpenSelection {
	review: LiveReviewData;
	selected: Selection;
	onSelect: (selection?: Selection) => void;
	/** Actions on the open check, such as Run again. */
	checkActions?: (check: Check) => ReactNode;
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
	{ query, review, runs, checks }: LiveReviewRead,
	traces: ReviewRuns,
	feedback: readonly string[],
): LiveReviewState {
	if (query.isError) {
		return {
			status: "error",
			error: query.error,
			pending: query.isFetching,
			onRetry: () => {
				void query.refetch();
			},
		};
	}
	if (review === undefined || runs.length === 0) {
		return { status: "loading" };
	}
	return {
		status: "ready",
		review: liveReview({ review, runs: traces.runs, checks, feedback }),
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
	const client = useQueryClient();
	const [kept, keep] = useState<ReviewPlace>({});
	const path = { workspaceSlug, reviewId };
	const refresh = async () =>
		client.invalidateQueries({
			queryKey: own ? getMyEvaluationTraceQueryKey({ path }) : getReviewQueryKey({ path }),
		});
	const stop = useMutation({
		mutationFn: async (run: string) =>
			stopMyReview({ path: { workspaceSlug, review: reviewId, run }, throwOnError: true }),
		retry: false,
		onSuccess: refresh,
	});
	const cancel = useMutation({ ...cancelReviewMutation(), onSuccess: refresh });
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
			pending: cancel.isPending,
			failed: cancel.isError ? "Couldn’t cancel the review." : undefined,
			run: () => cancel.mutate({ path }),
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
						checkActions: own
							? (item) => <Repeat workspaceSlug={workspaceSlug} review={reviewId} check={item} />
							: undefined,
					})
				}
			/>
			{answersNow}
		</>
	);
}

function Repeat({
	workspaceSlug,
	review,
	check,
}: {
	workspaceSlug: string;
	review: string;
	check: Check;
}) {
	const action = useMutation({
		mutationFn: async () => {
			const { data } = await repeatMyCheck({
				path: { workspaceSlug, review, run: check.run, target: check.step ?? "" },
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
				{action.isPending ? "Requesting check…" : "Run again"}
			</Button>
			{(action.isError || action.isSuccess) && (
				<span role="alert" className="text-sm">
					{action.data?.reasonLabel?.text ?? "Couldn’t start this check."}
				</span>
			)}
		</>
	);
}
