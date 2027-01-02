import {
	focusManager,
	type InfiniteData,
	InfiniteQueryObserver,
	QueryObserver,
	QueryClient,
} from "@tanstack/react-query";
import { http, HttpResponse } from "msw";
import { assert, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import {
	getConversationQueryKey,
	getConversationThreadInfiniteQueryKey,
	listConversationEntriesInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	Conversation,
	ConversationEntry,
	CursorPageDtoConversationEntry,
	ConversationTurn,
} from "@/api/types.gen";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { scopeEpochHeader } from "@/test/conversation-server";

import {
	applyEntry,
	applySnapshot,
	applySubmission,
	applyTurn,
	applyVote,
	entriesOf,
	conversationEntriesOptions,
	conversationOptions,
	conversationThreadOptions,
	type ConversationThreadPage,
	observeScopeEpoch,
	patchShownEntry,
} from "./conversation-cache";
import { conversationPath } from "./conversation-path";

const SLUG = "acme";
const MAIN = "c0000000-0000-4000-8000-000000000000";
const PARENT = "e0000000-0000-4000-8000-000000000001";

const entriesKey = listConversationEntriesInfiniteQueryKey({ path: conversationPath(SLUG) });
const threadKey = getConversationThreadInfiniteQueryKey({
	path: { workspaceSlug: SLUG, entryId: PARENT },
});
const conversationKey = getConversationQueryKey({ path: conversationPath(SLUG) });

function entry(seq: number, fields: Partial<ConversationEntry> = {}): ConversationEntry {
	return {
		id: `e0000000-0000-4000-8000-${String(seq).padStart(12, "0")}`,
		conversationId: MAIN,
		position: seq,
		seq,
		kind: "ANSWER",
		surface: "APP",
		text: `Message ${seq}`,
		createdAt: new Date(Date.UTC(2026, 9, 9, 9, seq)),
		deleted: false,
		links: [],
		...fields,
	};
}

function reply(seq: number, fields: Partial<ConversationEntry> = {}): ConversationEntry {
	return entry(seq, {
		id: `f0000000-0000-4000-8000-${String(seq).padStart(12, "0")}`,
		conversationId: "c0000000-0000-4000-8000-000000000001",
		parentEntryId: PARENT,
		...fields,
	});
}

function turn(
	status: ConversationTurn["status"],
	fields: Partial<ConversationTurn> = {},
): ConversationTurn {
	return {
		id: "a0000000-0000-4000-8000-000000000001",
		conversationId: MAIN,
		requestId: "b0000000-0000-4000-8000-000000000001",
		status,
		attempt: status === "QUEUED" ? 0 : 1,
		maxAttempts: 2,
		position: 2,
		scopeEpoch: 0,
		surface: "APP",
		createdAt: new Date(Date.UTC(2026, 9, 9, 9, 0)),
		...fields,
	};
}

/** The loaded pages, newest first, as the infinite query caches them. */
function pages<P>(...loaded: P[]): InfiniteData<P> {
	return { pages: loaded, pageParams: loaded.map(() => ({})) };
}

let queryClient: QueryClient;

function mainEntries(): ConversationEntry[] {
	return entriesOf(
		queryClient.getQueryData<InfiniteData<CursorPageDtoConversationEntry>>(entriesKey)?.pages ?? [],
	);
}

function threadSeqs(): number[] {
	const thread = queryClient.getQueryData<InfiniteData<ConversationThreadPage>>(threadKey);
	return entriesOf(thread?.pages ?? []).map(({ seq }) => seq);
}

function mainSeqs(): number[] {
	return mainEntries().map(({ seq }) => seq);
}

function conversation(fields: Partial<Conversation> = {}) {
	queryClient.setQueryData<Conversation>(conversationKey, {
		id: MAIN,
		latestSeq: 3,
		position: 0,
		scopeEpoch: 0,
		activeTurns: [],
		threads: [],
		...fields,
	});
}

const invalidated = (queryKey: readonly unknown[]) =>
	queryClient.getQueryState(queryKey)?.isInvalidated === true;

beforeEach(() => {
	queryClient = new QueryClient();
});

describe("applyEntry", () => {
	it("keeps a date line out of the unread marker", () => {
		conversation();
		applyEntry(queryClient, SLUG, entry(1, { surface: "SYSTEM" }));
		expect(queryClient.getQueryData<Conversation>(conversationKey)?.lastAnswerAt).toBeUndefined();
		// The first part of the recap has no receipt. Both parts still count as answers.
		for (const seq of [2, 3]) {
			const answer = entry(seq, { surface: "SYSTEM", turnId: "recap" });
			applyEntry(queryClient, SLUG, answer);
			expect(queryClient.getQueryData<Conversation>(conversationKey)?.lastAnswerAt).toStrictEqual(
				answer.createdAt,
			);
		}
	});
	it("puts a message that arrives out of order where its seq belongs", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [entry(1), entry(3)] }),
		);

		applyEntry(queryClient, SLUG, entry(2));

		expect(mainSeqs()).toStrictEqual([1, 2, 3]);
	});

	it("replaces a message it already holds instead of adding it twice", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [entry(1), entry(2)] }),
		);

		applyEntry(queryClient, SLUG, entry(2, { text: "Edited in Slack" }));

		expect(mainEntries().map(({ text }) => text)).toStrictEqual(["Message 1", "Edited in Slack"]);
	});

	it("leaves a message older than every loaded page for the read that reaches it", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [entry(5), entry(6)], nextCursor: "5" }),
		);

		applyEntry(queryClient, SLUG, entry(2));

		expect(mainSeqs()).toStrictEqual([5, 6]);
	});

	it("adds a new message to the newest page when older pages are loaded", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>(
				{ content: [entry(3), entry(4)], nextCursor: "3" },
				{ content: [entry(1), entry(2)] },
			),
		);

		applyEntry(queryClient, SLUG, entry(5));
		applyEntry(queryClient, SLUG, entry(2, { text: "Edited in Slack" }));

		const loaded =
			queryClient.getQueryData<InfiniteData<CursorPageDtoConversationEntry>>(entriesKey)?.pages;
		expect(loaded?.map(({ content }) => content.map(({ seq }) => seq))).toStrictEqual([
			[3, 4, 5],
			[1, 2],
		]);
		expect(mainEntries().map(({ text }) => text)).toStrictEqual([
			"Message 1",
			"Edited in Slack",
			"Message 3",
			"Message 4",
			"Message 5",
		]);
	});

	it("puts a late message into the older page whose range holds it", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>(
				{ content: [entry(5), entry(6)], nextCursor: "5" },
				{ content: [entry(1), entry(3)] },
			),
		);

		applyEntry(queryClient, SLUG, entry(4));

		const loaded =
			queryClient.getQueryData<InfiniteData<CursorPageDtoConversationEntry>>(entriesKey)?.pages;
		expect(loaded?.map(({ content }) => content.map(({ seq }) => seq))).toStrictEqual([
			[5, 6],
			[1, 3, 4],
		]);
	});

	it("removes Hephaestus's deleted message and keeps the developer's as a placeholder", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [entry(1, { kind: "USER" }), entry(2)] }),
		);

		applyEntry(queryClient, SLUG, entry(2, { deleted: true, text: "", position: 4 }));
		applyEntry(queryClient, SLUG, entry(2, { position: 3 }));
		applyEntry(queryClient, SLUG, entry(1, { kind: "USER", deleted: true, text: "" }));

		const shown =
			queryClient.getQueryData<InfiniteData<CursorPageDtoConversationEntry>>(entriesKey)?.pages[0];
		expect(shown?.content.map(({ seq, deleted }) => ({ seq, deleted }))).toStrictEqual([
			{ seq: 1, deleted: true },
		]);
	});

	it("counts a reply once when the send's answer and the live event both bring it", () => {
		const parent = entry(1, { id: PARENT });
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [parent] }),
		);
		queryClient.setQueryData(threadKey, pages<ConversationThreadPage>({ parent, content: [] }));

		applyEntry(queryClient, SLUG, reply(1));
		applyEntry(queryClient, SLUG, reply(1));

		const summary =
			queryClient.getQueryData<InfiniteData<CursorPageDtoConversationEntry>>(entriesKey)?.pages[0]
				?.content[0]?.thread;
		expect(summary).toMatchObject({ replyCount: 1, latestSeq: 1 });
		expect(
			queryClient.getQueryData<InfiniteData<ConversationThreadPage>>(threadKey)?.pages[0]?.content,
		).toHaveLength(1);
	});
});

