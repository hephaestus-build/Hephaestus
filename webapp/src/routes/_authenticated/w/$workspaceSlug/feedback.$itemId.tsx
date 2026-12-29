import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { listOwnItemReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { ItemFeedbackPage, NO_ITEM_FEEDBACK } from "@/areas/mentor/feedback/ItemFeedbackPage";
import { OwnFeedbackList } from "@/areas/mentor/feedback/OwnFeedbackList";
import { useFeedbackResponseWrite } from "@/areas/mentor/hooks/use-feedback-response-write";
import { REVIEW_PAGE_SIZE } from "@/areas/reviews/hooks/use-practice-review-history";
import { ReviewFeed } from "@/areas/reviews/profile/ReviewFeed";
import { reviewFeedState } from "@/areas/reviews/profile/reviews";
import { exposedFeedback } from "@/components/practice-vocabulary/own-delivery-state-defs";

import { useWorkspaceFeatures } from "@/hooks/use-workspace-features";
import { pageHead } from "@/lib/page-title";
import { usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";

const ITEM_ID = /^[1-9]\d{0,18}$/u;

// Provider comments link here by workspace item id; a provider number cannot identify the item.
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/feedback/$itemId")({
	remountDeps: ({ params }) => params,
	loader: ({ params: { itemId } }) => {
		if (!ITEM_ID.test(itemId)) {
			throw notFound();
		}
		return { itemId };
	},
	head: pageHead("Your feedback on this work"),
	component: ItemFeedbackRoute,
});

function ItemFeedbackRoute() {
	const { workspaceSlug } = Route.useParams();
	const { itemId } = Route.useLoaderData();
	const listOptions = listOwnItemReviewsInfiniteOptions({
		path: { workspaceSlug, itemId },
		query: { size: REVIEW_PAGE_SIZE },
	});
	const reviews = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
	});
	useQueryReadRefusal(listOptions.queryKey, reviews.isError, reviews.error);
	const responses = useFeedbackResponseWrite(workspaceSlug);
	const { practicesEnabled } = useWorkspaceFeatures(workspaceSlug);
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, reviews.fetchStatus);
	const feed = reviewFeedState(reviews, pausedNextPage);
	return (
		<ItemFeedbackPage
			// Every review here is of the one item the page is for.
			item={feed.status === "ready" ? feed.reviews[0]?.review.item : undefined}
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
					/>
				) : undefined
			}
		/>
	);
}
