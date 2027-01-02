import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import {
	getHephaestusActivityInfiniteOptions,
	listConversationsOptions,
	listNotesOptions,
	listNotesQueryKey,
	listToolsOptions,
	searchMessagesInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { archiveOrReopen, openConversation, removeNote, saveNote } from "@/api/sdk.gen";
import type { ConversationSummary, PersonalNote } from "@/api/types.gen";
import { ActivityLog } from "@/areas/mentoring/conversations/activity/ActivityLog";
import { ConnectedTools } from "@/areas/mentoring/conversations/activity/ConnectedTools";
import { ConversationList } from "@/areas/mentoring/conversations/activity/ConversationList";
import { HephaestusActivityPage } from "@/areas/mentoring/conversations/activity/HephaestusActivityPage";
import {
	type NoteSave,
	PersonalNotes,
} from "@/areas/mentoring/conversations/activity/PersonalNotes";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { pageHead } from "@/domain/navigation/page-title";
import { OPENS_CONVERSATION } from "@/lib/agent-confirm";
import { lastReadState, panelState, readRetry } from "@/lib/panel-state";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/activity")({
	head: pageHead("Hephaestus activity"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: Activity,
});

// What a person reads here is theirs alone, so nothing of it stays in the cache after the page.
const personal = { gcTime: 0, staleTime: 0, retry: false };

function Activity() {
	const path = Route.useParams();
	const queryClient = useQueryClient();
	return (
		<HephaestusActivityPage
			onNotesOpen={() => {
				void queryClient.invalidateQueries({ queryKey: listNotesQueryKey({ path }) });
			}}
			back={
				<PageBackLink
					render={
						<Link
							to="/w/$workspaceSlug/conversation"
							params={path}
							data-agent-confirm={OPENS_CONVERSATION}
						/>
					}
				>
					Back to Conversation
				</PageBackLink>
			}
			activity={<Log />}
			conversations={<Conversations />}
			notes={<Notes />}
			tools={<Tools />}
		/>
	);
}

function Log() {
	const path = Route.useParams();
	const options = {
		...getHephaestusActivityInfiniteOptions({ path }),
		...personal,
		initialPageParam: { path },
		getNextPageParam: (page: { nextCursor?: string }) =>
			page.nextCursor === undefined ? undefined : { path, query: { cursor: page.nextCursor } },
	};
	const activity = useInfiniteQuery({ ...options, refetchInterval: 15_000 });
	const paused = usePausedNextPage(options.queryKey, activity.fetchStatus);
	return (
		<ActivityLog
			workspaceSlug={path.workspaceSlug}
			state={infiniteListState(
				activity,
				(pages) => ({
					// The server reads forward from the oldest entry, and the page shows the newest first.
					entries: pages
						.flatMap((page) => page.content)
						.reverse()
						.map(({ at, ...entry }) => ({ ...entry, at: new Date(at) })),
				}),
				paused,
			)}
		/>
	);
}

type NoteWrite = ({ action: "save" } & NoteSave) | { action: "delete"; note: PersonalNote };

function Notes() {
	const path = Route.useParams();
	const options = listNotesOptions({ path });
	const notes = useQuery({ ...options, ...personal });
	useQueryReadRefusal(options.queryKey, notes.isError, notes.error);
	const write = useMutation({
		gcTime: 0,
		mutationFn: async (change: NoteWrite) => {
			if (change.action === "delete") {
				await removeNote({
					path: { ...path, id: change.note.id },
					query: { expectedRevision: change.note.revision },
					throwOnError: true,
				});
				return;
			}
			await saveNote({
				path: { ...path, id: change.id },
				body: { text: change.text, expectedRevision: change.note?.revision },
				throwOnError: true,
			});
		},
		// Also after a refusal: the note that the server has now is what the next change starts from.
		onSettled: async () => {
			await notes.refetch();
		},
	});
	return (
		<PersonalNotes
			state={lastReadState(notes, (data) => ({
				status: "ready" as const,
				notes: data,
				refreshFailure: notes.isError ? { error: notes.error, ...readRetry(notes) } : undefined,
				isMissingSavedChange: write.isSuccess && notes.dataUpdatedAt < write.submittedAt,
			}))}
			change={
				write.variables !== undefined && (write.isPending || write.isError)
					? {
							id: write.variables.note?.id,
							action: write.variables.action,
							pending: write.isPending,
							error: write.error ?? undefined,
						}
					: undefined
			}
			onSave={async (save) =>
				write
					.mutateAsync({ action: "save", ...save })
					.then(() => true)
					.catch(() => false)
			}
			onDelete={(note) => write.mutate({ action: "delete", note })}
		/>
	);
}

function Tools() {
	const path = Route.useParams();
	const tools = useQuery({ ...listToolsOptions({ path }), ...personal });
	return (
		<ConnectedTools
			state={panelState(tools, (data) => ({
				status: "ready" as const,
				tools: data.filter((tool) => tool.connected === true),
			}))}
		/>
	);
}

function Conversations() {
	const path = Route.useParams();
	const navigate = Route.useNavigate();
	const conversations = useQuery({ ...listConversationsOptions({ path }), ...personal });
	const [term, setTerm] = useState("");
	const searchOptions = {
		...searchMessagesInfiniteOptions({ path, query: { query: term } }),
		...personal,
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
					path: { ...path, id: conversation.id },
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
			workspaceSlug={path.workspaceSlug}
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
