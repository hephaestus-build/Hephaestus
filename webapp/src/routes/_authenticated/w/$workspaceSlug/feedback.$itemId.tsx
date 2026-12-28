import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { lazy, Suspense, useState } from "react";
import { listOwnItemReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { ItemFeedbackPage, NO_ITEM_FEEDBACK } from "@/areas/mentor/feedback/ItemFeedbackPage";
import { OwnFeedbackList } from "@/areas/mentor/feedback/OwnFeedbackList";
import { homeFeedbackOptions } from "@/areas/mentor/hooks/home-feedback-options";
import { REVIEW_PAGE_SIZE } from "@/areas/reviews/hooks/use-practice-review-history";
import { ReviewFeed } from "@/areas/reviews/profile/ReviewFeed";
import { reviewFeedState } from "@/areas/reviews/profile/reviews";
import { exposedFeedback } from "@/components/practice-vocabulary/own-delivery-state-defs";

import { Skeleton } from "@/components/ui/skeleton";
import { useWorkspaceFeatures } from "@/hooks/use-workspace-features";
import { pageHead } from "@/lib/page-title";
import { usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";

const ITEM_ID = /^[1-9]\d{0,18}$/u;
const HomeFeedbackList = lazy(async () => {
	const cards = await import("@/routes/-HomeFeedbackList");
	return { default: cards.HomeFeedbackList };
});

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
	const home = useQuery(homeFeedbackOptions());
	const rows = home.isSuccess
		? home.data.feedback.filter(
				(row) => row.workspace.slug === workspaceSlug && row.feedback.workItemId === itemId,
			)
		: [];
	const [selected, setSelected] = useState<string>();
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
				<>
					{rows.length > 0 && (
						<Suspense fallback={<Skeleton className="h-16 w-full" />}>
							<HomeFeedbackList
								rows={rows}
								showWorkspace={false}
								selected={selected}
								onSelect={setSelected}
							/>
						</Suspense>
					)}
					<ReviewFeed
						feed={feed}
						renderFeedback={(pieces) => (
							<OwnFeedbackList
								feedback={pieces.filter(
									(piece) => !rows.some(({ feedback }) => feedback.id === piece.id),
								)}
							/>
						)}
						skeletonRows={2}
						emptyTitle={NO_ITEM_FEEDBACK.title}
						emptyDescription={NO_ITEM_FEEDBACK.description}
					/>
				</>
			}
			profileLink={
				practicesEnabled === true ? (
					<Link
						to="/home/feedback"
						search={{ workspace: workspaceSlug, chromeWorkspace: workspaceSlug }}
					/>
				) : undefined
			}
		/>
	);
}