describe("patchShownEntry", () => {
	it("patches a top-level message in the main pages and above its open thread", () => {
		const parent = entry(1, { id: PARENT });
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [parent] }),
		);
		queryClient.setQueryData(
			threadKey,
			pages<ConversationThreadPage>({ parent, content: [reply(1)] }),
		);

		patchShownEntry(queryClient, SLUG, parent, (shown) => ({ ...shown, vote: "HELPFUL" }));

		expect(mainEntries()[0]?.vote).toBe("HELPFUL");
		expect(
			queryClient.getQueryData<InfiniteData<ConversationThreadPage>>(threadKey)?.pages[0]?.parent
				.vote,
		).toBe("HELPFUL");
	});
});

describe("applySnapshot", () => {
	it("reads every loaded page again, though an edit while the stream was down moved no seq", async () => {
		const parent = entry(1, { id: PARENT });
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [parent, entry(2)] }),
		);
		queryClient.setQueryData(
			threadKey,
			pages<ConversationThreadPage>({ parent, content: [reply(1)] }),
		);
		conversation({ latestSeq: 2 });

		await applySnapshot(queryClient, SLUG, {
			id: MAIN,
			latestSeq: 2,
			position: 0,
			scopeEpoch: 0,
			activeTurns: [],
			threads: [],
		});

		expect(invalidated(entriesKey)).toBe(true);
		expect(invalidated(threadKey)).toBe(true);
	});

	it("reads an open thread again and shows the snapshot's reply count at once", async () => {
		const parent = entry(1, { id: PARENT });
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [parent] }),
		);
		queryClient.setQueryData(
			threadKey,
			pages<ConversationThreadPage>({ parent, content: [reply(1)] }),
		);
		const summary = {
			conversationId: "c0000000-0000-4000-8000-000000000001",
			parentEntryId: PARENT,
			replyCount: 2,
			latestSeq: 2,
			position: 0,
		};

		await applySnapshot(queryClient, SLUG, {
			id: MAIN,
			latestSeq: 1,
			position: 0,
			scopeEpoch: 0,
			activeTurns: [],
			threads: [summary],
		});

		expect(invalidated(threadKey)).toBe(true);
		expect(
			queryClient.getQueryData<InfiniteData<CursorPageDtoConversationEntry>>(entriesKey)?.pages[0]
				?.content[0]?.thread,
		).toStrictEqual(summary);
		expect(
			queryClient.getQueryData<InfiniteData<ConversationThreadPage>>(threadKey)?.pages[0]?.parent
				.thread,
		).toStrictEqual(summary);
	});
});

