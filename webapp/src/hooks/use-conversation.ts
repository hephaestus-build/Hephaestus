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
import { markConversationReadMutation } from "@/api/@tanstack/react-query.gen";
import {
	clearConversationVote,
	clearPersonalConversationVote,
	deleteConversation,
	deleteConversationEntry,
	deletePersonalConversation,
	deletePersonalConversationEntry,
	setConversationVote,
	setPersonalConversationVote,
	submitConversationTurn,
	submitPersonalConversationTurn,
	updateConversationTurnStatus,
	updatePersonalConversationTurnStatus,
} from "@/api/sdk.gen";
import type {
	ConversationEntry,
	ConversationSubmission,
	ConversationTurnRequest,
} from "@/api/types.gen";
import type {
	EarlierMessages,
	ConversationThreadState,
	ConversationTimelineState,
	MessageVote,
	TimelineActions,
} from "@/components/conversation/ConversationTimeline";
import {
	applyRead,
	applySubmission,
	applyTurn,
	applyVote,
	cancelScope,
	clearConversation,
	entriesOf,
	hasUnreadAnswer,
	inOrder,
	conversationOptions,
	conversationEntriesOptions,
	conversationThreadOptions,
	observeScopeEpoch,
	patchShownEntry,
	rereadConversation,
	rereadInOrder,
	scopeEpochOf,
} from "@/hooks/conversation-cache";
import { usePageVisible } from "@/hooks/use-page-visible";
import {
	type ConversationPlace,
	placeId,
	workspaceOf,
	workspacePlace,
} from "@/lib/conversation-place";

