import { hashKey, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";

import {
	applyEntry,
	applyRead,
	applySnapshot,
	applyTurn,
	conversationOptions,
	forgetConversation,
	inOrder,
	observeScopeEpoch,
	rereadConversation,
	rereadInOrder,
} from "@/areas/mentor/hooks/conversation-cache";
import { parseLiveEvent } from "@/areas/mentor/lib/conversation-entry";
import environment from "@/environment";
import { usePageVisible } from "@/hooks/use-page-visible";
import { openEventStream } from "@/lib/event-stream";
import { problemStatusOf } from "@/lib/problem-detail";

/**
 * Keeps the conversation live while the page is visible. A hidden tab closes its
 * stream, so tabs left open in the background do not each hold a connection. When the page shows
 * again, the stream opens again and its first event, a snapshot, reads back what changed meanwhile.
 * Once the reader can no longer read the conversation, the stream stays closed until a read of it
 * succeeds again. Returns whether the stream keeps failing and is reconnecting.
 */
export function useConversationLive(workspaceSlug: string): boolean {
	const queryClient = useQueryClient();
	const [paused, setPaused] = useState(false);
	const [refused, setRefused] = useState(false);
	const streaming = usePageVisible();

	useEffect(() => {
		if (!streaming) {
			return;
		}
		if (refused) {
			// Access can come back, and a read that succeeds again (a refetch on focus) shows it.
			const conversationHash = hashKey(conversationOptions(workspaceSlug).queryKey);
			return queryClient.getQueryCache().subscribe(({ query }) => {
				if (query.queryHash === conversationHash && query.state.status === "success") {
					setRefused(false);
				}
			});
		}
		const handle = (event: MessageEvent<string>) => {
			const live = parseLiveEvent(event.type, event.data);
			switch (live?.type) {
				case "snapshot": {
					observeScopeEpoch(queryClient, workspaceSlug, live.conversation.scopeEpoch);
					rereadInOrder(queryClient, workspaceSlug, async () =>
						applySnapshot(queryClient, workspaceSlug, live.conversation),
					);
					break;
				}
				case "turn": {
					// A turn of a newer scope: what the shown pages hold may be withdrawn.
					if (observeScopeEpoch(queryClient, workspaceSlug, live.turn.scopeEpoch)) {
						rereadInOrder(queryClient, workspaceSlug, async () =>
							rereadConversation(queryClient, workspaceSlug),
						);
					}
					inOrder(queryClient, workspaceSlug, () =>
						applyTurn(queryClient, workspaceSlug, live.turn),
					);
					break;
				}
				case "read": {
					// Another device, or this one, moved the read marker.
					const { lastReadAt } = live.read;
					if (lastReadAt !== undefined) {
						inOrder(queryClient, workspaceSlug, () =>
							applyRead(queryClient, workspaceSlug, lastReadAt),
						);
					}
					break;
				}
				case "entry": {
					inOrder(queryClient, workspaceSlug, () =>
						applyEntry(queryClient, workspaceSlug, live.entry),
					);
					break;
				}
				case undefined: {
					// The event cannot be read, so whatever it changed is read again from the server.
					rereadInOrder(queryClient, workspaceSlug, async () =>
						rereadConversation(queryClient, workspaceSlug),
					);
					break;
				}
			}
		};
		const close = openEventStream(
			`${environment.serverUrl}/workspaces/${workspaceSlug}/conversation/events`,
			{
				events: { snapshot: handle, turn: handle, entry: handle, read: handle },
				onPausedChange: setPaused,
				// The server closes the stream when the reader loses access, and refuses it after that.
				// A read says whether that happened: the place is gone (404) or the person erased (409).
				canReconnect: async () => {
					try {
						await queryClient.query({
							...conversationOptions(workspaceSlug),
							staleTime: 0,
							retry: false,
						});
						return true;
					} catch (error) {
						const status = problemStatusOf(error);
						if (status !== 404 && status !== 409) {
							return true;
						}
						await forgetConversation(queryClient, workspaceSlug);
						setRefused(true);
						return false;
					}
				},
			},
		);
		return () => {
			close();
			setPaused(false);
		};
	}, [streaming, workspaceSlug, queryClient, refused]);

	return streaming && paused;
}
