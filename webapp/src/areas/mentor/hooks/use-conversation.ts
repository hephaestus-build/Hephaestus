import {
	useInfiniteQuery,
	useMutation,
	useMutationState,
	useQuery,
	useQueryClient,
	type UseInfiniteQueryResult,
} from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import { useEffect } from "react";
import {
	markConversationReadMutation,
	submitConversationTurnMutation,
	updateConversationTurnStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	clearConversationVote,
	deleteConversation,
	deleteConversationEntry,
	setConversationVote,
} from "@/api/sdk.gen";
import type { ConversationEntry, ConversationTurnRequest } from "@/api/types.gen";
import type {
	EarlierMessages,
	ConversationThreadState,
	ConversationTimelineState,
	MessageVote,
	TimelineActions,
} from "@/areas/mentor/conversation/ConversationTimeline";
import {
	applyRead,
	applySubmission,
	applyTurn,
	applyVote,
	cancelScope,
	entriesOf,
	forgetConversation,
	forgetSends,
	hasUnreadAnswer,
	inOrder,
	isHiddenSend,
	conversationOptions,
	conversationEntriesOptions,
	conversationThreadOptions,
	observeScopeEpoch,
	patchShownEntry,
	rereadConversation,
	rereadInOrder,
	scopeEpochOf,
	submitKey,
	voteKey,
} from "@/areas/mentor/hooks/conversation-cache";
import { usePageVisible } from "@/hooks/use-page-visible";

import {
	type PendingMessage,
	readAtOf,
	turnRequestOf,
} from "@/areas/mentor/lib/conversation-entry";
import { isRecord } from "@/lib/is-record";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";

/** Attempts after the first for a read marker the server did not take. */
const READ_RETRIES = 3;

const NOT_SENT = "Hephaestus did not get this message.";

function earlierOf<TData, TError>(
	query: Pick<
		UseInfiniteQueryResult<TData, TError>,
		"fetchNextPage" | "hasNextPage" | "isFetchingNextPage" | "isFetchNextPageError"
	>,
): EarlierMessages {
	const load = () => {
		void query.fetchNextPage();
	};
	// Loading first: a query that holds pages stays in error while Retry fetches the older page
	// again, so the error flag alone would still offer Retry while the page loads.
	if (query.isFetchingNextPage) {
		return { status: "loading" };
	}
	if (query.isFetchNextPageError) {
		return { status: "error", onRetry: load };
	}
	return query.hasNextPage ? { status: "available", onLoad: load } : { status: "none" };
}

/**
 * The messages the developer sent in this scope that the server has not stored yet, read from the
 * mutation cache, so the Hephaestus panel and the conversation page show the same ones. A send the server stored
 * leaves this list as its stored message arrives in the pages, not when its request ends: the stored
 * copy is written in order and can wait behind a read, and the question must not vanish meanwhile.
 */
function usePendingMessages(
	workspaceSlug: string,
	parentEntryId: string | undefined,
	stored: ConversationEntry[],
): PendingMessage[] {
	const queryClient = useQueryClient();
	const sends = useMutationState({
		filters: { mutationKey: submitKey(workspaceSlug) },
		select: (send) => ({
			// Whether the page still shows a send changes without a write to the mutation cache, so it is read at render.
			send,
			request: turnRequestOf(send.state.variables),
			status: send.state.status,
			error: send.state.error,
			submittedAt: send.state.submittedAt,
		}),
	});
	const storedRequests = new Set(stored.map(({ requestId }) => requestId));
	const latest = new Map<string, PendingMessage>();
	const storedSends = new Set<string>();
	for (const { send, request, status, error, submittedAt } of sends) {
		if (request === undefined || request.parentEntryId !== parentEntryId || isHiddenSend(send)) {
			continue;
		}
		const { requestId, text } = request;
		if (status === "idle" || storedRequests.has(requestId)) {
			if (storedRequests.has(requestId)) {
				storedSends.add(requestId);
			}
			latest.delete(requestId);
			continue;
		}
		const base = { requestId, text, parentEntryId, createdAt: new Date(submittedAt) };
		latest.set(
			requestId,
			status === "error"
				? { ...base, status: "failed", reason: problemDetailOf(error, NOT_SENT) }
				: { ...base, status: "sending" },
		);
	}
	// The server stored these sends, whether their requests have ended or not. They are forgotten, not
	// only hidden: a delete that takes a stored copy off the screen must not bring its words back as
	// sending or unsent. Forgetting at first sight also covers a delete whose new scope reaches the
	// pages before its own response, and a delete made elsewhere.
	useEffect(() => {
		if (storedSends.size > 0) {
			forgetSends(
				queryClient,
				workspaceSlug,
				(requestId) => requestId !== undefined && storedSends.has(requestId),
			);
		}
	});
	return [...latest.values()];
}

