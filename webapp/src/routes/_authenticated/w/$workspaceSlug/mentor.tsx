import { useQuery, useMutation, useInfiniteQuery } from "@tanstack/react-query";
import { Link, createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import {
	getMentorActivityInfiniteOptions,
	listMyReviewsInfiniteOptions,
	getOwnItemTraceOptions,
	listNotesOptions,
	listAutomationsOptions,
	listConnectedToolsOptions,
	listConversationsOptions,
	searchMessagesInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	startTask,
	saveNote,
	removeNote,
	saveOrChangeAutomation,
	steerOrCancelTask,
	archiveOrReopen,
	openConversation,
} from "@/api/sdk.gen";
import type { MentorAutomation } from "@/api/types.gen";
import { MentorActivityPage, type ActivityEntry } from "@/areas/mentor/activity/MentorActivityPage";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { Field, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { Select, SelectTrigger, SelectValue, SelectContent } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { conversationSource } from "@/integrations/items/conversation";
import { refText } from "@/integrations/items/ladder";
import { formatDateTime } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentor")({
	head: pageHead("Mentor activity"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: Mentor,
});
const personal = { gcTime: 0, staleTime: 0, retry: false };
const chatSource = conversationSource("SLACK")?.source.name;
function Mentor() {
	const path = Route.useParams();
	const activity = useInfiniteQuery({
		...getMentorActivityInfiniteOptions({ path }),
		...personal,
		initialPageParam: { path },
		getNextPageParam: (page) =>
			page.nextCursor === undefined ? undefined : { path, query: { cursor: page.nextCursor } },
		refetchInterval: 15_000,
	});
	const change = useMutation({
		gcTime: 0,
		mutationFn: async ({
			task,
			text,
			cancel,
		}: {
			task: NonNullable<ActivityEntry["task"]>;
			text: string;
			cancel: boolean;
		}) =>
			steerOrCancelTask({
				path: { ...path, id: task.id },
				body: {
					generation: task.generation,
					conversation: task.conversation,
					text,
					cancel,
					requestId: crypto.randomUUID(),
				},
				throwOnError: true,
			}),
		onSuccess: async () => {
			await activity.refetch();
		},
	});
	const seen = new Set<string>();
	const entries = loadedPages(activity.data)
		.flatMap((page) => page.content)
		.reverse()
		.map((entry): ActivityEntry => {
			const { task, review, run } = entry;
			const active =
				task != null && !seen.has(task.task) && task.state === "running" && !activity.hasNextPage;
			if (task) {
				seen.add(task.task);
			}
			const kind =
				new Map([
					["task", "Task"],
					["automation", "Automation"],
					["delivery", "Message"],
					["decision", "Feedback"],
				]).get(entry.kind) ?? "Activity";
			return {
				position: entry.position,
				at: new Date(entry.cause.at),
				title: `${kind} · ${entry.state}`,
				detail:
					task?.summary ??
					task?.latestInstruction.text ??
					entry.automation?.instruction ??
					entry.reason ??
					undefined,
				task: active
					? { id: task.task, generation: task.generation, conversation: task.conversation }
					: undefined,
				run:
					review != null && run != null ? (
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/my-reviews/$review/runs/$run"
									params={{ ...path, review, run }}
								/>
							}
						>
							Open run
						</InlineLink>
					) : undefined,
			};
		});
	let error: string | undefined;
	if (change.isError) {
		error = "We could not update this task.";
	}
	if (activity.isError) {
		error = "We could not load your activity.";
	}
	return (
		<MentorActivityPage
			entries={activity.isError ? [] : entries}
			pending={activity.isLoading || activity.isFetchingNextPage || change.isPending}
			error={error}
			more={
				activity.hasNextPage
					? () => {
							void activity.fetchNextPage();
						}
					: undefined
			}
			onSteer={(task, text, cancel) => change.mutate({ task, text, cancel })}
			startTask={
				<Collapsible>
					<CollapsibleSummary>New task</CollapsibleSummary>
					<CollapsibleContent>
						<NewTask
							onStarted={async () => {
								await activity.refetch();
							}}
						/>
					</CollapsibleContent>
				</Collapsible>
			}
			notes={<Notes />}
			tools={<Tools />}
			automations={<Automations />}
			conversations={<Conversations />}
		/>
	);
}
function ChooseWork({
	reviewId,
	onChoose,
}: {
	reviewId?: string;
	onChoose: (work: { reviewId: string; itemId: string }) => void;
}) {
	const path = Route.useParams();
	const reviews = useInfiniteQuery({
		...listMyReviewsInfiniteOptions({ path }),
		...personal,
		initialPageParam: { path },
		getNextPageParam: nextCursorOf,
	});
	const items = loadedPages(reviews.data).flatMap((page) => page.content);
	if (reviews.isError) {
		return <p role="alert">We could not load your work.</p>;
	}
	if (reviews.isLoading) {
		return <p role="status">Loading your work…</p>;
	}
	if (items.length === 0) {
		return <p>You have no reviewed work yet.</p>;
	}
	return (
		<div className="space-y-2">
			<Select
				items={items.map((item) => ({
					label: `${refText(item.reference, "named")} · ${formatDateTime(item.createdAt)}`,
					value: item.reviewId,
				}))}
				value={reviewId ?? null}
				onValueChange={(id) => {
					const work = items.find((item) => item.reviewId === id);
					if (work) {
						onChoose(work);
					}
				}}
			>
				<SelectTrigger aria-label="Reviewed work">
					<SelectValue placeholder="Choose reviewed work" />
				</SelectTrigger>
				<SelectContent aria-label="Reviewed work" />
			</Select>
			{reviews.hasNextPage && (
				<Button
					variant="ghost"
					pending={reviews.isFetchingNextPage}
					onClick={() => {
						void reviews.fetchNextPage();
					}}
				>
					More work
				</Button>
			)}
		</div>
	);
}
function NewTask({ onStarted }: { onStarted: () => Promise<void> }) {
	const { workspaceSlug } = Route.useParams();
	const [selected, choose] = useState<{ reviewId: string; itemId: string }>();
	const [text, write] = useState("");
	const trace = useQuery({
		...getOwnItemTraceOptions({
			path: { workspaceSlug, itemId: selected?.itemId ?? "" },
			query: { reviewId: selected?.reviewId ?? "" },
		}),
		...personal,
		enabled: selected !== undefined,
	});
	const revision = trace.isError ? undefined : trace.data?.review.itemVersion;
	const task = useMutation({
		gcTime: 0,
		mutationFn: async () => {
			if (!selected || revision === undefined) {
				throw new Error("Missing work version");
			}
			await startTask({
				path: { workspaceSlug },
				body: {
					source: selected.itemId,
					revision,
					conversation: "main",
					requestId: crypto.randomUUID(),
					text,
				},
				throwOnError: true,
			});
		},
		onSuccess: async () => {
			write("");
			await onStarted();
		},
	});
	return (
		<div className="max-w-2xl space-y-3">
			<ChooseWork reviewId={selected?.reviewId} onChoose={choose} />
			{selected && !trace.isLoading && revision === undefined && (
				<p>This version is unavailable.</p>
			)}
			<Textarea
				aria-label="Task instructions"
				maxLength={16_384}
				disabled={task.isPending}
				value={text}
				onChange={(event) => write(event.target.value)}
			/>
			<Button
				disabled={!text.trim() || revision === undefined}
				pending={task.isPending}
				onClick={() => task.mutate()}
			>
				Start task
			</Button>
			{task.isError && <p role="alert">We could not start this task.</p>}
		</div>
	);
}
function Notes() {
	const path = Route.useParams();
	const notes = useQuery({ ...listNotesOptions({ path }), ...personal });
	const [draft, edit] = useState<{ id: string; revision?: string; text: string }>({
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
	const tools = useQuery({ ...listConnectedToolsOptions({ path }), ...personal });
	if (tools.isError) {
		return <p role="alert">We could not load connected tools.</p>;
	}
	if (!tools.data) {
		return <p role="status">Loading tools…</p>;
	}
	if (tools.data.length === 0) {
		return <p>No connected tools.</p>;
	}
	return (
		<ul className="divide-y">
			{tools.data.map((tool) => (
				<li key={tool.connection} className="py-3">
					<strong>{tool.provider}</strong> · {tool.capabilities.join(", ")}
				</li>
			))}
		</ul>
	);
}
function Automations() {
	const path = Route.useParams();
	const rules = useQuery({ ...listAutomationsOptions({ path }), ...personal });
	const [instruction, write] = useState("");
	const [at, schedule] = useState("");
	const [repeat, frequency] = useState("once");
	const [work, choose] = useState<{ reviewId: string; itemId: string }>();
	const onWork = ["revision", "checks", "reply"].includes(repeat);
	const zone = new Intl.DateTimeFormat().resolvedOptions().timeZone;
	const save = useMutation({
		gcTime: 0,
		mutationFn: async (body: MentorAutomation) =>
			saveOrChangeAutomation({ path: { ...path, id: body.id }, body, throwOnError: true }),
		onSuccess: async (_, rule) => {
			if (rule.version === 1) {
				write("");
				schedule("");
			}
			await rules.refetch();
		},
	});
	if (rules.isError) {
		return <p role="alert">We could not load your automations.</p>;
	}
	if (!rules.data) {
		return <p role="status">Loading automations…</p>;
	}
	return (
		<div className="max-w-2xl space-y-3">
			{rules.data.length === 0 && <p>No automations yet.</p>}
			{rules.data.map((rule) => (
				<div key={rule.id} className="space-y-2 border-b py-3">
					<p className="wrap-anywhere">{rule.instruction}</p>
					<p>
						{rule.trigger.at == null
							? rule.trigger.event
							: formatDateTime(new Date(rule.trigger.at))}{" "}
						{rule.trigger.repeat?.rule} · {rule.state}
					</p>
					{(rule.state === "enabled" || rule.state === "paused") && (
						<>
							<Button
								variant="outline"
								disabled={save.isPending}
								onClick={() =>
									save.mutate({
										...rule,
										version: rule.version + 1,
										state: rule.state === "paused" ? "enabled" : "paused",
									})
								}
							>
								{rule.state === "paused" ? "Resume" : "Pause"}
							</Button>
							<Button
								variant="ghost"
								disabled={save.isPending}
								onClick={() =>
									save.mutate({ ...rule, version: rule.version + 1, state: "canceled" })
								}
							>
								Cancel automation
							</Button>
						</>
					)}
				</div>
			))}
			<Textarea
				aria-label="Instruction"
				disabled={save.isPending}
				value={instruction}
				maxLength={16_384}
				onChange={(event) => write(event.target.value)}
			/>
			<Select
				items={[
					{ value: "once", label: "Once" },
					{ value: "daily", label: "Daily" },
					{ value: "weekly", label: "Weekly" },
					{ value: "revision", label: "When the work changes" },
					{ value: "checks", label: "When checks change" },
					{ value: "reply", label: "When someone replies" },
				]}
				value={repeat}
				onValueChange={(value) => frequency(value ?? "once")}
			>
				<SelectTrigger aria-label="When to run">
					<SelectValue />
				</SelectTrigger>
				<SelectContent aria-label="When to run" />
			</Select>
			{onWork ? (
				<ChooseWork reviewId={work?.reviewId} onChoose={choose} />
			) : (
				<Field>
					<FieldLabel>Start time · {zone}</FieldLabel>
					<Input
						type="datetime-local"
						value={at}
						disabled={save.isPending}
						onChange={(event) => schedule(event.target.value)}
					/>
				</Field>
			)}
			{repeat !== "once" && <p>Repeats until you cancel it.</p>}
			<Button
				pending={save.isPending}
				disabled={!instruction.trim() || (onWork ? work === undefined : at === "")}
				onClick={() => {
					const trigger = onWork
						? { work: work?.itemId, event: repeat }
						: {
								at: new Date(at).toISOString(),
								repeat: repeat === "once" ? undefined : { rule: repeat, zone },
							};
					save.mutate({
						id: crypto.randomUUID(),
						version: 1,
						instruction,
						conversation: "main",
						trigger,
						stop: { kind: repeat === "once" ? "once" : "untilCanceled" },
						state: "enabled",
					});
				}}
			>
				Save automation
			</Button>
			{save.isError && <p role="alert">We could not save this automation.</p>}
		</div>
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
							<p key={JSON.stringify([match.conversation.id, match.nativeId])}>
								{match.roomId != null && match.entryId != null ? (
									<InlineLink
										render={
											<Link
												to="/w/$workspaceSlug/conversation"
												params={path}
												search={{
													conversation: match.roomId,
													entry: match.entryId,
													thread: match.parentEntryId ?? undefined,
												}}
											/>
										}
									>
										{formatDateTime(new Date(match.at))}
									</InlineLink>
								) : (
									<>
										{chatSource} · {formatDateTime(new Date(match.at))}
									</>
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
				.filter((room) => room.kind === "app" && !room.id.startsWith("thread:"))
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
