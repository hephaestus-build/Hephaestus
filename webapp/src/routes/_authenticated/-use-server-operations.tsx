import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import {
	adminGetServerOperationsOptions,
	getReviewQueueOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ServerQueueEntry } from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { InlineLink } from "@/components/ui/inline-link";
import { itemName } from "@/lib/item-kinds";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useServerOperationsQuery(enabled = true) {
	const options = adminGetServerOperationsOptions();
	const query = useQuery({ ...options, enabled, refetchInterval: 60_000 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return query;
}

export function useServerOperations(enabled = true) {
	return panelState(useServerOperationsQuery(enabled), (operations) => ({
		status: "ready" as const,
		operations,
		renderReview: (entry: ServerQueueEntry, fallback: string) => (
			<RunTitle {...entry} fallback={fallback} />
		),
	}));
}

// The workspace queue checks access to the underlying work, including the repository.
function RunTitle({ workspaceSlug, jobId, fallback }: ServerQueueEntry & { fallback: string }) {
	const options = getReviewQueueOptions({ path: { workspaceSlug }, query: { profile: true } });
	const query = useQuery({ ...options, refetchInterval: 60_000 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const queue = query.isSuccess ? query.data : undefined;
	const job =
		queue?.profile?.flow.active.find((run) => run.item.jobId === jobId)?.item ??
		queue?.head.find((row) => row.jobId === jobId) ??
		queue?.profile?.next.find((row) => row.jobId === jobId);
	if (!job) {
		return fallback;
	}
	const { item } = job;
	return (
		<InlineLink
			className="block max-w-xs"
			render={
				<Link
					to="/w/$workspaceSlug/admin/practices/reviews"
					params={{ workspaceSlug }}
					search={detailSearch(reviewLevel(job.reviewId))}
				/>
			}
		>
			<span className="block truncate">
				{item.container !== undefined && <>{item.container} </>}
				{itemName(item)}
				{item.title !== undefined && item.title !== item.label && <> · {item.title}</>}
			</span>
		</InlineLink>
	);
}