/** The developer's top-level messages, newest page first read, older pages above it on demand. */
export function useConversationTimeline(workspaceSlug: string): ConversationTimelineState {
	const conversation = useQuery(conversationOptions(workspaceSlug));
	const pages = useInfiniteQuery(conversationEntriesOptions(workspaceSlug));
	const entries = entriesOf(pages.data?.pages ?? []);
	const turns = (conversation.data?.activeTurns ?? []).filter(
		(turn) => turn.parentEntryId === undefined,
	);
	const pending = usePendingMessages(workspaceSlug, undefined, entries);

	// Only a first read that failed replaces the timeline: a failed older page or a failed refetch
	// keeps the messages already shown.
	if (
		(pages.isError && pages.data === undefined) ||
		(conversation.isError && conversation.data === undefined)
	) {
		return {
			status: "error",
			onRetry: () => {
				void pages.refetch();
				void conversation.refetch();
			},
		};
	}
	if (pages.data === undefined || conversation.data === undefined) {
		return { status: "loading" };
	}
	return { status: "ready", entries, pending, turns, earlier: earlierOf(pages) };
}

/** One thread: the message it replies to and its replies. */
export function useConversationThread(
	workspaceSlug: string,
	parentEntryId: string,
): ConversationThreadState {
	const conversation = useQuery(conversationOptions(workspaceSlug));
	const pages = useInfiniteQuery(conversationThreadOptions(workspaceSlug, parentEntryId));
	const entries = entriesOf(pages.data?.pages ?? []);
	const turns = (conversation.data?.activeTurns ?? []).filter(
		(turn) => turn.parentEntryId === parentEntryId,
	);
	const pending = usePendingMessages(workspaceSlug, parentEntryId, entries);

	const parent = pages.data?.pages[0]?.parent;
	// Retries only the reads that failed: the thread, the conversation's state, or both.
	const retry = () => {
		if (pages.isError) {
			void pages.refetch();
		}
		if (conversation.isError) {
			void conversation.refetch();
		}
	};
	// The server has no such thread any more, as after the developer deleted the conversation: the
	// pages read before must not stay on screen.
	if (pages.isError && problemStatusOf(pages.error) === 404) {
		return { status: "missing" };
	}
	if (pages.isError && parent === undefined) {
		return { status: "error", onRetry: retry };
	}
	if (conversation.isError && conversation.data === undefined) {
		return { status: "error", onRetry: retry };
	}
	// A deleted parent still leads its thread, as "This message was deleted.": deleting it removes
	// only its words, so the replies stay readable and each keeps its own Delete.
	if (parent === undefined || conversation.data === undefined) {
		return { status: "loading" };
	}
	return {
		status: "ready",
		parent,
		timeline: { status: "ready", entries, pending, turns, earlier: earlierOf(pages) },
	};
}

interface SendOptions {
	parentEntryId?: string;
	/** The page the developer asks from, as the Hephaestus panel names it. */
	pageContext?: string;
}

export type ConversationActions = TimelineActions & {
	/** Sends a question, and returns its request id, which its stored entry carries too. */
	send: (text: string, options?: SendOptions) => string;
};

function reportFailure(fallback: string) {
	return (error: unknown) => {
		toast.error(problemDetailOf(error, fallback));
	};
}

interface VoteCast {
	entry: ConversationEntry;
	/** `null` clears the vote. */
	vote: MessageVote | null;
}

/** The mutation cache types every mutation's variables as `unknown`, so a cast vote is recognised here. */
function isVoteCast(variables: unknown): variables is VoteCast {
	return isRecord(variables) && isRecord(variables.entry) && "vote" in variables;
}

