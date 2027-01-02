import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	adminGetMentoringOptions,
	adminUpdateMentoringMutation,
} from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The switch for conversations of the whole organization. */
export function useOrganizationMentoring(onError: (error: unknown) => void) {
	const client = useQueryClient();
	const options = adminGetMentoringOptions();
	const mentoring = useQuery(options);
	useQueryReadRefusal(options.queryKey, mentoring.isError, mentoring.error);
	const change = useMutation({
		...adminUpdateMentoringMutation(),
		onSuccess: (saved) => {
			client.setQueryData(options.queryKey, saved);
		},
		onError,
		// A lost response can follow a saved change, so the switch is read again.
		onSettled: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	});
	return { mentoring, change };
}
