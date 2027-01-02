import { useQuery } from "@tanstack/react-query";

import { listMyReviewsOptions } from "@/api/@tanstack/react-query.gen";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

/**
 * The person's latest reviews of work that they can open. It reads again each time and shows nothing
 * from before, because the person can lose the work in between.
 */
export function useLatestReviews(workspaceSlug: string, { enabled }: { enabled: boolean }) {
	const query = useQuery({
		...listMyReviewsOptions({ path: { workspaceSlug }, query: { size: 20 } }),
		enabled,
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	const read = enabled && query.isSuccess && !query.isFetching ? query.data.content : [];
	return {
		reviews: read.flatMap(({ reviewId, reference, createdAt }) =>
			isAvailableReference(reference) ? [{ reviewId, reference, createdAt }] : [],
		),
		failed: query.isError,
		loading: query.isFetching,
	};
}
