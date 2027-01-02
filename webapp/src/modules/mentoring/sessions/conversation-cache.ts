import {
	hashKey,
	type InfiniteData,
	infiniteQueryOptions,
	type Mutation,
	type MutationCache,
	type QueryClient,
	type QueryKey,
} from "@tanstack/react-query";

import {
	createInfiniteParams,
	getConversationOptions,
	getConversationQueryKey,
	getConversationThreadInfiniteOptions,
	getConversationThreadInfiniteQueryKey,
	listConversationEntriesInfiniteOptions,
	listConversationEntriesInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { getConversation, getConversationThread, listConversationEntries } from "@/api/sdk.gen";
import type {
	Conversation,
	CursorPageDtoConversationEntry,
	ConversationEntry,
	ConversationThread,
	ConversationThreadSummary,
	ConversationTurn,
	ProblemDetail,
} from "@/api/types.gen";
import { isRecord } from "@/lib/is-record";
import { queryOperationId } from "@/lib/query-operation-id";
import {
	invalidateWorkspaceReads,
	resetWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { isRemovedEntry, turnRequestOf } from "./conversation-entry";
import { conversationPath } from "./conversation-path";
import { isModelAnswer } from "./is-model-answer";

/**
 * the conversation's cache. The REST reads fill it; the live stream, the app's own writes and
 * a reconnect's snapshot all patch it through the functions here, so there is one writer per shape.
 */

/**
 * Pages are cached newest first, as TanStack Query keeps a list read backwards: the first read names
 * no cursor and gets the newest page, and each older page is the next one, read with its `nextCursor`.
 * A refetch starts at the newest page and walks back through as many pages as were loaded.
 */
export function conversationEntriesOptions(workspaceSlug: string, conversation?: string) {
	const options = {
		path: conversationPath(workspaceSlug, conversation),
	};
	const read = listConversationEntriesInfiniteOptions(options);
	return {
		...read,
		queryFn: async ({ client, queryKey, pageParam, signal }: Parameters<ReadOf<typeof read>>[0]) =>
			scopedRead(client, workspaceSlug, hashKey(queryKey), async () =>
				listConversationEntries({
					...queryKey[0],
					...createInfiniteParams(queryKey, pageOf(pageParam)),
					signal,
					throwOnError: true,
				}),
			),
		initialPageParam: options,
		getNextPageParam: (older: CursorPageDtoConversationEntry) => older.nextCursor,
	};
}

type ReadOf<Options> = Options extends { queryFn?: infer Read }
	? Exclude<Read, undefined | symbol>
	: never;

/** A page to read: the first one's options, or the cursor of an older one. */
function pageOf<Page extends object>(
	pageParam: string | Page,
): Page | { query: { cursor: string } } {
	return typeof pageParam === "object" ? pageParam : { query: { cursor: pageParam } };
}

export function conversationThreadOptions(workspaceSlug: string, parentEntryId: string) {
	const options = { path: { workspaceSlug, entryId: parentEntryId } };
	const read = getConversationThreadInfiniteOptions(options);
	return infiniteQueryOptions<
		ConversationThreadPage,
		ProblemDetail,
		InfiniteData<ConversationThreadPage>,
		typeof read.queryKey,
		string | typeof options
	>({
		queryKey: read.queryKey,
		queryFn: async ({
			client,
			queryKey,
			pageParam,
			signal,
		}: Parameters<ReadOf<typeof read>>[0]) => {
			const { replies, ...thread } = await scopedRead(
				client,
				workspaceSlug,
				hashKey(queryKey),
				async () =>
					getConversationThread({
						...queryKey[0],
						...createInfiniteParams(queryKey, pageOf(pageParam)),
						signal,
						throwOnError: true,
					}),
			);
			return { ...thread, ...replies };
		},
		initialPageParam: options,
		getNextPageParam: (older: ConversationThreadPage) => older.nextCursor,
	});
}

/**
 * A thread as the cache keeps it: the message and its page of replies at one level, so the functions
 * here patch a thread's pages and the timeline's pages alike.
 */
export type ConversationThreadPage = Omit<ConversationThread, "replies"> &
	CursorPageDtoConversationEntry;

/** The conversation's state: its active turns, threads and read marker. */
export function conversationOptions(workspaceSlug: string, conversation?: string) {
	const read = getConversationOptions({
		path: conversationPath(workspaceSlug, conversation),
	});
	return {
		...read,
		queryFn: async ({ client, queryKey, signal }: Parameters<ReadOf<typeof read>>[0]) =>
			scopedRead(client, workspaceSlug, hashKey(queryKey), async () =>
				getConversation({ ...queryKey[0], signal, throwOnError: true }),
			),
	};
}

const SCOPE_EPOCH_HEADER = "X-Conversation-Scope-Epoch";

/** The generation of the conversation's scope that a read or a deletion answered in. Every one carries it. */
export function scopeEpochOf(response: Response): number {
	const header = response.headers.get(SCOPE_EPOCH_HEADER);
	const epoch = Number(header);
	if (header === null || !Number.isSafeInteger(epoch) || epoch < 0) {
		throw new TypeError(`The conversation response carries no valid ${SCOPE_EPOCH_HEADER}`);
	}
	return epoch;
}

// A query owns its watermark. Evicting it also releases the position, including on sign-out.
const positions = new WeakMap<object, number>();
// Removed answers leave the timeline entirely. Keep their IDs only while this page is cached.
const removedAnswers = new WeakMap<object, Set<string>>();
function advance(client: QueryClient, key: QueryKey, position: number) {
	const query = client.getQueryCache().get(hashKey(key));
	if (!query || position <= (positions.get(query) ?? -1)) {
		return;
	}
	positions.set(query, position);
	// A later cursor page can finish after a live change to an earlier page. Cancel the
	// assembled result before patching, while TanStack can still restore the prior pages.
	if (
		query.state.fetchStatus === "fetching" &&
		isRecord(query.state.data) &&
		Array.isArray(query.state.data.pages) &&
		(query.state.data.pages.length > 1 || query.state.fetchMeta !== null)
	) {
		void client.cancelQueries({ queryKey: key, exact: true });
	}
}
function readPosition(data: unknown, response: Response) {
	const header = response.headers.get("X-Conversation-Position");
	const fallback = header !== null && /^\d+$/u.test(header) ? Number(header) : Number.NaN;
	const position = isRecord(data) && typeof data.position === "number" ? data.position : fallback;
	if (!Number.isSafeInteger(position) || position < 0) {
		throw new TypeError("Missing or invalid conversation position");
	}
	return position;
}

/** Reads of a scope older than one this client already saw, before the read fails. */
const SCOPED_READ_ATTEMPTS = 3;

/**
 * A read answered in a scope older than one the client already saw would bring back what that scope
 * withdrew, so it is read again. A read answered in a newer scope moves the client to it.
 */
async function scopedRead<Data extends object>(
	queryClient: QueryClient,
	workspaceSlug: string,
	queryHash: string,
	read: () => Promise<{ data: Data; response: Response }>,
	attempt = 1,
): Promise<Data> {
	const { data, response } = await read();
	const epoch = scopeEpochOf(response);
	const query = queryClient.getQueryCache().get(queryHash);
	const position = readPosition(data, response);
	if (
		epoch < currentEpoch(queryClient, workspaceSlug) ||
		(query !== undefined && position < (positions.get(query) ?? 0))
	) {
		if (attempt >= SCOPED_READ_ATTEMPTS) {
			throw new Error("The conversation changed while it was read.");
		}
		return scopedRead(queryClient, workspaceSlug, queryHash, read, attempt + 1);
	}
	if (query) {
		positions.set(query, position);
	}
	if (observeScopeEpoch(queryClient, workspaceSlug, epoch)) {
		void rereadScope(queryClient, workspaceSlug, queryHash);
	}
	return response.headers.has("X-Conversation-Position")
		? { ...data, readPosition: position }
		: data;
}

export const submitKey = (workspaceSlug: string, room?: string) =>
	room === undefined
		? (["submitConversationTurn", workspaceSlug] as const)
		: (["submitConversationTurn", workspaceSlug, room] as const);

export const voteKey = (workspaceSlug: string) => ["conversationVote", workspaceSlug] as const;

/** Sends the page no longer shows that are still on their way, until their requests end. */
const hiddenSends = new WeakSet();
const watchedSends = new WeakSet<MutationCache>();

export function isHiddenSend(send: Mutation): boolean {
	return hiddenSends.has(send);
}

/**
 * Forgets the workspace's sends that `matches` names, every attempt of each: the page stops showing
 * them. A send that ended leaves the mutation cache. One still on its way stays there, hidden, until its
 * request ends and then leaves: removing it earlier would let the page read as idle while its request
 * is open, and its end would then bring its words back.
 */
export function forgetSends(
	queryClient: QueryClient,
	workspaceSlug: string,
	matches: (requestId: string | undefined) => boolean,
) {
	const sends = queryClient.getMutationCache();
	for (const mutation of sends.findAll({ mutationKey: submitKey(workspaceSlug) })) {
		const { variables, status } = mutation.state;
		if (!matches(turnRequestOf(variables)?.requestId)) {
			continue;
		}
		if (status !== "pending") {
			sends.remove(mutation);
			continue;
		}
		hiddenSends.add(mutation);
		if (!watchedSends.has(sends)) {
			watchedSends.add(sends);
			sends.subscribe(({ mutation: changed }) => {
				if (changed && hiddenSends.has(changed) && changed.state.status !== "pending") {
					hiddenSends.delete(changed);
					sends.remove(changed);
				}
			});
		}
	}
}

/** The loaded entries in the order they were written: the oldest page first. */
export function entriesOf(pages: { content: ConversationEntry[] }[]): ConversationEntry[] {
	return [...pages].reverse().flatMap((page) => page.content);
}

const entriesKey = (workspaceSlug: string, room?: string) =>
	listConversationEntriesInfiniteQueryKey({ path: conversationPath(workspaceSlug, room) });

const threadKey = (workspaceSlug: string, parentEntryId: string) =>
	getConversationThreadInfiniteQueryKey({ path: { workspaceSlug, entryId: parentEntryId } });

const conversationKey = (workspaceSlug: string, room?: string) =>
	getConversationQueryKey({ path: conversationPath(workspaceSlug, room) });

const CONVERSATION_PAGES: ReadonlySet<string> = new Set(
	[entriesKey(""), threadKey("", "")].map(([key]) => key._id),
);

const CONVERSATION_STATES: ReadonlySet<string> = new Set([conversationKey("")[0]._id]);

const CONVERSATION_READS: ReadonlySet<string> = new Set([
	...CONVERSATION_STATES,
	...CONVERSATION_PAGES,
]);

/** Matches the named reads in every conversation of the workspace. */
function isReadOf(workspaceSlug: string, reads = CONVERSATION_PAGES) {
	return ({ queryKey }: { queryKey: QueryKey }) => {
		const id = queryOperationId(queryKey);
		const [key] = queryKey;
		return (
			id !== undefined &&
			reads.has(id) &&
			isRecord(key) &&
			isRecord(key.path) &&
			key.path.workspaceSlug === workspaceSlug
		);
	};
}

/**
 * Reads the conversation's state and every loaded page of it and its threads again. The query that is landing now
 * is read again once its fetch lands: its other pages, cached or read earlier in the same fetch, can
 * be from the older scope. A page still on its first read holds nothing yet, and its own answer is
 * checked when it lands.
 */
async function rereadScope(queryClient: QueryClient, workspaceSlug: string, landing: string) {
	const isPage = isReadOf(workspaceSlug);
	const cache = queryClient.getQueryCache();
	const landingQuery = cache.get(landing);
	if (landingQuery !== undefined && isPage(landingQuery) && landingQuery.state.data !== undefined) {
		const stop = cache.subscribe(({ type, query }) => {
			if (query.queryHash !== landing) {
				return;
			}
			if (type === "removed") {
				stop();
			} else if (query.state.fetchStatus !== "fetching") {
				stop();
				void queryClient.invalidateQueries({ predicate: ({ queryHash }) => queryHash === landing });
			}
		});
	}
	const isRead = isReadOf(workspaceSlug, CONVERSATION_READS);
	await queryClient.invalidateQueries({
		predicate: (query) =>
			isRead(query) && query.queryHash !== landing && query.state.data !== undefined,
	});
}

/** Reads the whole conversation again: its state, its pages and every loaded thread. */
export async function rereadConversation(queryClient: QueryClient, workspaceSlug: string) {
	await invalidateWorkspaceReads(queryClient, workspaceSlug, CONVERSATION_READS);
}

/**
 * The reader can no longer read the conversation: everything it showed leaves the cache, and its
 * reads run again, so the page shows why instead of the withdrawn words.
 */
export async function forgetConversation(queryClient: QueryClient, workspaceSlug: string) {
	forgetSends(queryClient, workspaceSlug, () => true);
	await resetWorkspaceReads(queryClient, workspaceSlug, CONVERSATION_READS);
}

type Pages<P extends { content: ConversationEntry[] }> = InfiniteData<P>;

function newestSeq(pages: { content: ConversationEntry[] }[]): number | undefined {
	return pages[0]?.content.at(-1)?.seq;
}

/**
 * A copy of a message that arrives late, such as a send's answer, never brings back words the
 * developer deleted and never reopens its ended turn.
 */
function laterCopy(stored: ConversationEntry, incoming: ConversationEntry): ConversationEntry {
	if (stored.position > incoming.position || (stored.deleted && !incoming.deleted)) {
		return stored;
	}
	return incoming;
}

/**
 * Puts `entry` where its `seq` belongs: in place of the stored copy, at the end of the newest page,
 * or in order inside the loaded range. An entry older than every loaded page is left for the read
 * that reaches it.
 */
function upsertEntry<P extends { content: ConversationEntry[]; nextCursor?: string }>(
	data: Pages<P>,
	entry: ConversationEntry,
): Pages<P> {
	const remove = isRemovedEntry(entry);
	const index = data.pages.findIndex((page) => page.content.some(({ id }) => id === entry.id));
	if (index !== -1) {
		const current = data.pages[index]?.content.find((item) => item.id === entry.id);
		if (current && current.position > entry.position) {
			return data;
		}
		return {
			...data,
			pages: data.pages.map((page, pageIndex) =>
				pageIndex === index
					? {
							...page,
							content: remove
								? page.content.filter(({ id }) => id !== entry.id)
								: page.content.map((stored) =>
										stored.id === entry.id ? laterCopy(stored, entry) : stored,
									),
						}
					: page,
			),
		};
	}
	if (remove || data.pages.length === 0) {
		return data;
	}
	const newest = newestSeq(data.pages);
	let target = 0;
	if (newest !== undefined && entry.seq < newest) {
		target = data.pages.findIndex((page) => (page.content[0]?.seq ?? Infinity) <= entry.seq);
		if (target === -1) {
			if (data.pages.at(-1)?.nextCursor !== undefined) {
				return data;
			}
			target = data.pages.length - 1;
		}
	}
	return {
		...data,
		pages: data.pages.map((page, pageIndex) =>
			pageIndex === target
				? { ...page, content: [...page.content, entry].sort((a, b) => a.seq - b.seq) }
				: page,
		),
	};
}

function patchEntry<P extends { content: ConversationEntry[] }>(
	data: Pages<P>,
	entryId: string,
	patch: (entry: ConversationEntry) => ConversationEntry,
): Pages<P> {
	return {
		...data,
		pages: data.pages.map((page) =>
			page.content.some(({ id }) => id === entryId)
				? {
						...page,
						content: page.content.map((entry) => (entry.id === entryId ? patch(entry) : entry)),
					}
				: page,
		),
	};
}

/** A reply moves its parent's summary forward; the server sends the reply, not the parent again. */
function summaryAfter(
	summary: ConversationThreadSummary | undefined,
	reply: ConversationEntry & { parentEntryId: string },
): ConversationThreadSummary | undefined {
	if (summary && summary.position >= reply.position) {
		return summary;
	}
	if (isRemovedEntry(reply)) {
		return (
			summary && {
				...summary,
				position: reply.position,
				replyCount: Math.max(0, summary.replyCount - 1),
			}
		);
	}
	if (summary === undefined) {
		return {
			conversationId: reply.conversationId,
			parentEntryId: reply.parentEntryId,
			replyCount: 1,
			lastReplyAt: reply.createdAt,
			latestSeq: reply.seq,
			position: reply.position,
		};
	}
	if (reply.seq <= summary.latestSeq) {
		return { ...summary, position: reply.position };
	}
	return {
		...summary,
		replyCount: summary.replyCount + 1,
		lastReplyAt: reply.createdAt,
		latestSeq: reply.seq,
		position: reply.position,
	};
}

/**
 * A message's thread summary shows on the message in the main pages and above its open thread. This
 * is its one writer, so both places show the same count.
 */
function patchThreadSummary(
	queryClient: QueryClient,
	workspaceSlug: string,
	parentEntryId: string,
	update: (summary: ConversationThreadSummary | undefined) => ConversationThreadSummary | undefined,
	room?: string,
) {
	const patch = (parent: ConversationEntry): ConversationEntry => ({
		...parent,
		thread: update(parent.thread),
	});
	queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
		entriesKey(workspaceSlug, room),
		(data) => data && patchEntry(data, parentEntryId, patch),
	);
	queryClient.setQueryData<Pages<ConversationThreadPage>>(
		threadKey(workspaceSlug, parentEntryId),
		(data) =>
			data && {
				...data,
				pages: data.pages.map((page) => ({ ...page, parent: patch(page.parent) })),
			},
	);
}

/** The server's read marker, from a snapshot, a `read` event or a read request's answer: it only moves forward. */
export function applyRead(
	queryClient: QueryClient,
	workspaceSlug: string,
	at: Date,
	position: number,
	room?: string,
) {
	advance(queryClient, conversationKey(workspaceSlug, room), position);
	queryClient.setQueryData<Conversation>(
		conversationKey(workspaceSlug, room),
		(conversation) =>
			conversation && {
				...conversation,
				lastReadAt:
					conversation.lastReadAt !== undefined && conversation.lastReadAt > at
						? conversation.lastReadAt
						: at,
			},
	);
}

/** A shown Hephaestus answer, in the conversation or any thread, moves the conversation's newest answer. */
function applyAnswer(
	queryClient: QueryClient,
	workspaceSlug: string,
	entry: ConversationEntry,
	room?: string,
) {
	if (!isModelAnswer(entry) || entry.deleted) {
		return;
	}
	queryClient.setQueryData<Conversation>(
		conversationKey(workspaceSlug, room),
		(conversation) =>
			conversation && {
				...conversation,
				lastAnswerAt:
					conversation.lastAnswerAt !== undefined && conversation.lastAnswerAt > entry.createdAt
						? conversation.lastAnswerAt
						: entry.createdAt,
			},
	);
}

export function applyEntry(
	queryClient: QueryClient,
	workspaceSlug: string,
	entry: ConversationEntry,
	room?: string,
) {
	const key = scopeKey(workspaceSlug, entry.parentEntryId, room);
	const timelineQuery = queryClient.getQueryCache().get(hashKey(key));
	if (timelineQuery) {
		// A reconnect can omit a withdrawn answer without sending its deletion. Use the
		// newest page's read position, since loading an older page does not refresh it.
		const newest = queryClient.getQueryData<InfiniteData<{ readPosition?: number }>>(key)?.pages[0];
		if (newest?.readPosition !== undefined && entry.position <= newest.readPosition) {
			return;
		}
		const removed = removedAnswers.get(timelineQuery);
		if (removed?.has(entry.id) === true) {
			return;
		}
		if (isRemovedEntry(entry)) {
			removedAnswers.set(timelineQuery, (removed ?? new Set<string>()).add(entry.id));
		}
	}
	advance(queryClient, conversationKey(workspaceSlug, room), entry.position);
	advance(queryClient, entriesKey(workspaceSlug, room), entry.position);
	advance(queryClient, threadKey(workspaceSlug, entry.parentEntryId ?? entry.id), entry.position);
	applyAnswer(queryClient, workspaceSlug, entry, room);
	const { parentEntryId } = entry;
	if (parentEntryId === undefined) {
		queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
			entriesKey(workspaceSlug, room),
			(data) => data && upsertEntry(data, entry),
		);
		// The message may head an open thread, which shows it too.
		queryClient.setQueryData<Pages<ConversationThreadPage>>(
			threadKey(workspaceSlug, entry.id),
			(data) =>
				data && {
					...data,
					pages: data.pages.map((page) => ({ ...page, parent: laterCopy(page.parent, entry) })),
				},
		);
		return;
	}
	const reply = { ...entry, parentEntryId };
	queryClient.setQueryData<Pages<ConversationThreadPage>>(
		threadKey(workspaceSlug, parentEntryId),
		(data) => data && upsertEntry(data, entry),
	);
	patchThreadSummary(
		queryClient,
		workspaceSlug,
		parentEntryId,
		(summary) => summaryAfter(summary, reply),
		room,
	);
}