import { type PersonalReadiness, refusalReadiness } from "@/lib/conversation-availability";
import { type PendingMessage, readAtOf, turnRequestOf } from "@/lib/conversation-entry";
import { isProblemType, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { fetchFirstAttempt, type RequestFetch } from "@/runtime/browser-faults";

/** The wait before a busy send goes again when the server names none. */
const BUSY_WAIT_MS = 2000;
/** A longer wait than this is not worth holding a message on screen as sending. */
const BUSY_WAIT_MAX_MS = 10_000;

function retryAfterMs(response: Response | undefined): number {
	const seconds = Number(response?.headers.get("Retry-After") ?? Number.NaN);
	return Number.isFinite(seconds) && seconds >= 0
		? Math.min(seconds * 1000, BUSY_WAIT_MAX_MS)
		: BUSY_WAIT_MS;
}

async function waitMs(ms: number): Promise<void> {
	// oxlint-disable-next-line promise/avoid-new -- a browser timer has no promise form.
	return new Promise((resolve) => {
		setTimeout(resolve, ms);
	});
}

/** One attempt of a write, with its answer or its problem as data. */
type Attempt<Data> = Promise<
	({ data: Data; error: undefined } | { data: undefined; error: object }) & {
		response?: Response;
	}
>;

/**
 * A busy server stored nothing, so the same write goes once more after the wait it names, with no
 * error on screen. Only a second failure reaches the caller, as the parsed problem.
 */
async function onceMoreWhenBusy<Data>(
	attempt: (options: { fetch?: RequestFetch }) => Attempt<Data>,
): Promise<Data> {
	const first = await attempt({ fetch: fetchFirstAttempt });
	if (first.error === undefined) {
		return first.data;
	}
	if (!isProblemType(first.error, "conversation-busy")) {
		// oxlint-disable-next-line typescript/only-throw-error -- As the generated client throws with `throwOnError`: the parsed problem, which the unsent message and `refusalReadiness` read.
		throw first.error;
	}
	await waitMs(retryAfterMs(first.response));
	const again = await attempt({});
	if (again.error === undefined) {
		return again.data;
	}
	// oxlint-disable-next-line typescript/only-throw-error -- As above.
	throw again.error;
}

/** One attempt to send a question in this place. */
async function submitTurn(
	place: ConversationPlace,
	body: ConversationTurnRequest,
	options: { fetch?: RequestFetch },
) {
	return place.kind === "workspace"
		? submitConversationTurn({ path: { workspaceSlug: place.workspaceSlug }, body, ...options })
		: submitPersonalConversationTurn({ body, ...options });
}

/** Attempts after the first for a read marker the server did not take. */
const READ_RETRIES = 3;

const NOT_SENT = "Hephaestus did not get this message.";

const submitKey = (place: ConversationPlace) => ["submitConversationTurn", placeId(place)] as const;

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
	place: ConversationPlace,
	parentEntryId: string | undefined,
	stored: ConversationEntry[],
): PendingMessage[] {
	const sends = useMutationState({
		filters: { mutationKey: submitKey(place) },
		select: ({ state }) => ({
			request: turnRequestOf(state.variables),
			status: state.status,
			error: state.error,
			submittedAt: state.submittedAt,
		}),
	});
	const storedRequests = new Set(stored.map(({ requestId }) => requestId));
	const latest = new Map<string, PendingMessage>();
	for (const { request, status, error, submittedAt } of sends) {
		if (request === undefined || request.parentEntryId !== parentEntryId) {
			continue;
		}
		const { requestId, text } = request;
		if (status === "idle" || storedRequests.has(requestId)) {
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
	return [...latest.values()];
}

/** The developer's top-level messages, newest page first read, older pages above it on demand. */
export function useConversationTimeline(place: ConversationPlace): ConversationTimelineState {
	const conversation = useQuery(conversationOptions(place));
	const pages = useInfiniteQuery(conversationEntriesOptions(place));
	const entries = entriesOf(pages.data?.pages ?? []);
	const turns = (conversation.data?.activeTurns ?? []).filter(
		(turn) => turn.parentEntryId === undefined,
	);
	const pending = usePendingMessages(place, undefined, entries);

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
	const place = workspacePlace(workspaceSlug);
	const conversation = useQuery(conversationOptions(place));
	const pages = useInfiniteQuery(conversationThreadOptions(workspaceSlug, parentEntryId));
	const entries = entriesOf(pages.data?.pages ?? []);
	const turns = (conversation.data?.activeTurns ?? []).filter(
		(turn) => turn.parentEntryId === parentEntryId,
	);
	const pending = usePendingMessages(place, parentEntryId, entries);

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
	if (pages.isError && parent === undefined) {
		return problemStatusOf(pages.error) === 404
			? { status: "missing" }
			: { status: "error", onRetry: retry };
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

function useVote(place: ConversationPlace) {
	const queryClient = useQueryClient();
	const callbacks = {
		onSuccess: (entry: ConversationEntry) => {
			inOrder(queryClient, place, () => applyVote(queryClient, place, entry));
		},
		onError: reportFailure("We could not save your vote. Try again."),
	};
	const set = useMutation({
		mutationFn: async ({ entryId, vote }: { entryId: string; vote: MessageVote }) => {
			const body = { vote };
			const { data } =
				place.kind === "workspace"
					? await setConversationVote({
							path: { workspaceSlug: place.workspaceSlug, entryId },
							body,
							throwOnError: true,
						})
					: await setPersonalConversationVote({ path: { entryId }, body, throwOnError: true });
			return data;
		},
		...callbacks,
	});
	const clear = useMutation({
		mutationFn: async (entryId: string) => {
			const { data } =
				place.kind === "workspace"
					? await clearConversationVote({
							path: { workspaceSlug: place.workspaceSlug, entryId },
							throwOnError: true,
						})
					: await clearPersonalConversationVote({ path: { entryId }, throwOnError: true });
			return data;
		},
		...callbacks,
	});
	const show = (entry: ConversationEntry, vote: MessageVote | undefined) =>
		patchShownEntry(queryClient, place, entry, (shown) => ({ ...shown, vote }));
	const submit = async (entry: ConversationEntry, vote: MessageVote | null) => {
		const previous = entry.vote;
		await cancelScope(queryClient, place, entry.parentEntryId);
		show(entry, vote ?? undefined);
		const restore = { onError: () => show(entry, previous) };
		if (vote === null) {
			clear.mutate(entry.id, restore);
		} else {
			set.mutate({ entryId: entry.id, vote }, restore);
		}
	};
	return (entry: ConversationEntry, vote: MessageVote | null) => {
		void submit(entry, vote);
	};
}

/** Every write the developer can make to their conversation. A user view renders none of them. */
interface ActionOptions {
	/**
	 * A send refused because the person's AI is not ready here. The send leaves the unsent messages:
	 * the caller puts its words back in the composer and says why, with the step that changes it.
	 */
	onRefused?: (readiness: PersonalReadiness, text: string) => void;
}

export function useConversationActions(
	place: ConversationPlace,
	{ onRefused }: ActionOptions = {},
): ConversationActions {
	const queryClient = useQueryClient();
	/** Removes every attempt to send one message from the unsent ones. */
	const forgetSend = (requestId: string) => {
		const sends = queryClient.getMutationCache();
		for (const mutation of sends.findAll({ mutationKey: submitKey(place) })) {
			if (turnRequestOf(mutation.state.variables)?.requestId === requestId) {
				sends.remove(mutation);
			}
		}
	};
	const submit = useMutation({
		// Only a second busy answer leaves the message unsent, with Retry.
		mutationFn: async ({ body }: { body: ConversationTurnRequest }) =>
			onceMoreWhenBusy<ConversationSubmission>(async (options) => submitTurn(place, body, options)),
		mutationKey: submitKey(place),
		// A message the server did not store, unreachable or refused, stays on screen with Retry until
		// the developer deletes it or the page reloads.
		gcTime: Infinity,
		onError: (error, { body }) => {
			const readiness = refusalReadiness(error);
			if (readiness !== undefined && onRefused !== undefined) {
				forgetSend(body.requestId);
				onRefused(readiness, body.text);
			}
		},
		onSuccess: (submission, variables) => {
			const requestId = turnRequestOf(variables)?.requestId;
			inOrder(queryClient, place, () => {
				applySubmission(queryClient, place, submission);
				// The stored copy is in the pages now, so the send is not kept for a later read to miss.
				// A write that throws leaves it, so the accepted question stays on screen.
				if (requestId !== undefined) {
					forgetSend(requestId);
				}
			});
		},
	});
	const stop = useMutation({
		mutationFn: async (turnId: string) => {
			const body = { status: "STOPPED" } as const;
			const { data } =
				place.kind === "workspace"
					? await updateConversationTurnStatus({
							path: { workspaceSlug: place.workspaceSlug, turnId },
							body,
							throwOnError: true,
						})
					: await updatePersonalConversationTurnStatus({
							path: { turnId },
							body,
							throwOnError: true,
						});
			return data;
		},
		onSuccess: (turn) => {
			inOrder(queryClient, place, () => applyTurn(queryClient, place, turn));
		},
		onError: reportFailure("We could not stop the answer. Try again."),
	});
	const remove = useMutation({
		mutationFn: async (entry: ConversationEntry) => {
			const { response } =
				place.kind === "workspace"
					? await deleteConversationEntry({
							path: { workspaceSlug: place.workspaceSlug, entryId: entry.id },
							throwOnError: true,
						})
					: await deletePersonalConversationEntry({
							path: { entryId: entry.id },
							throwOnError: true,
						});
			return scopeEpochOf(response);
		},
		onSuccess: (epoch, entry) => {
			observeScopeEpoch(queryClient, place, epoch);
			patchShownEntry(queryClient, place, entry, (shown) => ({
				...shown,
				deleted: true,
				text: "",
			}));
			rereadInOrder(queryClient, place, async () => rereadConversation(queryClient, place));
		},
		onError: reportFailure("We could not delete your message. Try again."),
	});
	const vote = useVote(place);

	const submitRequest = (body: ConversationTurnRequest) => {
		submit.mutate({ body });
	};

	const send = (text: string, options: SendOptions = {}) => {
		const requestId = crypto.randomUUID();
		submitRequest({ requestId, text, ...options });
		return requestId;
	};

	return {
		send,
		ask: {
			// The same question from the same page: the stored question keeps the page it was asked from,
			// so a retry after a reload, from another page, still sends it.
			onTryAgain: (question) => {
				send(question.text, {
					parentEntryId: question.parentEntryId,
					pageContext: question.pageContext,
				});
			},
			onRetrySend: (requestId) => {
				const request = queryClient
					.getMutationCache()
					.findAll({ mutationKey: submitKey(place) })
					.map(({ state }) => turnRequestOf(state.variables))
					.find((candidate) => candidate?.requestId === requestId);
				if (request !== undefined) {
					submitRequest(request);
				}
			},
		},
		onDiscardSend: forgetSend,
		onStop: (turnId) => {
			stop.mutate(turnId);
		},
		onVote: vote,
		onDelete: (entry) => remove.mutate(entry),
	};
}

/**
 * What the server lets the person do in this place now, from the switch-on gate on the conversation it
 * answers. Nothing while that is unread: the server is the only source.
 */
export function useConversationGate(place: ConversationPlace) {
	const { data } = useQuery({
		...conversationOptions(place),
		select: ({ canAsk, canDeleteConversation }) => ({ canAsk, canDeleteConversation }),
	});
	return {
		canAsk: data?.canAsk === true,
		canDeleteConversation: data?.canDeleteConversation === true,
	};
}

/**
 * Deletes the person's whole conversation in this place (OPS-APLUS privacy memo § 4). Its messages the
 * server never stored go too, and every read of it starts again from the empty conversation.
 */
export function useDeleteConversation(place: ConversationPlace, onDeleted: () => void) {
	const queryClient = useQueryClient();
	return useMutation({
		mutationFn: async () =>
			onceMoreWhenBusy<unknown>(async (options) =>
				place.kind === "workspace"
					? deleteConversation({ path: { workspaceSlug: place.workspaceSlug }, ...options })
					: deletePersonalConversation(options),
			),
		onSuccess: async () => {
			const sends = queryClient.getMutationCache();
			for (const send of sends.findAll({ mutationKey: submitKey(place) })) {
				sends.remove(send);
			}
			onDeleted();
			await clearConversation(queryClient, place);
		},
	});
}

const readKey = (id: string) => ["markConversationRead", id] as const;

/**
 * The read this device is still sending: the time it asked the server to mark. It shows as read
 * while the request and its retries run, and drops by itself when they fail. The server's own marker,
 * `lastReadAt`, comes only from the server (a snapshot, a `read` event or the request's answer), so
 * a failed request here never lowers what another device confirmed.
 */
function usePendingRead(id: string): Date | undefined {
	const pending = useMutationState({
		filters: { mutationKey: readKey(id), status: "pending" },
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
	const place = workspacePlace(workspaceSlug);
	const conversation = useQuery(conversationOptions(place));
	return hasUnreadAnswer(conversation.data, usePendingRead(placeId(place)));
}

/**
 * Marks the conversation read up to its newest answer while a view of it is open and the page is
 * visible, and again for each answer that lands then. A view in a background tab marks nothing, so
 * an answer that lands there stays unread on every device until the page shows. The server keeps the
 * later of two times, so a late request never lowers it, and every device reads the same marker.
 */
export function useMarkConversationRead(place: ConversationPlace) {
	const queryClient = useQueryClient();
	const visible = usePageVisible();
	const conversation = useQuery(conversationOptions(place)).data;
	const pendingRead = usePendingRead(placeId(place));
	const mark = useMutation({
		...markConversationReadMutation(),
		mutationKey: readKey(placeId(place)),
		// The dot clears at once; a request that fails is sent again a few times, each wait longer
		// (TanStack Query's default backoff).
		retry: READ_RETRIES,
		onSuccess: ({ lastReadAt }) => {
			if (lastReadAt !== undefined) {
				applyRead(queryClient, place, lastReadAt);
			}
		},
	});
	const answeredAt = conversation?.lastAnswerAt;
	const unread = hasUnreadAnswer(conversation, pendingRead);
	const { mutate, isError, variables } = mark;
	// A read that failed every attempt is not sent again for the same answer; the next answer tries.
	const failed = isError && variables.body.at.getTime() === answeredAt?.getTime();
	// The person's own place has no read marker in 1.0.
	const workspaceSlug = workspaceOf(place);
	useEffect(() => {
		if (workspaceSlug !== undefined && visible && unread && answeredAt !== undefined && !failed) {
			mutate({ path: { workspaceSlug }, body: { at: answeredAt } });
		}
	}, [visible, unread, answeredAt, failed, workspaceSlug, mutate]);
}
