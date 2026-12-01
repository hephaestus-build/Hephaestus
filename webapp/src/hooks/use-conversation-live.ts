import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";

import environment from "@/environment";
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
} from "@/hooks/conversation-cache";
import { usePageVisible } from "@/hooks/use-page-visible";
import { parseLiveEvent } from "@/lib/conversation-entry";
import { openEventStream } from "@/lib/event-stream";
import { problemStatusOf } from "@/lib/problem-detail";

/**
 * Keeps the conversation live while the page is visible. A hidden tab closes its
 * stream, so tabs left open in the background do not each hold a connection. When the page shows
 * again, the stream opens again and its first event, a snapshot, reads back what changed meanwhile.
 * Returns whether the stream keeps failing and is reconnecting.
 */
export function useConversationLive(workspaceSlug: string): boolean {
	const queryClient = useQueryClient();
	const [paused, setPaused] = useState(false);
	const streaming = usePageVisible();

	useEffect(() => {
		if (!streaming) {
			return;
		}
		const handle = (event: MessageEvent<string>) => {
			const live = parseLiveEvent(event.type, event.data);
			switch (live?.type) {
				case "snapshot": {
					observeScopeEpoch(queryClient, workspaceSlug, live.conversation.scopeEpoch ?? 0);
					rereadInOrder(queryClient, workspaceSlug, async () =>
						applySnapshot(queryClient, workspaceSlug, live.conversation),
					);
					break;
				}
				case "turn": {
					observeScopeEpoch(queryClient, workspaceSlug, live.turn.scopeEpoch ?? 0);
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
						await queryClient.query({ ...conversationOptions(workspaceSlug), staleTime: 0 });
						return true;
					} catch (error) {
						const status = problemStatusOf(error);
						if (status !== 404 && status !== 409) {
							return true;
						}
						await forgetConversation(queryClient, workspaceSlug);
						return false;
					}
				},
			},
		);
		return () => {
			close();
			setPaused(false);
		};
	}, [streaming, workspaceSlug, queryClient]);

	return streaming && paused;
}