/** Patches one message wherever it is shown. */
export function patchShownEntry(
	queryClient: QueryClient,
	workspaceSlug: string,
	entry: Pick<ConversationEntry, "id" | "parentEntryId">,
	patch: (entry: ConversationEntry) => ConversationEntry,
	room?: string,
) {
	if (entry.parentEntryId === undefined) {
		queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
			entriesKey(workspaceSlug, room),
			(data) => data && patchEntry(data, entry.id, patch),
		);
		// The message may head an open thread, which shows it too.
		queryClient.setQueryData<Pages<ConversationThreadPage>>(
			threadKey(workspaceSlug, entry.id),
			(data) =>
				data && {
					...data,
					pages: data.pages.map((page) => ({ ...page, parent: patch(page.parent) })),
				},
		);
		return;
	}
	queryClient.setQueryData<Pages<ConversationThreadPage>>(
		threadKey(workspaceSlug, entry.parentEntryId),
		(data) => data && patchEntry(data, entry.id, patch),
	);
}

/**
 * The server's answer to a vote. It carries the whole message as the vote saw it, but only the vote
 * is news: words edited or deleted since stay, and a message no longer shown is not shown again.
 */
export function applyVote(
	queryClient: QueryClient,
	workspaceSlug: string,
	voted: ConversationEntry,
	room?: string,
) {
	advance(queryClient, scopeKey(workspaceSlug, voted.parentEntryId, room), voted.position);
	if (voted.parentEntryId === undefined) {
		advance(queryClient, threadKey(workspaceSlug, voted.id), voted.position);
	}
	patchShownEntry(
		queryClient,
		workspaceSlug,
		voted,
		(shown) =>
			shown.position > voted.position
				? shown
				: { ...shown, position: voted.position, vote: voted.vote },
		room,
	);
}

