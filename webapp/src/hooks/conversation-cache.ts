import {
	hashKey,
	type InfiniteData,
	infiniteQueryOptions,
	type QueryClient,
	type QueryFunctionContext,
	type QueryKey,
	queryOptions,
} from "@tanstack/react-query";

import {
	createInfiniteParams,
	getConversationQueryKey,
	getConversationThreadInfiniteOptions,
	getConversationThreadInfiniteQueryKey,
	getPersonalConversationQueryKey,
	getPersonalConversationTurnQueryKey,
	listConversationEntriesInfiniteQueryKey,
	listPersonalConversationEntriesInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import {
	getConversation,
	getConversationThread,
	getPersonalConversation,
	getPersonalConversationTurn,
	listConversationEntries,
	listPersonalConversationEntries,
} from "@/api/sdk.gen";
import type {
	Conversation,
	CursorPageDtoConversationEntry,
	ConversationEntry,
	ConversationThread,
	ConversationThreadSummary,
	ConversationTurn,
	ProblemDetail,
} from "@/api/types.gen";
import { isRemovedEntry } from "@/lib/conversation-entry";
import {
	type ConversationPlace,
	isPlaceRead,
	PERSONAL_PLACE,
	placeId,
	workspacePlace,
} from "@/lib/conversation-place";
import { queryOperationId } from "@/lib/query-operation-id";

/**
 * the conversation's cache. The REST reads fill it; the live stream, the app's own writes and
 * a reconnect's snapshot all patch it through the functions here, so there is one writer per shape.
 */

/**
 * Pages are cached newest first, as TanStack Query keeps a list read backwards: the first read names
 * no cursor and gets the newest page, and each older page is the next one, read with its `nextCursor`.
 * A refetch starts at the newest page and walks back through as many pages as were loaded.
 */
export function conversationEntriesOptions(place: ConversationPlace) {
	return infiniteQueryOptions<
		CursorPageDtoConversationEntry,
		ProblemDetail,
		InfiniteData<CursorPageDtoConversationEntry>,
		QueryKey,
		string | undefined
	>({
		queryKey: entriesKey(place),
		queryFn: orderedRead(place, async ({ client, queryKey, pageParam, signal }) => {
			const query = pageParam === undefined ? undefined : { cursor: pageParam };
			return scopedRead(client, place, hashKey(queryKey), async () =>
				place.kind === "workspace"
					? listConversationEntries({
							path: { workspaceSlug: place.workspaceSlug },
							query,
							signal,
							throwOnError: true,
						})
					: listPersonalConversationEntries({ query, signal, throwOnError: true }),
			);
		}),
		initialPageParam: undefined,
		getNextPageParam: (older) => older.nextCursor,
	});
}

/** A thread of a workspace's conversation; the person's own place has no threads. */
export function conversationThreadOptions(workspaceSlug: string, parentEntryId: string) {
	const place = workspacePlace(workspaceSlug);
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
		queryFn: orderedRead(
			place,
			async ({ client, queryKey, pageParam, signal }: Parameters<ReadOf<typeof read>>[0]) => {
				const { replies, ...thread } = await scopedRead(
					client,
					place,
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
		),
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

type ReadOf<Options> = Options extends { queryFn?: infer Read }
	? Exclude<Read, undefined | symbol>
	: never;

/** A page to read: the first one's options, or the cursor of an older one. */
function pageOf<Page extends object>(
	pageParam: string | Page,
): Page | { query: { cursor: string } } {
	return typeof pageParam === "object" ? pageParam : { query: { cursor: pageParam } };
}

/** The conversation's state: its active turns, threads and read marker. */
export function conversationOptions(place: ConversationPlace) {
	return queryOptions<Conversation, ProblemDetail>({
		queryKey: conversationKey(place),
		queryFn: readConversation(place),
	});
}

/** The read of `conversationOptions`, for a caller that loads this module on demand. */
export function readConversation(place: ConversationPlace) {
	return orderedRead(place, async ({ client, queryKey, signal }: QueryFunctionContext) =>
		scopedRead(client, place, hashKey(queryKey), async () =>
			place.kind === "workspace"
				? getConversation({
						path: { workspaceSlug: place.workspaceSlug },
						signal,
						throwOnError: true,
					})
				: getPersonalConversation({ signal, throwOnError: true }),
		),
	);
}

/** One request of the person's own conversation, as `?request=` names it. */
export function personalTurnOptions(turnId: string) {
	return queryOptions<ConversationTurn, ProblemDetail>({
		queryKey: getPersonalConversationTurnQueryKey({ path: { turnId } }),
		queryFn: async ({ client, queryKey, signal }) =>
			scopedRead(client, PERSONAL_PLACE, hashKey(queryKey), async () =>
				getPersonalConversationTurn({ path: { turnId }, signal, throwOnError: true }),
			),
	});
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

/** Reads of a scope older than one this client already saw, before the read fails. */
const SCOPED_READ_ATTEMPTS = 3;

/**
 * A read answered in a scope older than one the client already saw would bring back what that scope
 * withdrew, so it is read again. A read answered in a newer scope moves the client to it.
 */
async function scopedRead<Data>(
	queryClient: QueryClient,
	place: ConversationPlace,
	queryHash: string,
	read: () => Promise<{ data: Data; response: Response }>,
	attempt = 1,
): Promise<Data> {
	const { data, response } = await read();
	const epoch = scopeEpochOf(response);
	if (epoch < currentEpoch(queryClient, place)) {
		if (attempt >= SCOPED_READ_ATTEMPTS) {
			throw new Error("The conversation changed while it was read.");
		}
		return scopedRead(queryClient, place, queryHash, read, attempt + 1);
	}
	if (observeScopeEpoch(queryClient, place, epoch)) {
		void rereadScope(queryClient, place, queryHash);
	}
	return data;
}

/** The loaded entries in the order they were written: the oldest page first. */
export function entriesOf(pages: { content: ConversationEntry[] }[]): ConversationEntry[] {
	return [...pages].reverse().flatMap((page) => page.content);
}

const entriesKey = (place: ConversationPlace): QueryKey =>
	place.kind === "workspace"
		? listConversationEntriesInfiniteQueryKey({ path: { workspaceSlug: place.workspaceSlug } })
		: listPersonalConversationEntriesInfiniteQueryKey();

/** A thread's pages; none in the person's own place, which has no threads. */
const threadKey = (place: ConversationPlace, parentEntryId: string): QueryKey | undefined =>
	place.kind === "workspace"
		? getConversationThreadInfiniteQueryKey({
				path: { workspaceSlug: place.workspaceSlug, entryId: parentEntryId },
			})
		: undefined;

const conversationKey = (place: ConversationPlace): QueryKey =>
	place.kind === "workspace"
		? getConversationQueryKey({ path: { workspaceSlug: place.workspaceSlug } })
		: getPersonalConversationQueryKey();

const CONVERSATION_PAGES: ReadonlySet<string> = new Set(
	[
		listConversationEntriesInfiniteQueryKey({ path: { workspaceSlug: "" } }),
		listPersonalConversationEntriesInfiniteQueryKey(),
		getConversationThreadInfiniteQueryKey({ path: { workspaceSlug: "", entryId: "" } }),
	].map((key) => queryOperationId(key) ?? ""),
);

const CONVERSATION_READS: ReadonlySet<string> = new Set([
	...[
		getConversationQueryKey({ path: { workspaceSlug: "" } }),
		getPersonalConversationQueryKey(),
	].map((key) => queryOperationId(key) ?? ""),
	...CONVERSATION_PAGES,
]);

/**
 * Reads the conversation's state and every loaded page of it and its threads again. The query that is landing now
 * is read again once its fetch lands: its other pages, cached or read earlier in the same fetch, can
 * be from the older scope. A page still on its first read holds nothing yet, and its own answer is
 * checked when it lands.
 */
async function rereadScope(queryClient: QueryClient, place: ConversationPlace, landing: string) {
	const isPage = isPlaceRead(place, CONVERSATION_PAGES);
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
	const isRead = isPlaceRead(place, CONVERSATION_READS);
	await queryClient.invalidateQueries({
		predicate: (query) =>
			isRead(query) && query.queryHash !== landing && query.state.data !== undefined,
	});
}

/** Reads the whole conversation again: its state, its pages and every loaded thread. */
export async function rereadConversation(queryClient: QueryClient, place: ConversationPlace) {
	await queryClient.invalidateQueries({ predicate: isPlaceRead(place, CONVERSATION_READS) });
}

/**
 * The reader can no longer read the conversation: everything it showed leaves the cache, and its
 * reads run again, so the page shows why instead of the withdrawn words.
 */
export async function forgetConversation(queryClient: QueryClient, place: ConversationPlace) {
	await queryClient.resetQueries({ predicate: isPlaceRead(place, CONVERSATION_READS) });
}

/** Per workspace, the last write still in flight: a reread, or a write queued behind one. */
const pendingWrites = new WeakMap<QueryClient, Map<string, Promise<void>>>();

function queueOf(queryClient: QueryClient): Map<string, Promise<void>> {
	let byPlace = pendingWrites.get(queryClient);
	if (byPlace === undefined) {
		byPlace = new Map();
		pendingWrites.set(queryClient, byPlace);
	}
	return byPlace;
}

function hold(byPlace: Map<string, Promise<void>>, place: ConversationPlace, write: Promise<void>) {
	const current: Promise<void> = write.finally(() => {
		if (byPlace.get(placeId(place)) === current) {
			byPlace.delete(placeId(place));
		}
	});
	byPlace.set(placeId(place), current);
}

/** Per query, the read in flight that holds its workspace's writes, released once its response is in the cache. */
const readsInFlight = new WeakMap<QueryClient, Map<string, () => void>>();

function readsOf(queryClient: QueryClient): Map<string, () => void> {
	const known = readsInFlight.get(queryClient);
	if (known !== undefined) {
		return known;
	}
	const byQuery = new Map<string, () => void>();
	readsInFlight.set(queryClient, byQuery);
	// TanStack Query writes a response to the cache after the query function returns, so the read
	// lands when its query stops fetching: success, error, cancel, or removal.
	queryClient.getQueryCache().subscribe(({ type, query }) => {
		const release = byQuery.get(query.queryHash);
		if (release !== undefined && (type === "removed" || query.state.fetchStatus !== "fetching")) {
			byQuery.delete(query.queryHash);
			release();
		}
	});
	return byQuery;
}

/**
 * Every read of the conversation — the first load, a refetch on focus, mount or interval, a reread,
 * an older page — holds its workspace's writes until its response is in the cache, as a reread
 * does. A live event that arrives meanwhile then patches what the response wrote instead of being
 * overwritten by a response older than it.
 */
function orderedRead<Context extends { client: QueryClient; queryKey: QueryKey }, Data>(
	place: ConversationPlace,
	read: ((context: Context) => Data | Promise<Data>) | undefined | symbol,
): (context: Context) => Promise<Data> {
	return async (context) => {
		if (typeof read !== "function") {
			throw new TypeError("The generated read has no query function");
		}
		const byQuery = readsOf(context.client);
		const hash = hashKey(context.queryKey);
		// An infinite query reads each loaded page in one fetch; the first page's call holds it.
		if (!byQuery.has(hash)) {
			// oxlint-disable-next-line promise/avoid-new -- the read lands on a cache event, which no promise TanStack Query exposes follows.
			const landed = new Promise<void>((resolve) => {
				byQuery.set(hash, resolve);
			});
			const byPlace = queueOf(context.client);
			const previous = byPlace.get(placeId(place));
			hold(
				byPlace,
				place,
				previous === undefined
					? landed
					: previous.then(
							async () => landed,
							async () => landed,
						),
			);
		}
		return read(context);
	};
}

/**
 * Writes to one workspace's conversation run in the order they arrive: a snapshot, a live event,
 * the answer to the developer's own write. A reread's response can be older than a write that
 * arrives while it is in flight, so a write waits for every reread before it and then patches what
 * that reread wrote. With nothing in flight, it runs at once. A failed step does not hold the ones
 * after it.
 */
export function inOrder(queryClient: QueryClient, place: ConversationPlace, write: () => void) {
	const byPlace = queueOf(queryClient);
	const previous = byPlace.get(placeId(place));
	if (previous === undefined) {
		write();
		return;
	}
	hold(byPlace, place, previous.then(write, write));
}

/** As {@link inOrder}, for a write that starts a reread: the writes after it wait until it lands. */
export function rereadInOrder(
	queryClient: QueryClient,
	place: ConversationPlace,
	reread: () => Promise<void>,
) {
	const byPlace = queueOf(queryClient);
	const previous = byPlace.get(placeId(place));
	hold(byPlace, place, previous === undefined ? reread() : previous.then(reread, reread));
}

type Pages<P extends { content: ConversationEntry[] }> = InfiniteData<P>;

/** Patches a thread's pages; the person's own place has none to patch. */
function setThreadPages(
	queryClient: QueryClient,
	place: ConversationPlace,
	parentEntryId: string,
	update: (
		data: Pages<ConversationThreadPage> | undefined,
	) => Pages<ConversationThreadPage> | undefined,
) {
	const key = threadKey(place, parentEntryId);
	if (key !== undefined) {
		queryClient.setQueryData<Pages<ConversationThreadPage>>(key, update);
	}
}

function newestSeq(pages: { content: ConversationEntry[] }[]): number | undefined {
	return pages[0]?.content.at(-1)?.seq;
}

/**
 * A copy of a message that arrives late, such as a send's answer, never brings back words the
 * developer deleted and never reopens its ended turn.
 */
function laterCopy(stored: ConversationEntry, incoming: ConversationEntry): ConversationEntry {
	if (stored.deleted && !incoming.deleted) {
		return stored;
	}
	if (!isEnded(stored.turnStatus) || isEnded(incoming.turnStatus)) {
		return incoming;
	}
	const { turnError: _late, ...copy } = incoming;
	return {
		...copy,
		turnStatus: stored.turnStatus,
		...(stored.turnError === undefined ? {} : { turnError: stored.turnError }),
	};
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
	if (isRemovedEntry(reply)) {
		return summary && { ...summary, replyCount: Math.max(0, summary.replyCount - 1) };
	}
	if (summary === undefined) {
		return {
			conversationId: reply.conversationId,
			parentEntryId: reply.parentEntryId,
			replyCount: 1,
			lastReplyAt: reply.createdAt,
			latestSeq: reply.seq,
		};
	}
	if (reply.seq <= summary.latestSeq) {
		return summary;
	}
	return {
		...summary,
		replyCount: summary.replyCount + 1,
		lastReplyAt: reply.createdAt,
		latestSeq: reply.seq,
	};
}

/**
 * A message's thread summary shows on the message in the main pages and above its open thread. This
 * is its one writer, so both places show the same count.
 */
function patchThreadSummary(
	queryClient: QueryClient,
	place: ConversationPlace,
	parentEntryId: string,
	update: (summary: ConversationThreadSummary | undefined) => ConversationThreadSummary | undefined,
) {
	const patch = (parent: ConversationEntry): ConversationEntry => ({
		...parent,
		thread: update(parent.thread),
	});
	queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
		entriesKey(place),
		(data) => data && patchEntry(data, parentEntryId, patch),
	);
	setThreadPages(
		queryClient,
		place,
		parentEntryId,
		(data) =>
			data && {
				...data,
				pages: data.pages.map((page) => ({ ...page, parent: patch(page.parent) })),
			},
	);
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

/** The server's read marker, from a snapshot, a `read` event or a read request's answer: it only moves forward. */
export function applyRead(queryClient: QueryClient, place: ConversationPlace, at: Date) {
	queryClient.setQueryData<Conversation>(
		conversationKey(place),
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
function applyAnswer(queryClient: QueryClient, place: ConversationPlace, entry: ConversationEntry) {
	if (entry.kind !== "ANSWER" || entry.deleted) {
		return;
	}
	queryClient.setQueryData<Conversation>(
		conversationKey(place),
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
	place: ConversationPlace,
	entry: ConversationEntry,
) {
	applyAnswer(queryClient, place, entry);
	const { parentEntryId } = entry;
	if (parentEntryId === undefined) {
		queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
			entriesKey(place),
			(data) => data && upsertEntry(data, entry),
		);
		// The message may head an open thread, which shows it too.
		setThreadPages(
			queryClient,
			place,
			entry.id,
			(data) =>
				data && {
					...data,
					pages: data.pages.map((page) => ({ ...page, parent: laterCopy(page.parent, entry) })),
				},
		);
		return;
	}
	const reply = { ...entry, parentEntryId };
	setThreadPages(queryClient, place, parentEntryId, (data) => data && upsertEntry(data, entry));
	patchThreadSummary(queryClient, place, parentEntryId, (summary) => summaryAfter(summary, reply));
}

/** Patches one message wherever it is shown, before the server has answered the write. */
export function patchShownEntry(
	queryClient: QueryClient,
	place: ConversationPlace,
	entry: Pick<ConversationEntry, "id" | "parentEntryId">,
	patch: (entry: ConversationEntry) => ConversationEntry,
) {
	if (entry.parentEntryId === undefined) {
		queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
			entriesKey(place),
			(data) => data && patchEntry(data, entry.id, patch),
		);
		// The message may head an open thread, which shows it too.
		setThreadPages(
			queryClient,
			place,
			entry.id,
			(data) =>
				data && {
					...data,
					pages: data.pages.map((page) => ({ ...page, parent: patch(page.parent) })),
				},
		);
		return;
	}
	setThreadPages(
		queryClient,
		place,
		entry.parentEntryId,
		(data) => data && patchEntry(data, entry.id, patch),
	);
}

/**
 * The server's answer to a vote. It carries the whole message as the vote saw it, but only the vote
 * is news: words edited or deleted since stay, and a message no longer shown is not shown again.
 */
export function applyVote(
	queryClient: QueryClient,
	place: ConversationPlace,
	voted: ConversationEntry,
) {
	patchShownEntry(queryClient, place, voted, (shown) => ({ ...shown, vote: voted.vote }));
}

/** The pages of one scope: the main conversation, or one thread. */
const scopeKey = (place: ConversationPlace, parentEntryId: string | undefined) =>
	parentEntryId === undefined ? entriesKey(place) : threadKey(place, parentEntryId);

/** Stops a read of a scope's pages in flight, so it cannot overwrite a patch made before the server answers. */
export async function cancelScope(
	queryClient: QueryClient,
	place: ConversationPlace,
	parentEntryId: string | undefined,
) {
	const queryKey = scopeKey(place, parentEntryId);
	if (queryKey !== undefined) {
		await queryClient.cancelQueries({ queryKey });
	}
}

const isEnded = (status: ConversationTurn["status"] | undefined) =>
	status === "DONE" || status === "FAILED" || status === "STOPPED";

/**
 * Where a turn's state falls in its life: by attempt, and within one attempt RUNNING before QUEUED
 * (a lost lease queues it again) and an end last. A turn that ended stays ended.
 */
function turnOrder(turn: Pick<ConversationTurn, "attempt" | "status">): number {
	if (isEnded(turn.status)) {
		return Infinity;
	}
	return turn.attempt * 2 + (turn.status === "QUEUED" ? 1 : 0);
}

function withActiveTurn(turns: ConversationTurn[], turn: ConversationTurn): ConversationTurn[] {
	const others = turns.filter(({ id }) => id !== turn.id);
	if (turn.status !== "QUEUED" && turn.status !== "RUNNING") {
		return others;
	}
	return [...others, turn].sort((a, b) => a.createdAt.getTime() - b.createdAt.getTime());
}

/** The question a turn answers carries how the turn ended, so a stopped or failed turn reads the same after a reload. */
function withTurnOutcome(entry: ConversationEntry, turn: ConversationTurn): ConversationEntry {
	if (entry.kind !== "USER" || entry.turnId !== turn.id) {
		return entry;
	}
	const { turnError: _previousError, ...question } = entry;
	return {
		...question,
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
	place: ConversationPlace,
	turn: ConversationTurn,
): { active?: ConversationTurn; order?: number } {
	const active = queryClient
		.getQueryData<Conversation>(conversationKey(place))
		?.activeTurns.find(({ id }) => id === turn.id);
	if (active !== undefined) {
		return { active, order: turnOrder(active) };
	}
	const scope = scopeKey(place, turn.parentEntryId);
	const question = (
		scope &&
		queryClient.getQueryData<Pages<CursorPageDtoConversationEntry | ConversationThreadPage>>(scope)
	)?.pages
		.flatMap(({ content }) => content)
		.find((entry) => entry.kind === "USER" && entry.turnId === turn.id);
	return isEnded(question?.turnStatus) ? { order: Infinity } : {};
}

/**
 * The newest scope each place's conversation was seen in. A page or an event can show it before
 * the conversation's state is read, or while that read failed; inventing a state to hold it would hide
 * that failure.
 */
const seenEpochs = new WeakMap<QueryClient, Map<string, number>>();

function currentEpoch(queryClient: QueryClient, place: ConversationPlace): number {
	return Math.max(
		queryClient.getQueryData<Conversation>(conversationKey(place))?.scopeEpoch ?? 0,
		seenEpochs.get(queryClient)?.get(placeId(place)) ?? 0,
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
	place: ConversationPlace,
	epoch: number,
): boolean {
	if (epoch <= currentEpoch(queryClient, place)) {
		return false;
	}
	const seen = seenEpochs.get(queryClient) ?? new Map<string, number>();
	seenEpochs.set(queryClient, seen.set(placeId(place), epoch));
	const isPage = isPlaceRead(place, CONVERSATION_PAGES);
	// A read in flight, such as a loader's before its screen mounts, is checked when it lands.
	queryClient.removeQueries({
		type: "inactive",
		predicate: (query) => isPage(query) && query.state.fetchStatus !== "fetching",
	});
	queryClient.setQueryData<Conversation>(
		conversationKey(place),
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
	place: ConversationPlace,
	turn: ConversationTurn,
): boolean {
	if (turn.scopeEpoch < currentEpoch(queryClient, place)) {
		return true;
	}
	const { order } = cachedTurn(queryClient, place, turn);
	return order !== undefined && turnOrder(turn) < order;
}

export function applyTurn(
	queryClient: QueryClient,
	place: ConversationPlace,
	turn: ConversationTurn,
) {
	if (isStale(queryClient, place, turn)) {
		return;
	}
	observeScopeEpoch(queryClient, place, turn.scopeEpoch);
	if (turn.parentEntryId === undefined) {
		queryClient.setQueryData<Pages<CursorPageDtoConversationEntry>>(
			entriesKey(place),
			(data) => data && patchQuestion(data, turn),
		);
	} else {
		setThreadPages(
			queryClient,
			place,
			turn.parentEntryId,
			(data) => data && patchQuestion(data, turn),
		);
	}
	queryClient.setQueryData<Conversation>(
		conversationKey(place),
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
	place: ConversationPlace,
	{ question, turn }: { question: ConversationEntry; turn: ConversationTurn },
) {
	if (turn.scopeEpoch < currentEpoch(queryClient, place)) {
		return;
	}
	if (isStale(queryClient, place, turn)) {
		const { active } = cachedTurn(queryClient, place, turn);
		applyEntry(queryClient, place, active ? withTurnOutcome(question, active) : question);
		return;
	}
	applyEntry(queryClient, place, question);
	applyTurn(queryClient, place, turn);
}

/**
 * A snapshot arrives on every (re)connect. An edit, a deletion or a turn's end can happen while the
 * stream is down without moving `latestSeq`, so every loaded page of the conversation and of its
 * threads is read again. Settles once the pages in view are read.
 */
export async function applySnapshot(
	queryClient: QueryClient,
	place: ConversationPlace,
	snapshot: Conversation,
): Promise<void> {
	if (snapshot.scopeEpoch < currentEpoch(queryClient, place)) {
		return;
	}
	queryClient.setQueryData<Conversation>(conversationKey(place), snapshot);
	// Patch before invalidating: a later `setQueryData` would mark the invalidated pages fresh again.
	for (const summary of snapshot.threads) {
		patchThreadSummary(queryClient, place, summary.parentEntryId, () => summary);
	}
	await queryClient.invalidateQueries({ predicate: isPlaceRead(place, CONVERSATION_PAGES) });
}