describe("applyTurn", () => {
	beforeEach(() => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({
				content: [entry(1, { kind: "USER", turnId: "a0000000-0000-4000-8000-000000000001" })],
			}),
		);
	});

	it("marks a failed turn's question failed and takes the turn off the running ones", () => {
		conversation({ activeTurns: [turn("RUNNING")] });

		applyTurn(
			queryClient,
			SLUG,
			turn("FAILED", { position: 4, error: "Hephaestus took too long to answer." }),
		);

		expect(queryClient.getQueryData<Conversation>(conversationKey)?.activeTurns).toStrictEqual([]);
		const question =
			queryClient.getQueryData<InfiniteData<CursorPageDtoConversationEntry>>(entriesKey)?.pages[0]
				?.content[0];
		expect(question).toMatchObject({
			turnStatus: "FAILED",
			turnError: "Hephaestus took too long to answer.",
		});
	});

	it("takes a turn whose status this build does not know off the running ones", () => {
		conversation({ activeTurns: [turn("RUNNING")] });

		applyTurn(queryClient, SLUG, turn("PAUSED"));

		expect(queryClient.getQueryData<Conversation>(conversationKey)?.activeTurns).toStrictEqual([]);
	});

	it("moves a queued turn to running", () => {
		conversation({ activeTurns: [turn("QUEUED")] });

		applyTurn(queryClient, SLUG, turn("RUNNING"));

		expect(
			queryClient
				.getQueryData<Conversation>(conversationKey)
				?.activeTurns.map(({ status }) => status),
		).toStrictEqual(["RUNNING"]);
	});

	it("never moves an ended turn back when the send's answer arrives after the stream reported the end", () => {
		const question = entry(1, { kind: "USER", turnId: turn("QUEUED").id, turnStatus: "QUEUED" });
		conversation({ activeTurns: [] });

		applyTurn(
			queryClient,
			SLUG,
			turn("FAILED", { position: 4, error: "Hephaestus took too long to answer." }),
		);
		applySubmission(queryClient, SLUG, { question, turn: turn("QUEUED") });

		expect(queryClient.getQueryData<Conversation>(conversationKey)?.activeTurns).toStrictEqual([]);
		expect(mainEntries()[0]).toMatchObject({
			turnStatus: "FAILED",
			turnError: "Hephaestus took too long to answer.",
		});
	});

	it("follows a lost lease: running, queued again for its retry, then running the retry", () => {
		conversation({ activeTurns: [] });
		const statuses = () =>
			queryClient
				.getQueryData<Conversation>(conversationKey)
				?.activeTurns.map(({ status, attempt }) => `${status} ${attempt}`);

		applyTurn(queryClient, SLUG, turn("RUNNING", { attempt: 1, position: 3 }));
		applyTurn(queryClient, SLUG, turn("QUEUED", { attempt: 1, position: 4 }));
		expect(statuses()).toStrictEqual(["QUEUED 1"]);
		expect(mainEntries()[0]?.turnStatus).toBe("QUEUED");

		applyTurn(queryClient, SLUG, turn("RUNNING", { attempt: 2, position: 5 }));
		expect(statuses()).toStrictEqual(["RUNNING 2"]);
	});

	it("drops a send's answer that arrives after the turn already started", () => {
		conversation({ activeTurns: [] });

		applyTurn(queryClient, SLUG, turn("RUNNING", { attempt: 1, position: 3 }));
		applyTurn(queryClient, SLUG, turn("QUEUED", { attempt: 0 }));

		expect(
			queryClient
				.getQueryData<Conversation>(conversationKey)
				?.activeTurns.map(({ status }) => status),
		).toStrictEqual(["RUNNING"]);
		expect(mainEntries()[0]?.turnStatus).toBe("RUNNING");
	});

	it("drops a send's answer that arrives after a snapshot showed the turn running", async () => {
		const turnId = turn("QUEUED").id;
		queryClient.setQueryData(entriesKey, pages<CursorPageDtoConversationEntry>({ content: [] }));
		conversation({ activeTurns: [] });
		await applySnapshot(queryClient, SLUG, {
			id: MAIN,
			latestSeq: 1,
			position: 0,
			scopeEpoch: 0,
			activeTurns: [turn("RUNNING", { attempt: 1, position: 3 })],
			threads: [],
		});

		applySubmission(queryClient, SLUG, {
			question: entry(1, { kind: "USER", turnId, turnStatus: "QUEUED" }),
			turn: turn("QUEUED", { attempt: 0 }),
		});

		expect(
			queryClient
				.getQueryData<Conversation>(conversationKey)
				?.activeTurns.map(({ status, attempt }) => `${status} ${attempt}`),
		).toStrictEqual(["RUNNING 1"]);
		expect(mainEntries().map(({ seq, turnStatus }) => ({ seq, turnStatus }))).toStrictEqual([
			{ seq: 1, turnStatus: "RUNNING" },
		]);
	});

	it("applies a send's answer that is current: the question and its queued turn", () => {
		const turnId = turn("QUEUED").id;
		queryClient.setQueryData(entriesKey, pages<CursorPageDtoConversationEntry>({ content: [] }));
		conversation({ activeTurns: [] });

		applySubmission(queryClient, SLUG, {
			question: entry(1, { kind: "USER", turnId, turnStatus: "QUEUED" }),
			turn: turn("QUEUED", { attempt: 0 }),
		});

		expect(
			queryClient
				.getQueryData<Conversation>(conversationKey)
				?.activeTurns.map(({ status }) => status),
		).toStrictEqual(["QUEUED"]);
		expect(mainEntries()[0]?.turnStatus).toBe("QUEUED");
	});

	it("keeps the end a reread showed when a late copy of the question arrives", () => {
		const turnId = turn("QUEUED").id;
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({
				content: [entry(1, { kind: "USER", turnId, position: 5, turnStatus: "STOPPED" })],
			}),
		);
		conversation({ activeTurns: [] });

		applyEntry(queryClient, SLUG, entry(1, { kind: "USER", turnId, turnStatus: "QUEUED" }));
		applyTurn(queryClient, SLUG, turn("QUEUED"));

		expect(mainEntries()[0]?.turnStatus).toBe("STOPPED");
		expect(queryClient.getQueryData<Conversation>(conversationKey)?.activeTurns).toStrictEqual([]);
	});
});

