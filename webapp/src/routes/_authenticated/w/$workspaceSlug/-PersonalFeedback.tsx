import { useInfiniteQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { listOwnItemReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import {
	ItemFeedback,
	NO_ITEM_FEEDBACK,
} from "@/areas/mentoring/conversations/feedback/ItemFeedback";
import { OwnFeedbackList } from "@/areas/mentoring/conversations/feedback/OwnFeedbackList";
import { useFeedbackResponseWrite } from "@/areas/mentoring/conversations/feedback/use-feedback-response-write";
import { ReviewFeed } from "@/areas/reviews/checks/history/ReviewFeed";
import { reviewFeedState } from "@/areas/reviews/checks/history/reviews";
import { REVIEW_PAGE_SIZE } from "@/areas/reviews/hooks/use-practice-review-history";
import { exposedFeedback } from "@/domain/feedback/own-delivery-state-defs";

import { useWorkspaceFeatures } from "@/app/access/use-workspace-features";

import { OPENS_PRACTICE_PROFILE } from "@/modules/platform/navigation/shared/open-confirmation";
import { usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";

export function PersonalFeedback({
	workspaceSlug,
	itemId,
}: {
	workspaceSlug: string;
	itemId: string;
}) {
	const listOptions = listOwnItemReviewsInfiniteOptions({
		path: { workspaceSlug, itemId },
		query: { size: REVIEW_PAGE_SIZE },
	});
	const reviews = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		gcTime: 0,
		staleTime: 0,
	});
	useQueryReadRefusal(listOptions.queryKey, reviews.isError, reviews.error);
	const responses = useFeedbackResponseWrite(workspaceSlug);
	const { practicesEnabled } = useWorkspaceFeatures(workspaceSlug);
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, reviews.fetchStatus);
	const feed = reviewFeedState(reviews, pausedNextPage);
	return (
		<ItemFeedback
			// Anyone who can see a comment can follow its link, so the reader here may not be the
			// author: with no feedback to answer, the page does not say how to answer it.
			answerable={
				feed.status === "ready" &&
				feed.reviews.some(({ feedback }) =>
					exposedFeedback(feedback).some((piece) => piece.deliveredAt !== undefined),
				)
			}
			reviews={
				<ReviewFeed
					ownEvidence
					feed={feed}
					renderFeedback={(feedback) => (
						<OwnFeedbackList feedback={feedback} responses={responses} />
					)}
					skeletonRows={2}
					emptyTitle={NO_ITEM_FEEDBACK.title}
					emptyDescription={NO_ITEM_FEEDBACK.description}
				/>
			}
			profileLink={
				practicesEnabled === true ? (
					<Link
						to="/w/$workspaceSlug/practices"
						params={{ workspaceSlug }}
						search={{ view: "yours" }}
						data-agent-confirm={OPENS_PRACTICE_PROFILE}
					/>
				) : undefined
			}
		/>
	);
}
