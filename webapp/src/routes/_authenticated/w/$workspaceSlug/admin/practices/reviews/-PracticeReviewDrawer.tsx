import { Link } from "@tanstack/react-router";
import type { ItemTrace, ReviewRequestOutcome, WorkAction } from "@/api/types.gen";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { AlertRegion } from "@/components/ui/alert";
import { useWorkOptions } from "@/domain/items/work-options";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { panelState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { firstNonBlank } from "@/lib/text";
import { TrialResultContainer } from "@/modules/evaluation/runs/TrialResultContainer";
import { ReviewCalls } from "@/modules/evaluation/traces/ReviewCalls";
import { useReviewCalls } from "@/modules/evaluation/traces/use-review-calls";
import { useItemTrace } from "@/modules/evaluation/traces/use-traced-item";
import { FeedbackCountLinks } from "@/modules/mentoring/conversations/feedback/delivery/FeedbackCountLinks";
import { FeedbackLevelContainer } from "@/modules/mentoring/conversations/feedback/delivery/FeedbackLevelContainer";
import { ReviewAnswersContainer } from "@/modules/reviews/history/answers/ReviewAnswersContainer";
import { ReviewLevel } from "@/modules/reviews/history/detail/ReviewLevel";
import { WorkLevel } from "@/modules/reviews/history/detail/WorkLevel";
import { levelRecord } from "@/modules/reviews/history/review-layers";
import type { PracticeReviewLevel } from "@/modules/reviews/history/review-levels";
import { REVIEWABLE_ON_DEMAND } from "@/modules/reviews/history/review-runs";
import { ReviewPageWorkspace } from "@/modules/reviews/history/ReviewRecordLink";
import { levelFoldKey } from "@/modules/reviews/history/shared/level-folds";
import { REVIEW_RECORD_LABELS } from "@/modules/reviews/history/shared/review-records";
import { useItemFacts } from "@/modules/reviews/history/use-item-facts";
import { useWorkHasActiveReview, useWorkReviews } from "@/modules/reviews/history/use-work-reviews";
import { RefusalFixLink } from "@/modules/reviews/requests/RefusalFixLink";
import { REQUEST_BLOCKED } from "@/modules/reviews/requests/RequestReviewAction";
import { ReviewRequestedNotice } from "@/modules/reviews/requests/ReviewRequestedNotice";
import { ReviewRefusalAlert } from "@/modules/reviews/requests/TraceRefusalAlert";
import {
	type AcceptedReviewRequest,
	useRequestPracticeReview,
} from "@/modules/reviews/runs/use-request-practice-review";
import { useStaffRunStep } from "@/modules/reviews/runs/use-run-step";

import { useReviewController } from "./-use-review-controller";

export interface PracticeReviewDrawerProps {
	workspaceSlug: string;
	/** The open levels, each the sheet of one record. */
	stack: PracticeReviewLevel[];
	onClose: (depth: number) => void;
	/** The heading of the page, which takes focus when no control of the page can (`DetailDrawerStack`). */
	removedFocusId: string;
}

const labelOf = (entry: PracticeReviewLevel) => REVIEW_RECORD_LABELS[entry.kind];

/** What Reviews opens over its tabs: the sheet of one record. Each level reads its own record. */
export function PracticeReviewDrawer({
	workspaceSlug,
	stack,
	onClose,
	removedFocusId,
}: PracticeReviewDrawerProps) {
	const pathAt = levelPathAt(stack, { pageLabel: "Reviews", labelOf });
	return (
		<DetailDrawerStack stack={stack} onClose={onClose} removedFocusId={removedFocusId}>
			{(entry, level) => {
				const record = levelRecord(entry);
				if (record === undefined) {
					return null;
				}
				const shared = { workspaceSlug, nested: level.nested, path: pathAt(level) };
				switch (record.kind) {
					case "review": {
						return <ReviewLevelRead {...shared} reviewId={record.id} />;
					}
					case "feedback": {
						return <FeedbackLevelContainer {...shared} feedbackId={record.id} />;
					}
					case "item": {
						return <WorkReviewRead {...shared} itemId={record.id} />;
					}
				}
			}}
		</DetailDrawerStack>
	);
}

interface LevelReadProps {
	workspaceSlug: string;
	nested: boolean;
	path: LevelPath;
}

/**
 * The answer to the last ask: why it started nothing, or the way to the review it created. That
 * review opens in the asking level's place only when the reader follows the link, so Back returns
 * to the record they asked from, still as it was.
 */
export function RequestOutcome({
	workspaceSlug,
	refusal,
	accepted,
}: {
	workspaceSlug: string;
	refusal: ReviewRequestOutcome | undefined;
	/** Each level is keyed by its record and asks with its own hook, so its answer is about its work. */
	accepted: AcceptedReviewRequest | undefined;
}) {
	return (
		<>
			<AlertRegion>
				{refusal !== undefined && (
					<ReviewRefusalAlert
						refusal={refusal}
						fix={
							refusal.reason !== undefined && (
								<RefusalFixLink workspaceSlug={workspaceSlug} reason={refusal.reason} />
							)
						}
					/>
				)}
			</AlertRegion>
			{refusal === undefined && accepted !== undefined && (
				<ReviewRequestedNotice
					review={
						<ReviewLink
							workspaceSlug={workspaceSlug}
							reviewId={accepted.reviewId}
							view="workspace"
						/>
					}
				/>
			)}
		</>
	);
}

/** An event in the words of the tool that raised it. A review of an earlier version can name one that is gone. */
function useEventLabel(): (name: string) => string {
	const events = useWorkOptions().flatMap((option) => option.events);
	return (name) =>
		events.find((event) => event.key === name)?.label ??
		"An event that this version no longer offers";
}

// ------------------------------------------------------------------------------------------------
// The record sheets
// ------------------------------------------------------------------------------------------------

export function ReviewLevelRead({
	workspaceSlug,
	reviewId,
	...props
}: {
	workspaceSlug: string;
	reviewId: string;
	nested?: boolean;
	path?: LevelPath;
}) {
	const controller = useReviewController(workspaceSlug, reviewId);
	const labelEvent = useEventLabel();
	// The sheet shows the work, so a refusal is said on it.
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const review = controller.review.status === "ready" ? controller.review.review : undefined;
	const { detail, ...calls } = useReviewCalls(
		{ workspaceSlug, reviewId },
		review,
		controller.calls,
	);
	const step = useStaffRunStep(workspaceSlug, detail.link, 15_000);
	const item = review?.item;
	const requestable = item !== undefined && REVIEWABLE_ON_DEMAND.has(item.kind);
	const otherActive = useWorkHasActiveReview(workspaceSlug, requestable ? item.id : undefined);
	return (
		<ReviewPageWorkspace value={props.path === undefined ? workspaceSlug : undefined}>
			<ReviewLevel
				testResult={
					review?.id === reviewId && (
						<TrialResultContainer workspaceSlug={workspaceSlug} review={review} />
					)
				}
				{...props}
				{...controller}
				calls={
					review !== undefined && (
						<ReviewCalls
							{...calls}
							detail={detail.withStep(step)}
							foldKey={levelFoldKey("review", "calls")}
						/>
					)
				}
				answers={
					<ReviewAnswersContainer
						workspaceSlug={workspaceSlug}
						reviewId={reviewId}
						isAdmin
						explainClosedWork
						practiceLink={(slug) => (
							<Link
								to="/w/$workspaceSlug/learning/resources/$key"
								params={{ workspaceSlug, key: slug }}
							/>
						)}
					/>
				}
				renderFeedbackCounts={(shown) => (
					<FeedbackCountLinks workspaceSlug={workspaceSlug} review={shown} />
				)}
				workspaceSlug={workspaceSlug}
				eventLabel={labelEvent}
				onRequestReview={requestable ? () => request.ask(item.id) : undefined}
				requestingReview={request.asking !== undefined}
				requestBlocked={otherActive ? REQUEST_BLOCKED.active : undefined}
				requestOutcome={
					<RequestOutcome
						workspaceSlug={workspaceSlug}
						refusal={request.refusal?.outcome}
						accepted={request.accepted}
					/>
				}
			/>
		</ReviewPageWorkspace>
	);
}

export function WorkReviewRead({
	workspaceSlug,
	itemId,
	requestReview,
	...props
}: Partial<Pick<LevelReadProps, "path" | "nested">> & {
	workspaceSlug: string;
	itemId: string;
	/** What the answer of the item says about a review request. Absent if not known: then nothing offers one. */
	requestReview?: WorkAction;
}) {
	const labelEvent = useEventLabel();
	const traceQuery = useItemTrace(workspaceSlug, itemId, reviewing);
	const factsQuery = useItemFacts(workspaceSlug, itemId);
	const running = reviewing(traceQuery.data);
	const reviewsQuery = useWorkReviews(workspaceSlug, itemId, running);
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const refusal =
		requestReview?.allowed === false ? firstNonBlank(requestReview.reason) : undefined;
	const traced = panelState(traceQuery, (trace) => ({
		status: "ready" as const,
		item: trace.item,
	}));
	// The item routes answer 404 for a board (ADR 0167 decision 3). Its
	// reviews still name it, so the sheet lists them without the events and facts it cannot read.
	const untraced = problemStatusOf(traceQuery.error) === 404;
	return (
		<WorkLevel
			{...props}
			workspaceSlug={workspaceSlug}
			item={
				untraced
					? panelState(reviewsQuery, ({ content: [newest] }) =>
							newest === undefined ? traced : { status: "ready" as const, item: newest.item },
						)
					: traced
			}
			events={
				untraced
					? undefined
					: panelState(traceQuery, (trace) => ({
							status: "ready" as const,
							events: trace.events,
						}))
			}
			eventLabel={labelEvent}
			reviews={traceQuery.data?.reviews}
			reviewList={panelState(reviewsQuery, ({ content, totalElements }) => ({
				status: "ready" as const,
				reviews: content,
				total: totalElements,
			}))}
			facts={
				untraced
					? undefined
					: panelState(factsQuery, ({ facts }) => ({ status: "ready" as const, facts }))
			}
			onRequestReview={
				requestReview !== undefined && (requestReview.allowed || refusal !== undefined)
					? () => request.ask(itemId)
					: undefined
			}
			requesting={request.asking !== undefined}
			// A review that started after the item was read is in the trace, not in the answer of the item.
			requestBlocked={refusal ?? (running ? REQUEST_BLOCKED.active : undefined)}
			requestOutcome={
				<RequestOutcome
					workspaceSlug={workspaceSlug}
					refusal={request.refusal?.outcome}
					accepted={request.accepted}
				/>
			}
		/>
	);
}

function reviewing(trace: ItemTrace | undefined): boolean {
	return trace?.reviews.some((review) => isActiveReview(review.status)) === true;
}