/** The pages of one scope: the main conversation, or one thread. */
const scopeKey = (workspaceSlug: string, parentEntryId: string | undefined, room?: string) =>
	parentEntryId === undefined
		? entriesKey(workspaceSlug, room)
		: threadKey(workspaceSlug, parentEntryId);

function withActiveTurn(turns: ConversationTurn[], turn: ConversationTurn): ConversationTurn[] {
	const others = turns.filter(({ id }) => id !== turn.id);
	if (turn.status !== "QUEUED" && turn.status !== "RUNNING") {
		return others;
	}
	return [...others, turn].sort((a, b) => a.createdAt.getTime() - b.createdAt.getTime());
}

/** The question a turn answers carries how the turn ended, so a stopped or failed turn reads the same after a reload. */
function withTurnOutcome(entry: ConversationEntry, turn: ConversationTurn): ConversationEntry {
	if (entry.kind !== "USER" || entry.turnId !== turn.id || entry.position > turn.position) {
		return entry;
	}
	const { turnError: _previousError, ...question } = entry;
	return {
		...question,
		position: turn.position,
		turnStatus: turn.status,
		...(turn.status === "FAILED" && turn.error !== undefined ? { turnError: turn.error } : {}),
	};
}

function patchQuestion<P extends { content: ConversationEntry[] }>(
	data: Pages<P>,
	turn: ConversationTurn,
): Pages<P> {
	return {
		...data,
		pages: data.pages.map((page) =>
			page.content.some(({ turnId }) => turnId === turn.id)
				? { ...page, content: page.content.map((entry) => withTurnOutcome(entry, turn)) }
				: page,
		),
	};
}