/**
 * Observes `options` as a mounted component would and refetches it as returning to the tab does.
 * Resolves once that refetch is in flight; `landed` once its response is in the cache.
 */
async function refetchOnFocus(
	observe: (client: QueryClient) => {
		subscribe: (listener: () => void) => () => void;
		getCurrentResult: () => { isSuccess: boolean; isRefetching: boolean; isFetching: boolean };
	},
) {
	queryClient.mount();
	onTestFinished(() => queryClient.unmount());
	const observer = observe(queryClient);
	onTestFinished(observer.subscribe(() => undefined));
	await vi.waitFor(() => expect(observer.getCurrentResult().isSuccess).toBe(true));
	focusManager.setFocused(false);
	focusManager.setFocused(true);
	onTestFinished(() => focusManager.setFocused(undefined));
	await vi.waitFor(() => expect(observer.getCurrentResult().isRefetching).toBe(true));
	return {
		landed: async () =>
			vi.waitFor(() => expect(observer.getCurrentResult().isFetching).toBe(false)),
	};
}

describe("a late answer to the developer's own write", () => {
	const turnId = turn("QUEUED").id;
	const deleted = entry(1, { kind: "USER", turnId, deleted: true, text: "" });
	const sent = entry(1, { kind: "USER", turnId, text: "Secret I deleted" });

	it("keeps a question deleted when the send's answer arrives after the deletion", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [deleted] }),
		);
		conversation({ activeTurns: [] });

		applySubmission(queryClient, SLUG, { question: sent, turn: turn("QUEUED") });

		expect(mainEntries()).toMatchObject([{ deleted: true, text: "" }]);
	});

	it("keeps a deleted question above its open thread when the send's answer arrives late", () => {
		const parent = { ...deleted, id: PARENT };
		queryClient.setQueryData(
			threadKey,
			pages<ConversationThreadPage>({ parent, content: [reply(1)] }),
		);

		applyEntry(queryClient, SLUG, { ...sent, id: PARENT });

		const thread = queryClient.getQueryData<InfiniteData<ConversationThreadPage>>(threadKey);
		expect(thread?.pages[0]?.parent).toMatchObject({ deleted: true, text: "" });
	});

	it("takes only the vote from a vote's answer, so words edited since stay", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({
				content: [entry(1, { text: "Edited in Slack since" })],
			}),
		);

		applyVote(queryClient, SLUG, entry(1, { text: "Written before the edit", vote: "HELPFUL" }));

		expect(mainEntries()).toMatchObject([{ text: "Edited in Slack since", vote: "HELPFUL" }]);
	});

	it("never shows again an answer of Hephaestus's that was deleted before the vote's answer arrived", () => {
		queryClient.setQueryData(
			entriesKey,
			pages<CursorPageDtoConversationEntry>({ content: [entry(1)] }),
		);

		applyVote(queryClient, SLUG, entry(2, { vote: "NOT_HELPFUL" }));

		expect(mainSeqs()).toStrictEqual([1]);
	});
});

