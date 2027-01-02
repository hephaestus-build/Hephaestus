import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";

import {
	listConversationsOptions,
	searchMessagesInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { archiveOrReopen, openConversation } from "@/api/sdk.gen";
import type { ConversationSummary } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";

import { ConversationList } from "./ConversationList";
import { PERSONAL_READ } from "./personal-read";

export function ConversationListContainer({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const navigate = useNavigate();
	const conversations = useQuery({ ...listConversationsOptions({ path }), ...PERSONAL_READ });
	const [term, setTerm] = useState("");
	const searchOptions = {
		...searchMessagesInfiniteOptions({ path, query: { query: term } }),
		...PERSONAL_READ,
		initialPageParam: { path, query: { query: term } },
		getNextPageParam: nextCursorOf,
	};
	const results = useInfiniteQuery({ ...searchOptions, enabled: term !== "" });
	const paused = usePausedNextPage(searchOptions.queryKey, results.fetchStatus);
	const change = useMutation({
		gcTime: 0,
		mutationFn: async (conversation?: ConversationSummary) => {
			if (conversation) {
				await archiveOrReopen({
					path: { ...path, conversationId: conversation.id },
					body: { archived: !conversation.archived },
					throwOnError: true,
				});
				return;
			}
			const { data } = await openConversation({
				path,
				query: { requestId: crypto.randomUUID() },
				throwOnError: true,
			});
			await navigate({
				to: "/w/$workspaceSlug/conversation",
				params: path,
				search: { conversation: data.id },
			});
		},
		onSuccess: async () => {
			await conversations.refetch();
		},
	});
	return (
		<ConversationList
			workspaceSlug={workspaceSlug}
			state={panelState(conversations, (data) => ({
				status: "ready" as const,
				// A thread is part of its conversation and has no line of its own.
				conversations: data.filter(({ id }) => !id.startsWith("thread:")),
			}))}
			search={
				term === ""
					? undefined
					: {
							term,
							state: infiniteListState(
								results,
								(pages) => ({
									matches: pages
										.flatMap((page) => page.content)
										.map(({ at, ...match }) => ({ ...match, at: new Date(at) })),
								}),
								paused,
							),
						}
			}
			onSearch={setTerm}
			changing={change.isPending}
			changeError={change.error ?? undefined}
			onNew={() => change.mutate(undefined)}
			onArchiveChange={(conversation) => change.mutate(conversation)}
		/>
	);
}