/** The turn as the cache shows it: among the active turns, or ended on its question. */
function cachedTurn(
	queryClient: QueryClient,
	workspaceSlug: string,
	turn: ConversationTurn,
	room?: string,
): { active?: ConversationTurn; position?: number } {
	const active = queryClient
		.getQueryData<Conversation>(conversationKey(workspaceSlug, room))
		?.activeTurns.find(({ id }) => id === turn.id);
	if (active !== undefined) {
		return { active, position: active.position };
	}
	const question = queryClient
		.getQueryData<Pages<CursorPageDtoConversationEntry | ConversationThreadPage>>(
			scopeKey(workspaceSlug, turn.parentEntryId, room),
		)
		?.pages.flatMap(({ content }) => content)
		.find((entry) => entry.kind === "USER" && entry.turnId === turn.id);
	return { position: question?.position };
}

function readEpoch(value: unknown): number {
	return isRecord(value) && typeof value.scopeEpoch === "number" ? value.scopeEpoch : 0;
}

/**
 * The newest scope each workspace's conversation was seen in. A page or an event can show it before
 * the conversation's state is read, or while that read failed; inventing a state to hold it would hide
 * that failure.
 */
const seenEpochs = new WeakMap<QueryClient, Map<string, number>>();

function currentEpoch(queryClient: QueryClient, workspaceSlug: string): number {
	return Math.max(
		readEpoch(queryClient.getQueryData(conversationKey(workspaceSlug))),
		seenEpochs.get(queryClient)?.get(workspaceSlug) ?? 0,
	);
}