const readThreadWithReply = () =>
	HttpResponse.json(
		{ parent: entry(1, { id: PARENT }), replies: { content: [reply(1)] } },
		{ headers: scopeEpochHeader(0) },
	);

describe("a read in flight", () => {
	const turnId = turn("RUNNING").id;

	it("keeps Hephaestus's answer that arrives live while a refetch on focus of the conversation is in flight", async () => {
		const question = entry(1, { kind: "USER", turnId, turnStatus: "RUNNING" });
		const response = deferred();
		// Both reads are from before Hephaestus answered: the question still runs, and no answer is stored.
		const read = () => HttpResponse.json({ content: [question] }, { headers: scopeEpochHeader(0) });
		server.use(
			http.get(
				"*/workspaces/acme/mentoring/conversations/:conversation/entries",
				async () => {
					await response.promise;
					return read();
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", () =>
				HttpResponse.json(
					{ content: [question, entry(2, { kind: "ANSWER", turnId })] },
					{ headers: scopeEpochHeader(0, 2) },
				),
			),
		);
		server.use(
			http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", read, {
				once: true,
			}),
		);
		const refetch = await refetchOnFocus(
			(client) =>
				new InfiniteQueryObserver(client, { ...conversationEntriesOptions(SLUG), staleTime: 0 }),
		);

		applyEntry(queryClient, SLUG, entry(2, { kind: "ANSWER", turnId }));
		expect(mainSeqs()).toStrictEqual([1, 2]);
		response.resolve();
		await refetch.landed();

		// The stale read cannot replace the live answer.
		await vi.waitFor(() => expect(mainSeqs()).toStrictEqual([1, 2]));
	});

	it("keeps a reply that arrives live while a refetch on focus of the thread is in flight", async () => {
		const response = deferred();
		server.use(
			http.get(
				"*/workspaces/acme/mentoring/entries/:entryId/thread",
				async () => {
					await response.promise;
					return readThreadWithReply();
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/mentoring/entries/:entryId/thread", () =>
				HttpResponse.json(
					{ parent: entry(1, { id: PARENT }), replies: { content: [reply(1), reply(2)] } },
					{ headers: scopeEpochHeader(0, 2) },
				),
			),
		);
		server.use(
			http.get("*/workspaces/acme/mentoring/entries/:entryId/thread", readThreadWithReply, {
				once: true,
			}),
		);
		const refetch = await refetchOnFocus(
			(client) =>
				new InfiniteQueryObserver(client, {
					...conversationThreadOptions(SLUG, PARENT),
					staleTime: 0,
				}),
		);

		applyEntry(queryClient, SLUG, reply(2));
		expect(threadSeqs()).toStrictEqual([1, 2]);
		response.resolve();
		await refetch.landed();

		await vi.waitFor(() => expect(threadSeqs()).toStrictEqual([1, 2]));
	});
});

describe("conversation removal", () => {
	it("evicts partials and rejects an old turn and reconnect snapshot after the scope advances", async () => {
		const stale = turn("RUNNING", {
			attempt: 1,
			scopeEpoch: 0,
			partial: { activity: "THINKING", stage: "Thinking", text: "Removed words" },
		});
		const snapshot: Conversation = {
			id: MAIN,
			latestSeq: 3,
			position: 0,
			scopeEpoch: 0,
			activeTurns: [stale],
			threads: [],
		};
		await applySnapshot(queryClient, SLUG, snapshot);

		observeScopeEpoch(queryClient, SLUG, 1);
		expect(
			queryClient.getQueryData<Conversation>(conversationKey)?.activeTurns[0]?.partial,
		).toBeUndefined();

		await applySnapshot(queryClient, SLUG, { ...snapshot, scopeEpoch: 1, activeTurns: [] });
		applyTurn(queryClient, SLUG, stale);
		await applySnapshot(queryClient, SLUG, snapshot);

		expect(queryClient.getQueryData<Conversation>(conversationKey)).toMatchObject({
			scopeEpoch: 1,
			activeTurns: [],
		});

		// The epoch also fences an older response when a stream started before the first read landed,
		// without inventing a state for it.
		queryClient.removeQueries({ queryKey: conversationKey });
		observeScopeEpoch(queryClient, SLUG, 1);
		expect(queryClient.getQueryData(conversationKey)).toBeUndefined();
		await applySnapshot(queryClient, SLUG, snapshot);
		expect(queryClient.getQueryData(conversationKey)).toBeUndefined();
	});
});

