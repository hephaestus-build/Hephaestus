import { useMutation, useQueryClient } from "@tanstack/react-query";
import { lazyRouteComponent, Link, useNavigate } from "@tanstack/react-router";
import { Fragment, Suspense, useState, type ReactElement, type ReactNode } from "react";
import {
	cancelReviewMutation,
	getMyReviewQueryKey,
	getReviewQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { repeatMyCheck, stopMyReview } from "@/api/sdk.gen";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import type { StepUpChallenge } from "@/lib/problem-detail";
import type { Check, Selection } from "./live-review";
import { selectedEvents, selectionAddress, selectionAt } from "./live-review-data";
import { LiveReview } from "./LiveReview";
import type { ReviewPlace } from "./review-place";
import { useLiveReview, type LiveReviewAddress } from "./use-live-review";
import { useWorkComments } from "./use-work-comments";

/** A review opens without the record of a check or step: the reader loads it by opening one. */
const LiveReviewRecordContainer = lazyRouteComponent(
	async () => import("./LiveReviewRecordContainer"),
	"LiveReviewRecordContainer",
);

interface LiveReviewContainerProps extends LiveReviewAddress {
	/** Shown for a review without a workflow run that the reader may see. */
	fallback: ReactElement;
	/** The place that the address names. Without it the page keeps the place itself. */
	place?: ReviewPlace;
	onPlaceChange?: (place: ReviewPlace) => void;
	/** The answers that the review recorded. They mount again when the review changes its state. */
	answers: ReactNode;
	/** The dialog that asks for a recent sign-in, when the server refused a change without one. */
	confirmAccess: (refused: {
		challenge: StepUpChallenge | undefined;
		onClose: () => void;
	}) => ReactNode;
}

export function LiveReviewContainer({
	fallback,
	place,
	onPlaceChange,
	answers,
	confirmAccess,
	...address
}: LiveReviewContainerProps) {
	const { workspaceSlug, reviewId, own } = address;
	const navigate = useNavigate();
	const client = useQueryClient();
	const live = useLiveReview(address);
	const [kept, keep] = useState<ReviewPlace>({});
	const path = { workspaceSlug, reviewId };
	const refresh = async () =>
		client.invalidateQueries({
			queryKey: own ? getMyReviewQueryKey({ path }) : getReviewQueryKey({ path }),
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
	const work = useWorkComments(
		workspaceSlug,
		live.absent ? undefined : itemId,
		live.state.status === "ready" ? live.state.review : undefined,
	);

	// The answers are complete when the review ends, so they are read again then.
	const answersNow = (
		<Fragment key={live.state.status === "ready" ? live.state.review.state : undefined}>
			{answers}
		</Fragment>
	);
	if (live.absent) {
		return (
			<>
				{fallback}
				{answersNow}
			</>
		);
	}
	const { state, review, stoppable } = live;
	const selected = state.status === "ready" ? selectionAt(state.review, place ?? kept) : undefined;
	const select = (next?: Selection) => {
		const target = { step: undefined, ...selectionAddress(next) };
		(onPlaceChange ?? keep)(target);
	};
	const check =
		state.status === "ready" && selected?.kind === "check"
			? state.review.checks.find((item) => item.id === selected.id)
			: undefined;
	const current =
		state.status === "ready" ? selectedEvents(live.histories, state.review, selected) : undefined;
	const feed = live.feeds.find((item) => item.summary.run === current?.run);
	const target = review?.outcomes.find(
		(item) => item.run === current?.run && item.target === current.target,
	);

	let cancelAction: Parameters<typeof LiveReview>[0]["cancel"];
	const stopping = state.status === "ready" && state.review.state === "stopping";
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
				reconnecting={live.reconnecting}
				cancel={cancelAction}
				comments={work.comments}
				commentsFailure={work.failure}
				settle={work.settle}
				remove={work.remove}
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
				checkActions={
					own
						? (item) => <Repeat workspaceSlug={workspaceSlug} review={reviewId} check={item} />
						: undefined
				}
				workflowLink={
					own
						? undefined
						: (run, name): ReactNode => {
								const summary = live.feeds.find((item) => item.summary.run === run.id)?.summary;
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
				record={
					current &&
					feed && (
						<Suspense fallback={<p role="status">Loading record…</p>}>
							<LiveReviewRecordContainer
								workspaceSlug={workspaceSlug}
								reviewId={reviewId}
								own={own}
								feed={feed}
								selected={selected}
								current={current}
								check={check}
								checkId={target?.checkId}
							/>
						</Suspense>
					)
				}
			/>
			{answersNow}
			{confirmAccess({ challenge: work.challenge, onClose: work.dismissChallenge })}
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