function useVote(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const mutationKey = voteKey(workspaceSlug);
	const castsOn = (entry: ConversationEntry) =>
		queryClient
			.getMutationCache()
			.findAll({ mutationKey })
			.flatMap(({ state: { variables, status } }) =>
				isVoteCast(variables) && variables.entry.id === entry.id
					? [{ cast: variables, status }]
					: [],
			);
	/** Only the newest vote on a message may change what it shows: an earlier one's answer is old news. */
	const isNewest = (cast: VoteCast) => castsOn(cast.entry).at(-1)?.cast === cast;
	const show = (entry: ConversationEntry, vote: MessageVote | undefined) =>
		patchShownEntry(queryClient, workspaceSlug, entry, (shown) => ({ ...shown, vote }));
	const cast = useMutation({
		mutationKey,
		// The server keeps the vote that reaches it last, so votes leave in the order they were cast.
		scope: { id: mutationKey.join("/") },
		mutationFn: async ({ entry, vote }: VoteCast) => {
			const path = { workspaceSlug, entryId: entry.id };
			const { data } =
				vote === null
					? await clearConversationVote({ path, throwOnError: true })
					: await setConversationVote({ path, body: { vote }, throwOnError: true });
			return data;
		},
		onSuccess: (voted, variables) => {
			inOrder(queryClient, workspaceSlug, () => {
				if (isNewest(variables)) {
					applyVote(queryClient, workspaceSlug, voted);
				}
			});
		},
		onError: (error, variables) => {
			reportFailure("We could not save your vote. Try again.")(error);
			if (!isNewest(variables)) {
				return;
			}
			// Each vote remembers the one shown before it. If that one was refused too, it was never saved, so
			// the vote to go back to is the one shown before the first of them.
			const casts = castsOn(variables.entry);
			let first = casts.length - 1;
			while (
				casts[first - 1]?.status === "error" &&
				(casts[first - 1]?.cast.vote ?? undefined) === casts[first]?.cast.entry.vote
			) {
				first -= 1;
			}
			show(variables.entry, casts[first]?.cast.entry.vote);
		},
	});
	const submit = async (variables: VoteCast) => {
		await cancelScope(queryClient, workspaceSlug, variables.entry.parentEntryId);
		show(variables.entry, variables.vote ?? undefined);
		cast.mutate(variables);
	};
	return (entry: ConversationEntry, vote: MessageVote | null) => {
		void submit({ entry, vote });
	};
}

/** Every write the developer can make to their conversation. A user view renders none of them. */
export function useConversationActions(workspaceSlug: string): ConversationActions {
	const queryClient = useQueryClient();
	const forgetSend = (requestId: string) => {
		forgetSends(queryClient, workspaceSlug, (sent) => sent === requestId);
	};
	const submit = useMutation({
		...submitConversationTurnMutation(),
		mutationKey: submitKey(workspaceSlug),
		// A message the server did not store, unreachable or refused, stays on screen with Retry until
		// the developer deletes it or the page reloads.
		gcTime: Infinity,
		onSuccess: (submission, variables) => {
			const requestId = turnRequestOf(variables)?.requestId;
			inOrder(queryClient, workspaceSlug, () => {
				applySubmission(queryClient, workspaceSlug, submission);
				// The stored copy is in the pages now, so the send is not kept for a later read to miss.
				// A write that throws leaves it, so the accepted question stays on screen.
				if (requestId !== undefined) {
					forgetSend(requestId);
				}
			});
		},
	});
	const stop = useMutation({
		...updateConversationTurnStatusMutation(),
		onSuccess: (turn) => {
			inOrder(queryClient, workspaceSlug, () => applyTurn(queryClient, workspaceSlug, turn));
		},
		onError: reportFailure("We could not stop the answer. Try again."),
	});
	const remove = useMutation({
		mutationFn: async (entry: ConversationEntry) => {
			const { response } = await deleteConversationEntry({
				path: { workspaceSlug, entryId: entry.id },
				throwOnError: true,
			});
			return scopeEpochOf(response);
		},
		onSuccess: (epoch, entry) => {
			observeScopeEpoch(queryClient, workspaceSlug, epoch);
			patchShownEntry(queryClient, workspaceSlug, entry, (shown) => ({
				...shown,
				deleted: true,
				text: "",
			}));
			rereadInOrder(queryClient, workspaceSlug, async () =>
				rereadConversation(queryClient, workspaceSlug),
			);
		},
		onError: reportFailure("We could not delete your message. Try again."),
	});
	const vote = useVote(workspaceSlug);

	const submitRequest = (body: ConversationTurnRequest) => {
		submit.mutate({ path: { workspaceSlug }, body });
	};

	const send = (text: string, options: SendOptions = {}) => {
		const requestId = crypto.randomUUID();
		submitRequest({ requestId, text, ...options });
		return requestId;
	};

	return {
		send,
		ask: {
			onTryAgain: (question) => {
				send(question.text, { parentEntryId: question.parentEntryId });
			},
			onRetrySend: (requestId) => {
				const request = queryClient
					.getMutationCache()
					.findAll({ mutationKey: submitKey(workspaceSlug) })
					.map(({ state }) => turnRequestOf(state.variables))
					.find((candidate) => candidate?.requestId === requestId);
				if (request !== undefined) {
					submitRequest(request);
				}
			},
		},
		onDiscardSend: forgetSend,
		onStop: (turnId) => {
			stop.mutate({ path: { workspaceSlug, turnId }, body: { status: "STOPPED" } });
		},
		onVote: vote,
		onDelete: (entry) => remove.mutate(entry),
	};
}