/**
 * Moves the client to a newer scope as soon as a read, an event or a deletion shows it: partial
 * answers are dropped, and the pages that no screen shows are forgotten, so opening one again reads
 * it instead of showing what the scope withdrew. The caller reads the shown pages again. Returns
 * whether the scope was newer.
 */
export function observeScopeEpoch(
	queryClient: QueryClient,
	workspaceSlug: string,
	epoch: number,
): boolean {
	if (epoch <= currentEpoch(queryClient, workspaceSlug)) {
		return false;
	}
	const seen = seenEpochs.get(queryClient) ?? new Map<string, number>();
	seenEpochs.set(queryClient, seen.set(workspaceSlug, epoch));
	// Erasure wins over Retry. Any history removal moves the scope: the whole conversation, one message, a
	// retention sweep. A send made before it may have been stored and then erased, and the client cannot tell
	// which, so every send of this workspace goes, with its words and its Retry. A send made after this scope
	// is observed is not in the cache yet.
	forgetSends(queryClient, workspaceSlug, () => true);
	const isPage = isReadOf(workspaceSlug);
	// A read in flight, such as a loader's before its screen mounts, is checked when it lands.
	queryClient.removeQueries({
		type: "inactive",
		predicate: (query) => isPage(query) && query.state.fetchStatus !== "fetching",
	});
	queryClient.setQueriesData<Conversation>(
		{ predicate: isReadOf(workspaceSlug, CONVERSATION_STATES) },
		(current) =>
			current && {
				...current,
				scopeEpoch: epoch,
				activeTurns: current.activeTurns.map((turn) => {
					const { partial: _partial, ...rest } = turn;
					return rest;
				}),
			},
	);
	return true;
}