/** Serves the main pages: each read answers with the next of `answers`, the last one repeated. */
function serveEntries(
	...answers: { epoch: number; content: ConversationEntry[]; wait?: Promise<void> }[]
) {
	const reads: number[] = [];
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", async () => {
			const answer = answers[Math.min(reads.length, answers.length - 1)];
			assert(answer !== undefined);
			reads.push(answer.epoch);
			await answer.wait;
			return HttpResponse.json(
				{ content: answer.content },
				{ headers: scopeEpochHeader(answer.epoch) },
			);
		}),
	);
	return reads;
}

/**
 * Serves two main pages: the newest (messages 3 and 4) and an older one (1 and 2). In scope 1, a
 * removal has withdrawn message 4.
 */
function pagedEntries() {
	const state = { epoch: 0, advanceBeforeOlderPage: false };
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", ({ request }) => {
			const older = new URL(request.url).searchParams.get("cursor") !== null;
			if (older && state.advanceBeforeOlderPage) {
				state.epoch = 1;
			}
			const content = older
				? [entry(1), entry(2)]
				: [entry(3), ...(state.epoch === 0 ? [entry(4, { kind: "USER" })] : [])];
			return HttpResponse.json(
				{ content, ...(older ? {} : { nextCursor: "older" }) },
				{ headers: scopeEpochHeader(state.epoch) },
			);
		}),
	);
	return state;
}

function observeEntries() {
	const observer = new InfiniteQueryObserver(queryClient, conversationEntriesOptions(SLUG));
	onTestFinished(observer.subscribe(() => undefined));
	return observer;
}

describe("a read from an older scope", () => {
	const withdrawn = entry(2, { kind: "USER", text: "Words a removal withdrew" });

	it("reads a page again when it lands after the scope advanced, so withdrawn words do not come back", async () => {
		const late = deferred();
		const reads = serveEntries(
			{ epoch: 0, content: [entry(1), withdrawn], wait: late.promise },
			{ epoch: 1, content: [entry(1)] },
		);
		const observer = observeEntries();
		await vi.waitFor(() => expect(reads).toStrictEqual([0]));

		expect(observeScopeEpoch(queryClient, SLUG, 1)).toBe(true);
		late.resolve();

		await vi.waitFor(() => expect(observer.getCurrentResult().isSuccess).toBe(true));
		expect(reads).toStrictEqual([0, 1]);
		expect(mainSeqs()).toStrictEqual([1]);
	});

	it("fails a read that keeps answering in an older scope", async () => {
		const reads = serveEntries({ epoch: 0, content: [entry(1), withdrawn] });
		conversation({ scopeEpoch: 1 });
		const observer = new InfiniteQueryObserver(queryClient, {
			...conversationEntriesOptions(SLUG),
			retry: false,
		});
		onTestFinished(observer.subscribe(() => undefined));

		await vi.waitFor(() => expect(observer.getCurrentResult().isError).toBe(true));
		expect(reads).toStrictEqual([0, 0, 0]);
		expect(mainEntries()).toStrictEqual([]);
	});

	it("reads the shown pages again when a read answers in a newer scope", async () => {
		const reads = serveEntries(
			{ epoch: 0, content: [entry(1), withdrawn] },
			{ epoch: 1, content: [entry(1)] },
		);
		const observer = observeEntries();
		await vi.waitFor(() => expect(observer.getCurrentResult().isSuccess).toBe(true));
		server.use(
			http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
				HttpResponse.json(
					{ id: MAIN, position: 0, latestSeq: 1, scopeEpoch: 1, activeTurns: [], threads: [] },
					{ headers: scopeEpochHeader(1) },
				),
			),
		);

		await queryClient.query(conversationOptions(SLUG));

		await vi.waitFor(() => expect(mainSeqs()).toStrictEqual([1]));
		expect(reads).toStrictEqual([0, 1]);
	});

	it("reads the shown newest page again when loading an older page shows a newer scope", async () => {
		const entries = pagedEntries();
		const observer = observeEntries();
		await vi.waitFor(() => expect(observer.getCurrentResult().isSuccess).toBe(true));
		expect(mainSeqs()).toStrictEqual([3, 4]);

		// Somewhere else, a removal withdraws message 4; then the developer loads older messages.
		entries.epoch = 1;
		await observer.fetchNextPage();

		await vi.waitFor(() => expect(mainSeqs()).toStrictEqual([1, 2, 3]));
	});

	it("reads the pages of a refetch again when a later page of it shows a newer scope", async () => {
		const entries = pagedEntries();
		const observer = observeEntries();
		await vi.waitFor(() => expect(observer.getCurrentResult().isSuccess).toBe(true));
		await observer.fetchNextPage();
		expect(mainSeqs()).toStrictEqual([1, 2, 3, 4]);

		// The refetch reads the newest page in the older scope; the removal lands before the older page.
		entries.advanceBeforeOlderPage = true;
		await observer.refetch();

		await vi.waitFor(() => expect(mainSeqs()).toStrictEqual([1, 2, 3]));
	});

	it("leaves a failed read of the conversation's state failed when a page shows a newer scope", async () => {
		server.use(
			http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
				HttpResponse.json({ status: 503 }, { status: 503 }),
			),
		);
		const state = new QueryObserver(queryClient, { ...conversationOptions(SLUG), retry: false });
		onTestFinished(state.subscribe(() => undefined));
		await vi.waitFor(() => expect(state.getCurrentResult().isError).toBe(true));
		serveEntries({ epoch: 2, content: [entry(1)] });

		await queryClient.infiniteQuery(conversationEntriesOptions(SLUG));

		expect(state.getCurrentResult().isError).toBe(true);
		expect(queryClient.getQueryData(conversationKey)).toBeUndefined();
		// The newer scope still fences what is older than it.
		expect(observeScopeEpoch(queryClient, SLUG, 2)).toBe(false);
	});

	it("reads the conversation's state again when a page shows a newer scope", async () => {
		const stateEpochs: number[] = [];
		server.use(
			http.get("*/workspaces/acme/mentoring/conversations/:conversation", () => {
				// The first read is of scope 0; a removal then advances it to 1.
				const epoch = Math.min(stateEpochs.length, 1);
				stateEpochs.push(epoch);
				return HttpResponse.json(
					{ id: MAIN, position: 0, latestSeq: 1, scopeEpoch: epoch, activeTurns: [], threads: [] },
					{ headers: scopeEpochHeader(epoch) },
				);
			}),
		);
		const state = new QueryObserver(queryClient, conversationOptions(SLUG));
		onTestFinished(state.subscribe(() => undefined));
		await vi.waitFor(() => expect(state.getCurrentResult().isSuccess).toBe(true));
		serveEntries({ epoch: 1, content: [entry(1)] });

		await queryClient.infiniteQuery(conversationEntriesOptions(SLUG));

		await vi.waitFor(() => expect(stateEpochs).toStrictEqual([0, 1]));
	});

	it("forgets a thread that no screen shows once the scope advances", () => {
		queryClient.setQueryData(
			threadKey,
			pages<ConversationThreadPage>({ parent: entry(1, { id: PARENT }), content: [reply(1)] }),
		);

		expect(observeScopeEpoch(queryClient, SLUG, 1)).toBe(true);
		expect(queryClient.getQueryData(threadKey)).toBeUndefined();
		// The same scope again changes nothing.
		expect(observeScopeEpoch(queryClient, SLUG, 1)).toBe(false);
	});

	it("fails a read that names no scope", async () => {
		server.use(
			http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", () =>
				HttpResponse.json({ content: [entry(1)] }),
			),
		);

		await expect(
			queryClient.infiniteQuery({ ...conversationEntriesOptions(SLUG), retry: false }),
		).rejects.toThrow(/X-Conversation-Scope-Epoch/u);
	});
});

