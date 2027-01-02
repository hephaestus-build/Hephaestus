import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getConnectionConversationsOptions,
	updateConnectionConversationsMutation,
} from "@/api/@tanstack/react-query.gen";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The conversations of one connection. The caller asks for the password again when the change needs it. */
export function useConnectionConversations(workspaceSlug: string, connectionId: number) {
	const client = useQueryClient();
	const path = { workspaceSlug, connectionId };
	const options = getConnectionConversationsOptions({ path });
	const conversations = useQuery({ ...options, refetchOnMount: "always" });
	useQueryReadRefusal(options.queryKey, conversations.isError, conversations.error);
	const change = useMutation({
		...updateConnectionConversationsMutation(),
		onSuccess: (saved) => {
			client.setQueryData(options.queryKey, saved);
		},
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error("We could not save the conversation settings", {
					description: problemDetailOf(error),
				});
			}
		},
		// A lost response can follow a saved change, so the stored value is read again.
		onSettled: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	});
	return { conversations, change };
}
