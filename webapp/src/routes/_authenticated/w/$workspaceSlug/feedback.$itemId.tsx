import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { listOwnItemReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { useFeedbackResponseWrite } from "@/areas/reviews/hooks/use-feedback-response-write";
import { REVIEW_PAGE_SIZE } from "@/areas/reviews/hooks/use-practice-group-detail";
import { ItemFeedbackPage } from "@/areas/reviews/profile/ItemFeedbackPage";
import { reviewFeedState } from "@/areas/reviews/profile/reviews";
import { buttonVariants } from "@/components/ui/button";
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
	return (
		<ItemFeedbackPage
			feed={reviewFeedState(reviews, pausedNextPage)}
			responses={responses}
			profileLink={
				practicesEnabled === true ? (
					<Link
						to="/w/$workspaceSlug/practice-profile"
						params={{ workspaceSlug }}
						className={buttonVariants({ variant: "outline", size: "sm" })}
					>
						See all your feedback
					</Link>
				) : undefined
			}
		/>
	);
}