/**
 * Deletes the developer's whole conversation. Everything the pages held leaves the cache and is read
 * again, and every send made before it is forgotten, so no deleted words stay on screen.
 * `onDeleted` runs while the caller is still mounted.
 */
export function useDeleteConversation(
	workspaceSlug: string,
	onDeleted: () => void,
): {
	status: "idle" | "pending" | "error";
	onDelete: () => void;
} {
	const queryClient = useQueryClient();
	const remove = useMutation({
		mutationFn: async () => {
			const { response } = await deleteConversation({
				path: { workspaceSlug },
				throwOnError: true,
			});
			return scopeEpochOf(response);
		},
		onSuccess: (epoch) => {
			observeScopeEpoch(queryClient, workspaceSlug, epoch);
			rereadInOrder(queryClient, workspaceSlug, async () =>
				forgetConversation(queryClient, workspaceSlug),
			);
		},
	});
	let status: "idle" | "pending" | "error" = "idle";
	if (remove.isPending) {
		status = "pending";
	} else if (remove.isError) {
		status = "error";
	}
	return { status, onDelete: () => remove.mutate(undefined, { onSuccess: onDeleted }) };
}

const readKey = (workspaceSlug: string) => ["markConversationRead", workspaceSlug] as const;

/**
 * The read this device is still sending: the time it asked the server to mark. It shows as read
 * while the request and its retries run, and drops by itself when they fail. The server's own marker,
 * `lastReadAt`, comes only from the server (a snapshot, a `read` event or the request's answer), so
 * a failed request here never lowers what another device confirmed.
 */
function usePendingRead(workspaceSlug: string): Date | undefined {
	const pending = useMutationState({
		filters: { mutationKey: readKey(workspaceSlug), status: "pending" },
		select: ({ state }) => readAtOf(state.variables),
	});
	let latest: Date | undefined;
	for (const at of pending) {
		if (at !== undefined && (latest === undefined || at > latest)) {
			latest = at;
		}
	}
	return latest;
}

/**
 * Whether Hephaestus answered, in the conversation or a thread, since the developer last read it on any
 * device, or on this one while its read is still on the way.
 */
export function useConversationUnread(workspaceSlug: string): boolean {
	const conversation = useQuery(conversationOptions(workspaceSlug));
	return hasUnreadAnswer(conversation.data, usePendingRead(workspaceSlug));
}

/**
 * Marks the conversation read up to its newest answer while a view of it is open and the page is
 * visible, and again for each answer that lands then. A view in a background tab marks nothing, so
 * an answer that lands there stays unread on every device until the page shows. The server keeps the
 * later of two times, so a late request never lowers it, and every device reads the same marker.
 */
export function useMarkConversationRead(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const visible = usePageVisible();
	const conversation = useQuery(conversationOptions(workspaceSlug)).data;
	const pendingRead = usePendingRead(workspaceSlug);
	const mark = useMutation({
		...markConversationReadMutation(),
		mutationKey: readKey(workspaceSlug),
		// The dot clears at once; a request that fails is sent again a few times, each wait longer
		// (TanStack Query's default backoff).
		retry: READ_RETRIES,
		onSuccess: ({ lastReadAt }) => {
			if (lastReadAt !== undefined) {
				applyRead(queryClient, workspaceSlug, lastReadAt);
			}
		},
	});
	const answeredAt = conversation?.lastAnswerAt;
	const unread = hasUnreadAnswer(conversation, pendingRead);
	const { mutate, isError, variables } = mark;
	// A read that failed every attempt is not sent again for the same answer; the next answer tries.
	const failed = isError && variables.body.at.getTime() === answeredAt?.getTime();
	useEffect(() => {
		if (visible && unread && answeredAt !== undefined && !failed) {
			mutate({ path: { workspaceSlug }, body: { at: answeredAt } });
		}
	}, [visible, unread, answeredAt, failed, workspaceSlug, mutate]);
}