/**
 * A state older than the one the cache shows, from a snapshot, a read or the live stream, such as a
 * send's answer that arrives after the turn started or ended.
 */
function isStale(
	queryClient: QueryClient,
	workspaceSlug: string,
	turn: ConversationTurn,
	room?: string,
): boolean {
	if (readEpoch(turn) < currentEpoch(queryClient, workspaceSlug)) {
		return true;
	}
	const { position } = cachedTurn(queryClient, workspaceSlug, turn, room);
	const snapshot = queryClient.getQueryData<Conversation>(conversationKey(workspaceSlug, room));
	return turn.position < Math.max(position ?? 0, snapshot?.position ?? 0);
}

export function applyTurn(
	queryClient: QueryClient,
	workspaceSlug: string,
	turn: ConversationTurn,
	room?: string,
) {
	if (isStale(queryClient, workspaceSlug, turn, room)) {
		return;
	}
	observeScopeEpoch(queryClient, workspaceSlug, readEpoch(turn));
	advance(queryClient, conversationKey(workspaceSlug, room), turn.position);
	advance(queryClient, scopeKey(workspaceSlug, turn.parentEntryId, room), turn.position);
	if (turn.parentEntryId === undefined) {
		queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
			entriesKey(workspaceSlug, room),
			(data) => data && patchQuestion(data, turn),
		);
	} else {
		queryClient.setQueryData<Pages<ConversationThreadPage>>(
			threadKey(workspaceSlug, turn.parentEntryId),
			(data) => data && patchQuestion(data, turn),
		);
	}
	queryClient.setQueryData<Conversation>(
		conversationKey(workspaceSlug, room),
		(conversation) =>
			conversation && {
				...conversation,
				activeTurns: withActiveTurn(conversation.activeTurns, turn),
			},
	);
}

