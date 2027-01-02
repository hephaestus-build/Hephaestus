import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { adminGetReleaseOptions, adminCheckReleaseMutation } from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function releaseOptions() {
	return adminGetReleaseOptions();
}

export function useRelease() {
	const queryClient = useQueryClient();
	const options = releaseOptions();
	const releaseQuery = useQuery(options);
	useQueryReadRefusal(options.queryKey, releaseQuery.isError, releaseQuery.error);
	// A check's answer reaches the card only through a fresh read, so a read that is refused by
	// the time the check returns stays refused.
	const releaseCheck = useMutation({
		...adminCheckReleaseMutation(),
		onSuccess: async () => queryClient.invalidateQueries({ queryKey: options.queryKey }),
	});

	return { releaseQuery, releaseCheck };
}
