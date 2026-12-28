import { type InfiniteData, useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { listReviewedWorkInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewedWork, ListReviewedWorkResponse } from "@/api/types.gen";
import { feedbackLevel, reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import {
	WorkReviewList,
	WorkReviewsPage,
	ReviewAttempts,
} from "@/areas/work/activity/WorkReviewList";
import { memberFilterLabel } from "@/areas/workspaces/admin/members/workspace-members";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";

import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { membersRead, viewOf } from "./-members-read";

function staffLink(workspaceSlug: string, entry: ReturnType<typeof reviewLevel>) {
	return (
		<Link
			to="/w/$workspaceSlug/admin/practices/reviews"
			params={{ workspaceSlug }}
			search={detailSearch(entry)}
		/>
	);
}

export function memberReviewLink(workspaceSlug: string) {
	return (id: string) => staffLink(workspaceSlug, reviewLevel(id));
}

export function ReviewedItems({
	workspaceSlug,
	personId,
}: {
	workspaceSlug: string;
	personId?: string;
}) {
	const params = { workspaceSlug };
	const { state, more } = useReviewedWork(workspaceSlug, personId);
	const staff = personId !== undefined;
	const reviewLink = ({ reviewId, itemId }: ReviewedWork) =>
		staff ? (
			staffLink(workspaceSlug, reviewLevel(reviewId))
		) : (
			<Link
				to="/w/$workspaceSlug/my-reviews"
				params={params}
				search={{ review: `${reviewId}/${itemId}` }}
			/>
		);
	return (
		<WorkReviewList
			context={
				personId === undefined ? undefined : (
					<ReviewSettings workspaceSlug={workspaceSlug} personId={personId} />
				)
			}
			state={state}
			staff={staff}
			reviewLink={reviewLink}
			history={({ itemId }) => (
				<ItemHistory
					workspaceSlug={workspaceSlug}
					personId={personId}
					itemId={itemId}
					reviewLink={reviewLink}
				/>
			)}
			feedbackLink={({ itemId }, id) =>
				staff ? (
					staffLink(workspaceSlug, feedbackLevel(id))
				) : (
					<Link to="/w/$workspaceSlug/feedback/$itemId" params={{ workspaceSlug, itemId }} />
				)
			}
			more={more}
			allReviews={staff ? undefined : <Link to="/w/$workspaceSlug/my-reviews" params={params} />}
		/>
	);
}

export function WorkReviews({ workspaceSlug }: { workspaceSlug: string }) {
	return (
		<WorkReviewsPage>
			<ReviewedItems workspaceSlug={workspaceSlug} />
		</WorkReviewsPage>
	);
}

function ReviewSettings({ workspaceSlug, personId }: { workspaceSlug: string; personId: string }) {
	const options = membersRead(workspaceSlug, viewOf({}), {}, personId);
	const read = useQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	const member = read.data?.content.find((row) => row.account.id === personId);
	if (read.isError) {
		return (
			<QueryErrorAlert
				title="Couldn’t load review settings"
				error={read.error}
				pending={read.isFetching}
				onRetry={() => {
					void read.refetch();
				}}
			/>
		);
	}
	if (!member || member.leftAt != null) {
		return null;
	}
	return (
		<div data-agent-hidden className="flex flex-wrap gap-x-4 gap-y-1 text-sm text-muted-foreground">
			{member.account.status === "UNCLAIMED" && <span>Not signed in yet</span>}
			{!member.inReviewScope && <span>Outside review scope</span>}
			{member.aiChoice && <span>{memberFilterLabel(member.aiChoice.choice ?? "UNANSWERED")}</span>}
		</div>
	);
}

function useReviewedWork(workspaceSlug: string, personId?: string, itemId?: string) {
	const options = listReviewedWorkInfiniteOptions({
		path: { workspaceSlug },
		query: { size: 5, personId, itemId },
	});
	const query = useInfiniteQuery({
		...options,
		initialPageParam: { path: { workspaceSlug } },
		getNextPageParam: (last) => last.nextCursor,
		refetchInterval: reviewRefetchInterval(
			(data: InfiniteData<ListReviewedWorkResponse>) =>
				data.pages.some((page) => page.content.some((row) => isActiveReview(row.status))),
			false,
		),
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const state = panelState(query, (data) => ({
		status: "ready" as const,
		reviews: data.pages.flatMap((page) => page.content),
	}));
	const more = query.hasNextPage
		? {
				pending: query.isFetchingNextPage,
				load: () => {
					void query.fetchNextPage();
				},
			}
		: undefined;
	return { state, more };
}
function ItemHistory({
	workspaceSlug,
	personId,
	itemId,
	reviewLink,
}: {
	workspaceSlug: string;
	personId?: string;
	itemId: string;
	reviewLink: (review: ReviewedWork) => React.JSX.Element;
}) {
	const history = useReviewedWork(workspaceSlug, personId, itemId);
	return <ReviewAttempts {...history} reviewLink={reviewLink} />;
}