/**
 * A send's answer: its stored question and its turn, as one update. An answer older than the turn the
 * cache shows only adds the question, with the turn as the cache knows it.
 */
export function applySubmission(
	queryClient: QueryClient,
	workspaceSlug: string,
	{ question, turn }: { question: ConversationEntry; turn: ConversationTurn },
	room?: string,
) {
	if (readEpoch(turn) < currentEpoch(queryClient, workspaceSlug)) {
		return;
	}
	if (isStale(queryClient, workspaceSlug, turn, room)) {
		const { active } = cachedTurn(queryClient, workspaceSlug, turn, room);
		applyEntry(
			queryClient,
			workspaceSlug,
			active ? withTurnOutcome(question, active) : question,
			room,
		);
		return;
	}
	// The stored question can have a later position than the turn it belongs to.
	// Compare the turn with the prior cache before inserting that question.
	applyTurn(queryClient, workspaceSlug, turn, room);
	applyEntry(queryClient, workspaceSlug, withTurnOutcome(question, turn), room);
}

/**
 * A snapshot arrives on every (re)connect. An edit, a deletion or a turn's end can happen while the
 * stream is down without moving `latestSeq`, so every loaded page of the conversation and of its
 * threads is read again. Settles once the pages in view are read.
 */
export async function applySnapshot(
	queryClient: QueryClient,
	workspaceSlug: string,
	snapshot: Conversation,
	room?: string,
): Promise<void> {
	const key = conversationKey(workspaceSlug, room);
	const query = queryClient.getQueryCache().get(hashKey(key));
	if (
		readEpoch(snapshot) < currentEpoch(queryClient, workspaceSlug) ||
		snapshot.position <
			Math.max(
				queryClient.getQueryData<Conversation>(key)?.position ?? 0,
				query ? (positions.get(query) ?? 0) : 0,
			)
	) {
		return;
	}
	observeScopeEpoch(queryClient, workspaceSlug, snapshot.scopeEpoch);
	advance(queryClient, key, snapshot.position);
	advance(queryClient, entriesKey(workspaceSlug, room), snapshot.position);
	queryClient.setQueryData<Conversation>(key, snapshot);
	// Patch before invalidating: a later `setQueryData` would mark the invalidated pages fresh again.
	for (const summary of snapshot.threads) {
		advance(queryClient, threadKey(workspaceSlug, summary.parentEntryId), snapshot.position);
		patchThreadSummary(
			queryClient,
			workspaceSlug,
			summary.parentEntryId,
			(current) => (current && current.position > summary.position ? current : summary),
			room,
		);
	}
	await invalidateWorkspaceReads(queryClient, workspaceSlug, CONVERSATION_PAGES);
}