it("keeps other conversations out of the main page and each other", () => {
	const first = conversationEntriesOptions(SLUG, "one");
	const second = conversationEntriesOptions(SLUG, "two");
	expect(first.queryKey).not.toStrictEqual(second.queryKey);
	expect(first.queryKey).not.toStrictEqual(conversationEntriesOptions(SLUG).queryKey);
	expect(conversationOptions(SLUG, "one").queryKey).not.toStrictEqual(
		conversationOptions(SLUG).queryKey,
	);
	expect(first.initialPageParam).toStrictEqual({
		path: { workspaceSlug: SLUG, conversationId: "one" },
	});
});

it("applies a live answer only in the open conversation and drops every partial answer on erasure", () => {
	const room = "c0000000-0000-4000-8000-000000000022";
	const activeTurns = [
		turn("RUNNING", { partial: { activity: "THINKING", stage: "Thinking", text: "private" } }),
	];
	conversation({ activeTurns });
	const state = conversationOptions(SLUG, room).queryKey;
	const items = conversationEntriesOptions(SLUG, room).queryKey;
	queryClient.setQueryData(state, {
		id: room,
		latestSeq: 0,
		position: 0,
		scopeEpoch: 0,
		activeTurns,
		threads: [],
	});
	queryClient.setQueryData(entriesKey, pages({ content: [entry(1)] }));
	queryClient.setQueryData(items, pages({ content: [] }));
	const answer = entry(2, { conversationId: room });
	applyEntry(queryClient, SLUG, answer, room);
	expect(mainSeqs()).toStrictEqual([1]);
	expect(queryClient.getQueryData(items)?.pages[0]?.content).toStrictEqual([answer]);
	expect(queryClient.getQueryData<Conversation>(conversationKey)?.lastAnswerAt).toBeUndefined();
	expect(queryClient.getQueryData(state)?.lastAnswerAt).toStrictEqual(answer.createdAt);
	observeScopeEpoch(queryClient, SLUG, 1);
	for (const key of [conversationKey, state]) {
		expect(queryClient.getQueryData<Conversation>(key)?.activeTurns[0]?.partial).toBeUndefined();
	}
});

