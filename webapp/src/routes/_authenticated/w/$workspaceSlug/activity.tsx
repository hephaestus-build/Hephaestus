import { useQuery, useMutation, useInfiniteQuery } from "@tanstack/react-query";
import { Link, createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import {
	getHephaestusActivityInfiniteOptions,
	listNotesOptions,
	listToolsOptions,
	listConversationsOptions,
	searchMessagesInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { saveNote, removeNote, archiveOrReopen, openConversation } from "@/api/sdk.gen";
import {
	HephaestusActivityPage,
	type ActivityEntry,
} from "@/areas/mentoring/activity/HephaestusActivityPage";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { conversationSource } from "@/integrations/items/conversation";
import { formatDateTime } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/activity")({
	head: pageHead("Hephaestus activity"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: Activity,
});
const ACTIVITY_TITLES = new Map([
	["said", "Message"],
	["edited", "Message edited"],
	["note", "Note changed"],
	["call", "Tool used"],
	["quiet", "No message sent"],
	["stopped", "Stopped"],
	["failed", "Not finished"],
]);
const personal = { gcTime: 0, staleTime: 0, retry: false };
const chatSource = conversationSource("TOOL")?.source.name;
function Activity() {
	const path = Route.useParams();
	const activity = useInfiniteQuery({
		...getHephaestusActivityInfiniteOptions({ path }),
		...personal,
		initialPageParam: { path },
		getNextPageParam: (page) =>
			page.nextCursor === undefined ? undefined : { path, query: { cursor: page.nextCursor } },
		refetchInterval: 15_000,
	});
	const entries = loadedPages(activity.data)
		.flatMap((page) => page.content)
		.reverse()
		.map((entry): ActivityEntry => ({
			position: entry.position,
			at: new Date(entry.at),
			title: ACTIVITY_TITLES.get(entry.kind) ?? "Activity",
		}));
	return (
		<HephaestusActivityPage
			entries={activity.isError ? [] : entries}
			pending={activity.isLoading || activity.isFetchingNextPage}
			error={activity.isError ? "We could not load your activity." : undefined}
			more={
				activity.hasNextPage
					? () => {
							void activity.fetchNextPage();
						}
					: undefined
			}
			notes={<Notes />}
			tools={<Tools />}
			conversations={<Conversations />}
		/>
	);
}
function Notes() {
	const path = Route.useParams();
	const notes = useQuery({ ...listNotesOptions({ path }), ...personal });
	const [draft, edit] = useState<{ id: string; revision?: number; text: string }>({
		id: "",
		revision: undefined,
		text: "",
	});
	const write = useMutation({
		gcTime: 0,
		mutationFn: async (drop: boolean) => {
			const { id, revision, text } = draft;
			if (drop && revision !== undefined) {
				await removeNote({
					path: { ...path, id },
					query: { expectedRevision: revision },
					throwOnError: true,
				});
				return;
			}
			await saveNote({
				path: { ...path, id: id || crypto.randomUUID() },
				body: { text, expectedRevision: revision ?? undefined },
				throwOnError: true,
			});
		},
		onSuccess: async () => {
			edit({ id: "", revision: undefined, text: "" });
			await notes.refetch();
		},
	});
	if (notes.isError) {
		return <p role="alert">We could not load your notes.</p>;
	}
	if (!notes.data) {
		return <p role="status">Loading notes…</p>;
	}
	return (
		<div className="max-w-2xl space-y-3">
			{notes.data.length === 0 && <p>No notes yet.</p>}
			{notes.data.map((note) => (
				<div key={note.id} className="flex items-start justify-between gap-3 border-b py-2">
					<p className="wrap-anywhere whitespace-pre-wrap">{note.text}</p>
					<Button variant="outline" disabled={write.isPending} onClick={() => edit(note)}>
						Edit
					</Button>
				</div>
			))}
			<Textarea
				disabled={write.isPending}
				aria-label="Note"
				maxLength={16_384}
				value={draft.text}
				onChange={(event) => edit({ ...draft, text: event.target.value })}
			/>
			<Button
				pending={write.isPending}
				disabled={!draft.text.trim()}
				onClick={() => write.mutate(false)}
			>
				Save note
			</Button>
			{draft.id !== "" && (
				<>
					<Button
						variant="ghost"
						disabled={write.isPending}
						onClick={() => edit({ id: "", revision: undefined, text: "" })}
					>
						Cancel
					</Button>
					<Button variant="ghost" disabled={write.isPending} onClick={() => write.mutate(true)}>
						Remove note
					</Button>
				</>
			)}
			{write.isError && (
				<p role="alert">We could not change your note. Check the latest version.</p>
			)}
		</div>
	);
}
function Tools() {
	const path = Route.useParams();
	const tools = useQuery({ ...listToolsOptions({ path }), ...personal });
	if (tools.isError) {
		return <p role="alert">We could not load connected tools.</p>;
	}
	if (!tools.data) {
		return <p role="status">Loading tools…</p>;
	}
	const connected = tools.data.filter((tool) => tool.connected === true);
	if (connected.length === 0) {
		return <p>No connected tools.</p>;
	}
	return (
		<ul className="divide-y">
			{connected.map((tool) => (
				<li key={tool.key} className="py-3">
					{tool.name}
				</li>
			))}
		</ul>
	);
}
function Conversations() {
	const path = Route.useParams();
	const navigate = Route.useNavigate();
	const rooms = useQuery({ ...listConversationsOptions({ path }), ...personal });
	const [query, search] = useState("");
	const [term, submit] = useState("");
	const results = useInfiniteQuery({
		...searchMessagesInfiniteOptions({ path, query: { query: term } }),
		initialPageParam: { path, query: { query: term } },
		getNextPageParam: nextCursorOf,
		...personal,
		enabled: term !== "",
	});
	const pages = loadedPages(results.data);
	const matches = pages.flatMap((page) => page.content);
	const update = useMutation({
		gcTime: 0,
		mutationFn: async (room?: { id: string; archived: boolean }) => {
			if (room) {
				await archiveOrReopen({
					path: { ...path, id: room.id },
					body: { archived: !room.archived },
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
			await rooms.refetch();
		},
	});
	if (rooms.isError) {
		return <p role="alert">We could not load your conversations.</p>;
	}
	if (!rooms.data) {
		return <p role="status">Loading conversations…</p>;
	}
	return (
		<div className="space-y-3">
			<form
				className="flex items-center gap-2"
				onSubmit={(event) => {
					event.preventDefault();
					submit(query.trim());
				}}
			>
				<Input
					aria-label="Search messages"
					maxLength={512}
					value={query}
					onChange={(event) => search(event.target.value)}
				/>
				<Button type="submit" pending={results.isLoading}>
					Search
				</Button>
			</form>
			{results.isError ? (
				<p role="alert">We could not search your messages.</p>
			) : (
				pages.length > 0 && (
					<>
						<p>
							{matches.length} {matches.length === 1 ? "match" : "matches"}
							{results.hasNextPage && " · Partial results"}
						</p>
						{matches.map((match) => (
							<p key={JSON.stringify([match.conversation, match.entryId])}>
								{match.roomId === undefined ? (
									<>
										{chatSource} · {formatDateTime(new Date(match.at))}
									</>
								) : (
									<InlineLink
										render={
											<Link
												to="/w/$workspaceSlug/conversation"
												params={path}
												search={{
													conversation: match.roomId,
													entry: match.entryId,
													thread: match.parentEntryId,
												}}
											/>
										}
									>
										{formatDateTime(new Date(match.at))}
									</InlineLink>
								)}
							</p>
						))}
						{results.hasNextPage && (
							<Button
								variant="outline"
								pending={results.isFetchingNextPage}
								onClick={() => {
									void results.fetchNextPage();
								}}
							>
								More matches
							</Button>
						)}
					</>
				)
			)}
			<Button pending={update.isPending} onClick={() => update.mutate(undefined)}>
				New conversation
			</Button>
			{update.isError && <p role="alert">We could not change your conversations.</p>}
			{rooms.data
				.filter((room) => !room.id.startsWith("thread:"))
				.map((room, index) => (
					<div className="flex items-center justify-between gap-3 border-b py-2" key={room.id}>
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/conversation"
									params={path}
									search={{ conversation: room.id }}
								/>
							}
						>
							{room.id === "main" ? "Main conversation" : `Conversation ${String(index + 1)}`}
						</InlineLink>
						{room.id !== "main" && (
							<Button
								variant="ghost"
								disabled={update.isPending}
								onClick={() => update.mutate(room)}
							>
								{room.archived ? "Reopen" : "Archive"}
							</Button>
						)}
					</div>
				))}
		</div>
	);
}
