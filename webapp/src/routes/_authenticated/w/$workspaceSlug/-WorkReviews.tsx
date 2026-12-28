import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { listOwnReviewsOptions } from "@/api/@tanstack/react-query/listOwnReviews.gen";
import { type WorkReview, WorkReviewList } from "@/areas/work/activity/WorkReviewList";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function WorkReviews({ workspaceSlug }: { workspaceSlug: string }) {
	const options = listOwnReviewsOptions({ path: { workspaceSlug }, query: { size: 5 } });
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const state = panelState(query, ({ content, totalPages }) => ({
		status: "ready" as const,
		reviews: content.map(({ review, results }): WorkReview => ({
			reviewId: review.id,
			itemId: review.item.id,
			label: review.item.title ?? review.item.label,
			at: review.completedAt ?? review.createdAt,
			status: review.status,
			outcomes: results.map(({ outcome }) => outcome),
		})),
		hasMore: totalPages > 1,
	}));
	const reviewLink = ({ itemId, label, reviewId }: WorkReview) => (
		<InlineLink
			render={
				<Link
					to="/w/$workspaceSlug/my-reviews"
					params={{ workspaceSlug }}
					search={{ review: `${reviewId}/${itemId}` }}
				/>
			}
		>
			{label}
		</InlineLink>
	);
	return (
		<PageLayout width="reading">
			<PageHeader title="Work" />
			<WorkReviewList
				state={state}
				reviewLink={reviewLink}
				allReviews={
					<InlineLink
						render={<Link to="/w/$workspaceSlug/my-reviews" params={{ workspaceSlug }} />}
					>
						All reviews of your work
					</InlineLink>
				}
			/>
		</PageLayout>
	);
}
