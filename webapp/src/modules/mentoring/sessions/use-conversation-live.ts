import { hashKey, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";

import environment from "@/environment";
import { openEventStream } from "@/lib/event-stream";
import { usePageVisible } from "@/lib/hooks/use-page-visible";
import { problemStatusOf } from "@/lib/problem-detail";
import {
	applyEntry,
	applyRead,
	applySnapshot,
	applyTurn,
	conversationOptions,
	forgetConversation,
	observeScopeEpoch,
	rereadConversation,
} from "./conversation-cache";
import { parseLiveEvent } from "./conversation-entry";
import { conversationPath } from "./conversation-path";

/**
 * Keeps the conversation live while the page is visible. A hidden tab closes its
 * stream, so tabs left open in the background do not each hold a connection. When the page shows
 * again, the stream opens again and its first event, a snapshot, reads back what changed meanwhile.
 * Once the reader can no longer read the conversation, the stream stays closed until a read of it
 * succeeds again. Returns whether the stream keeps failing and is reconnecting.
 */
export function useConversationLive(workspaceSlug: string, room?: string): boolean {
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
			const conversationHash = hashKey(conversationOptions(workspaceSlug, room).queryKey);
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
					void applySnapshot(queryClient, workspaceSlug, live.conversation, room);
					break;
				}
				case "turn": {
					// A turn of a newer scope: what the shown pages hold may be withdrawn.
					if (observeScopeEpoch(queryClient, workspaceSlug, live.turn.scopeEpoch)) {
						void rereadConversation(queryClient, workspaceSlug);
					}
					applyTurn(queryClient, workspaceSlug, live.turn, room);
					break;
				}
				case "read": {
					// Another device, or this one, moved the read marker.
					const { lastReadAt } = live.read;
					if (lastReadAt !== undefined) {
						applyRead(queryClient, workspaceSlug, lastReadAt, live.read.position, room);
					}
					break;
				}
				case "entry": {
					applyEntry(queryClient, workspaceSlug, live.entry, room);
					break;
				}
				case undefined: {
					// The event cannot be read, so whatever it changed is read again from the server.
					void rereadConversation(queryClient, workspaceSlug);
					break;
				}
			}
		};
		const close = openEventStream(
			`${environment.serverUrl}/workspaces/${workspaceSlug}/mentoring/conversations/${encodeURIComponent(conversationPath(workspaceSlug, room).conversationId)}/events`,
			{
				events: { snapshot: handle, turn: handle, entry: handle, read: handle },
				onPausedChange: setPaused,
				// The server closes the stream when the reader loses access, and refuses it after that.
				// A read says whether that happened: the place is gone (404) or the person erased (409).
				canReconnect: async () => {
					try {
						await queryClient.query({
							...conversationOptions(workspaceSlug, room),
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
	}, [streaming, workspaceSlug, queryClient, refused, room]);

	return streaming && paused;
}
