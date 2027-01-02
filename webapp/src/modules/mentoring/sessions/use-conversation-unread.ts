import { queryOptions, skipToken, useMutationState, useQuery } from "@tanstack/react-query";

import { getConversationQueryKey } from "@/api/@tanstack/react-query.gen";
import type { Conversation } from "@/api/types.gen";
import { isRecord } from "@/lib/is-record";
import { conversationPath } from "./conversation-path";

/** The time a pending read request asks the server to mark, read back from the mutation cache. */
function readAtOf(variables: unknown): Date | undefined {
	if (!isRecord(variables) || !isRecord(variables.body)) {
		return undefined;
	}
	const { at } = variables.body;
	return at instanceof Date ? at : undefined;
}

export const readKey = (workspaceSlug: string, room?: string) =>
	room === undefined
		? (["markConversationRead", workspaceSlug] as const)
		: (["markConversationRead", workspaceSlug, room] as const);

/**
 * The read this device is still sending: the time it asked the server to mark. It shows as read
 * while the request and its retries run, and drops by itself when they fail. The server's own marker,
 * `lastReadAt`, comes only from the server (a snapshot, a `read` event or the request's answer), so
 * a failed request here never lowers what another device confirmed.
 */
export function usePendingRead(workspaceSlug: string, room?: string): Date | undefined {
	const pending = useMutationState({
		filters: { mutationKey: readKey(workspaceSlug, room), exact: true, status: "pending" },
		select: ({ state }) => readAtOf(state.variables),
	});
	let latest: Date | undefined;
	for (const at of pending) {
		if (at !== undefined && (latest === undefined || at > latest)) {
			latest = at;
		}
	}
	return latest;
}

/**
 * Whether Hephaestus answered, in the conversation or a thread, after the later of the server's read marker
 * and `pendingReadAt`, a read this device is still sending.
 */
export function hasUnreadAnswer(
	conversation: Conversation | undefined,
	pendingReadAt?: Date,
): boolean {
	const answered = conversation?.lastAnswerAt;
	if (answered === undefined) {
		return false;
	}
	return [conversation?.lastReadAt, pendingReadAt].every(
		(read) => read === undefined || answered > read,
	);
}

// Keep the conversation code out of the app shell. Use the same session positions as the open conversation.
function unreadOptions(workspaceSlug: string | undefined) {
	return queryOptions({
		queryKey: getConversationQueryKey({ path: conversationPath(workspaceSlug ?? "") }),
		queryFn:
			workspaceSlug === undefined
				? skipToken
				: async (context) => {
						// Observe cancellation before the import. The member can leave while the chunk loads.
						const { signal } = context;
						const { conversationOptions } = await import("./conversation-cache");
						signal.throwIfAborted();
						return conversationOptions(workspaceSlug).queryFn(context);
					},
	});
}

/** Pass the workspace only when the member can receive answers there. */
export function useConversationUnread(workspaceSlug: string | undefined) {
	const conversation = useQuery(unreadOptions(workspaceSlug));
	const pendingRead = usePendingRead(workspaceSlug ?? "");
	return workspaceSlug !== undefined && hasUnreadAnswer(conversation.data, pendingRead);
}
