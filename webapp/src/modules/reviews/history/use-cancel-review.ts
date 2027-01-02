import { useMutation } from "@tanstack/react-query";

import { cancelReview } from "@/api/sdk.gen";

/** Cancels one review. What to read again and what to say is up to the caller. */
export function useCancelReview(workspaceSlug: string, onCanceled?: () => Promise<void>) {
	return useMutation({
		mutationFn: async (reviewId: string) =>
			cancelReview({ path: { workspaceSlug, reviewId }, throwOnError: true }),
		onSuccess: onCanceled,
	});
}