it("keeps the latest edit and vote when the message sequence did not move", () => {
	conversation();
	queryClient.setQueryData(
		entriesKey,
		pages<CursorPageDtoConversationEntry>({ content: [entry(1)] }),
	);
	applyEntry(queryClient, SLUG, entry(1, { position: 5, text: "Edited" }));
	applyVote(queryClient, SLUG, entry(1, { position: 7, vote: "HELPFUL" }));
	applyEntry(queryClient, SLUG, entry(1, { position: 4, text: "Older" }));
	applyVote(queryClient, SLUG, entry(1, { position: 6, vote: "NOT_HELPFUL" }));
	expect(mainEntries()).toMatchObject([{ seq: 1, position: 7, text: "Edited", vote: "HELPFUL" }]);
});
it("reads edits on reconnect even when latestSeq is unchanged and rejects a late page", async () => {
	const original = entry(1);
	const latest = entry(1, { position: 5, text: "After reconnect", vote: "HELPFUL" });
	const read = () =>
		HttpResponse.json({ content: [original] }, { headers: scopeEpochHeader(0, 1) });
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", read, {
			once: true,
		}),
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", read, {
			once: true,
		}),
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", () =>
			HttpResponse.json({ content: [latest] }, { headers: scopeEpochHeader(0, 5) }),
		),
	);
	const observer = new InfiniteQueryObserver(queryClient, conversationEntriesOptions(SLUG));
	onTestFinished(observer.subscribe(() => undefined));
	await vi.waitFor(() => expect(mainEntries()).toMatchObject([{ text: original.text }]));
	const snapshot = {
		id: MAIN,
		position: 5,
		latestSeq: 1,
		activeTurns: [],
		threads: [],
		scopeEpoch: 0,
	};
	await applySnapshot(queryClient, SLUG, snapshot);
	await applySnapshot(queryClient, SLUG, {
		...snapshot,
		position: 3,
		activeTurns: [turn("RUNNING", { position: 3 })],
	});
	expect(mainEntries()).toMatchObject([{ text: "After reconnect", vote: "HELPFUL" }]);
	expect(queryClient.getQueryData<Conversation>(conversationKey)?.activeTurns).toStrictEqual([]);
});
it("does not roll back a partial answer within the same turn and attempt", () => {
	conversation();
	applyTurn(
		queryClient,
		SLUG,
		turn("RUNNING", {
			position: 8,
			partial: { text: "Two lines", activity: "WRITING", stage: "Writing" },
		}),
	);
	applyTurn(
		queryClient,
		SLUG,
		turn("RUNNING", {
			position: 6,
			partial: { text: "Two", activity: "WRITING", stage: "Writing" },
		}),
	);
	expect(
		queryClient.getQueryData<Conversation>(conversationKey)?.activeTurns[0]?.partial?.text,
	).toBe("Two lines");
});
it("rejects a page with no position", async () => {
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", () =>
			HttpResponse.json({ content: [] }, { headers: { "X-Conversation-Scope-Epoch": "0" } }),
		),
	);
	await expect(
		queryClient.infiniteQuery({ ...conversationEntriesOptions(SLUG), retry: false }),
	).rejects.toThrow(/position/u);
});

it("keeps the active edit when an older cursor page completes after it", async () => {
	const release = deferred();
	const waiting = deferred();
	const read = () =>
		HttpResponse.json(
			{ content: [entry(2)], nextCursor: "older" },
			{ headers: scopeEpochHeader(0, 2) },
		);
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", read, {
			once: true,
		}),
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", async () => {
			waiting.resolve();
			await release.promise;
			return HttpResponse.json({ content: [entry(1)] }, { headers: scopeEpochHeader(0, 2) });
		}),
	);
	const observer = new InfiniteQueryObserver(queryClient, conversationEntriesOptions(SLUG));
	onTestFinished(observer.subscribe(() => undefined));
	await vi.waitFor(() => expect(mainSeqs()).toStrictEqual([2]));
	const older = observer.fetchNextPage();
	await waiting.promise;
	applyEntry(queryClient, SLUG, entry(2, { position: 4, text: "Live edit" }));
	release.resolve();
	await older;
	expect(mainEntries()[0]).toMatchObject({ text: "Live edit", position: 4 });
});

it("does not restore a withdrawn answer from a late event after reconnect", async () => {
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation/entries", () =>
			HttpResponse.json({ content: [entry(1)] }, { headers: scopeEpochHeader(1, 5) }),
		),
	);
	await queryClient.infiniteQuery(conversationEntriesOptions(SLUG));
	applyEntry(queryClient, SLUG, entry(2, { position: 4, text: "Withdrawn" }));
	applyEntry(queryClient, SLUG, entry(3, { position: 6, text: "New" }));
	expect(mainSeqs()).toStrictEqual([1, 3]);
});
