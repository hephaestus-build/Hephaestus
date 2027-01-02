import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	adminGetReviewsOptions,
	adminUpdateReviewsMutation,
} from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The switch for reviews of the whole organization. */
export function useOrganizationReviews(onError: (error: unknown) => void) {
	const client = useQueryClient();
	const options = adminGetReviewsOptions();
	const reviews = useQuery(options);
	useQueryReadRefusal(options.queryKey, reviews.isError, reviews.error);
	const change = useMutation({
		...adminUpdateReviewsMutation(),
		onSuccess: (saved) => {
			client.setQueryData(options.queryKey, saved);
		},
		onError,
		// A lost response can follow a saved change, so the switch is read again.
		onSettled: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	});
	return { reviews, change };
}
