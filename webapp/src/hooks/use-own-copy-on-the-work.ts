import {
	type QueryClient,
	queryOptions,
	skipToken,
	useIsMutating,
	useMutation,
	useMutationState,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect } from "react";

import {
	getCardCommandOptions,
	getFeedbackCardOptions,
	getOwnPracticePageFeedbackOptions,
	sendCardCommandMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CardCommand, FeedbackCard } from "@/api/types.gen";
import { panelState } from "@/components/common/panel-state";
import { toCopyOnTheWork } from "@/components/practice-profile/own-copy-on-the-work";
import type { CopyCommandOutcome } from "@/components/practice-vocabulary/copy-commands";
import type { CopyOnTheWorkProps } from "@/components/practice-vocabulary/CopyOnTheWork";
import { isRecord } from "@/lib/is-record";
import { problemLabelCodeOf, problemStatusOf } from "@/lib/problem-detail";
import {
	cancelWorkspaceReads,
	invalidateWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";

/** How often a card that lists an open command is read. Main has no stream that carries its change. */
const POLL_MS = 2000;

/**
 * Every card read of the workspace. Two practice cards of one review share one copy on the work, so a
 * command on one changes both: no read of a card may keep the state from before it.
 */
const CARD_READS: ReadonlySet<string> = new Set(["getFeedbackCard"]);

const KNOWN_COMMAND_STATES: ReadonlySet<string> = new Set(["PENDING", "DONE", "REFUSED"]);

/** A command that the card lists is open, unless it is settled. A state that this build does not know is open. */
function isOpen(command: CardCommand | undefined): command is CardCommand {
	return command !== undefined && command.state !== "DONE" && command.state !== "REFUSED";
}

function operationIdOf(sent: unknown): string | undefined {
	return isRecord(sent) && typeof sent.operationId === "string" ? sent.operationId : undefined;
}

/** An answer that no later read changes: the command settled, or the uniform 404. */
function isFinalRead(read: { command: CardCommand | undefined } | undefined): boolean {
	return read !== undefined && !isOpen(read.command);
}

type RefusedCommand = Extract<CardCommand, { state: "REFUSED" }>;

/**
 * Whether the card shows the opposite of what a refusal says. A copy that is off the work was withdrawn
 * after all. A post can stop when some of its copies are on the work, and only `attempt-limit` claims
 * nothing about what was posted.
 */
function contradicts(card: FeedbackCard, { command, reason }: RefusedCommand): boolean {
	return (
		(command === "WITHDRAW" && card.copyState === "WITHDRAWN") ||
		(command === "POST_EXACT" && card.copyState === "POSTED" && reason !== "attempt-limit")
	);
}

/**
 * The one way to read a card. A card is current until a command invalidates it, so every reader, and
 * so every card of one review, shares one rule: a second `staleTime` would show a card as current that
 * a command has changed.
 */
function cardReadOptions(workspaceSlug: string, feedbackId: string) {
	return {
		...getFeedbackCardOptions({ path: { workspaceSlug, feedbackId } }),
		staleTime: Infinity,
		refetchOnMount: "always",
		refetchOnWindowFocus: "always",
		refetchOnReconnect: "always",
	} as const;
}

/** The confirmation of one card. Every view of the card, and every mount of it, shares it. */
function commandMutationKey(workspaceSlug: string, feedbackId: string) {
	return ["card-command", workspaceSlug, feedbackId] as const;
}

/** The confirmation that this reader sent last from this card, and the command that it became. */
function useLastSend(workspaceSlug: string, feedbackId: string) {
	const last = useMutationState({
		filters: { mutationKey: commandMutationKey(workspaceSlug, feedbackId) },
		select: (mutation) => mutation.state,
	}).at(-1);
	return { last, sentId: last?.status === "success" ? operationIdOf(last.data) : undefined };
}

/**
 * Marks every card out of date and reads the shown ones again. A read that is running may be from
 * before the change, and a first read would be joined, so each is dropped first.
 */
function rereadCards(queryClient: QueryClient, workspaceSlug: string) {
	void cancelWorkspaceReads(queryClient, workspaceSlug, CARD_READS);
	void invalidateWorkspaceReads(queryClient, workspaceSlug, CARD_READS);
}

/** Whatever a command endpoint answers with the uniform 404, the card is read from nothing. */
function forgetCard(queryClient: QueryClient, workspaceSlug: string, feedbackId: string) {
	void queryClient.resetQueries({
		queryKey: cardReadOptions(workspaceSlug, feedbackId).queryKey,
		exact: true,
	});
}

/**
 * The one way to read a command until it settles, with its section open or closed. Every reader shares
 * it, so a final answer reads the cards again whichever of them asked. No command, no read.
 */
function commandReadOptions(
	queryClient: QueryClient,
	workspaceSlug: string,
	feedbackId: string,
	operationId: string | undefined,
) {
	const options = getCardCommandOptions({
		path: { workspaceSlug, feedbackId, operationId: operationId ?? "" },
	});
	const readCommand = options.queryFn;
	return queryOptions({
		queryKey: options.queryKey,
		queryFn:
			operationId === undefined || typeof readCommand !== "function"
				? skipToken
				: async (context) => {
						try {
							const command = await readCommand(context);
							if (!isOpen(command)) {
								// Not awaited: a card read that fails does not lose the answer.
								rereadCards(queryClient, workspaceSlug);
							}
							return { command };
						} catch (error) {
							if (problemStatusOf(error) !== 404) {
								throw error;
							}
							forgetCard(queryClient, workspaceSlug, feedbackId);
							return { command: undefined };
						}
					},
		// Read again until the answer is final, also after a read that failed.
		refetchInterval: (query) => (isFinalRead(query.state.data) ? false : POLL_MS),
		staleTime: (query) => (isFinalRead(query.state.data) ? Infinity : 0),
	});
}

/**
 * Follows a command while the card's section is closed, so that the closed line is read again once the
 * command settles. It reads no card and sends nothing. The command is the one that this reader sent, or
 * an open one that the last card read listed.
 */
export function useFollowClosedCopy(workspaceSlug: string, feedbackId: string): void {
	const queryClient = useQueryClient();
	const { sentId } = useLastSend(workspaceSlug, feedbackId);
	const listed = queryClient.getQueryData(
		cardReadOptions(workspaceSlug, feedbackId).queryKey,
	)?.pendingCommand;
	const operationId = isOpen(listed) ? listed.operationId : sentId;
	const command = useQuery(commandReadOptions(queryClient, workspaceSlug, feedbackId, operationId));
	const settled = isFinalRead(command.data);

	useEffect(() => {
		if (settled) {
			void queryClient.invalidateQueries({
				queryKey: getOwnPracticePageFeedbackOptions({ path: { workspaceSlug } }).queryKey,
				exact: true,
			});
		}
	}, [settled, queryClient, workspaceSlug]);
}

/** What the section needs of one piece of feedback; none when the card is not the reader's. */
export type OwnCopyOnTheWork = Pick<
	CopyOnTheWorkProps,
	"state" | "outcome" | "sending" | "checking" | "commandUnknown" | "onConfirm"
>;

/**
 * The copy on the work of one piece of the reader's own feedback: its card read, and the commands
 * that act on it. The card read says what runs, so it is read again while it lists an open command.
 * A command that this reader sent is read until it settles, for its refusal. Nothing is shown that a
 * read did not return. The result is `undefined` for the uniform 404, which is every feedback that has
 * no copy for this reader.
 */
export function useOwnCopyOnTheWork(
	workspaceSlug: string,
	feedbackId: string,
): OwnCopyOnTheWork | undefined {
	const queryClient = useQueryClient();
	const cardOptions = cardReadOptions(workspaceSlug, feedbackId);
	const mutationKey = commandMutationKey(workspaceSlug, feedbackId);
	const sending = useIsMutating({ mutationKey }) > 0;
	const send = useMutation({
		...sendCardCommandMutation(),
		mutationKey,
		onError: (error) => {
			if (problemStatusOf(error) === 404) {
				forgetCard(queryClient, workspaceSlug, feedbackId);
			}
		},
		onSettled: () => {
			// Not awaited: the confirmation is over. The card is read again, which is the fresh preview.
			rereadCards(queryClient, workspaceSlug);
		},
	});
	const { last, sentId } = useLastSend(workspaceSlug, feedbackId);

	// A closed card says the page read's summary. Read the page again when a card read shows that the
	// copy has moved on, so the two never disagree.
	const pageKey = getOwnPracticePageFeedbackOptions({ path: { workspaceSlug } }).queryKey;
	const reconcilePage = (read: FeedbackCard | undefined) => {
		const summary = queryClient
			.getQueryData(pageKey)
			?.find((feedback) => feedback.id === feedbackId)?.copy;
		const deadline = read?.copyState === "STAGED" ? read.deadlineAt : undefined;
		if (
			summary !== undefined &&
			(summary?.state !== read?.copyState || summary?.deadline?.getTime() !== deadline?.getTime())
		) {
			void queryClient.invalidateQueries({ queryKey: pageKey, exact: true });
		}
	};
	const readCard = cardOptions.queryFn;

	const card = useQuery({
		...cardOptions,
		queryFn:
			typeof readCard === "function"
				? async (context) => {
						try {
							const read = await readCard(context);
							reconcilePage(read);
							return read;
						} catch (error) {
							if (problemStatusOf(error) === 404) {
								reconcilePage(undefined);
							}
							throw error;
						}
					}
				: skipToken,
		// A read that failed is not read again until the reader retries it.
		refetchInterval: ({ state }) =>
			state.status !== "error" && isOpen(state.data?.pendingCommand) ? POLL_MS : false,
	});
	const open = card.data?.pendingCommand;
	// With data, and a card that is current until invalidated, stale means that a command, here or on
	// another card of the copy, has invalidated it, and the read that replaces it has not come back.
	const checking = card.isSuccess && card.isStale;

	// The command that this reader sent last, read until it settles, once a read of the card that came
	// after it lists nothing open.
	const outcomeRead = useQuery({
		...commandReadOptions(queryClient, workspaceSlug, feedbackId, sentId),
		enabled: !sending && card.isSuccess && !checking && !isOpen(open),
	});

	const gone =
		(last?.status === "error" && problemStatusOf(last.error) === 404) ||
		(outcomeRead.data !== undefined && outcomeRead.data.command === undefined);
	// Hidden until a card read has brought the copy back.
	if ((card.isError && problemStatusOf(card.error) === 404) || (gone && card.data === undefined)) {
		return undefined;
	}
	const settled = outcomeRead.data?.command;
	let outcome: CopyCommandOutcome | undefined;
	if (last?.status === "error" && problemStatusOf(last.error) !== 404) {
		outcome = { kind: "rejected", code: problemLabelCodeOf(last.error) ?? "unknown" };
	} else if (
		!sending &&
		settled?.state === "REFUSED" &&
		// Only beside a card that is current, lists nothing open and does not say the opposite.
		!checking &&
		!isOpen(open) &&
		card.data !== undefined &&
		!contradicts(card.data, settled)
	) {
		outcome = { kind: "refused", reason: settled.reason };
	}
	return {
		state: panelState(card, (read) => ({ status: "ready" as const, copy: toCopyOnTheWork(read) })),
		outcome,
		sending,
		checking,
		commandUnknown: open !== undefined && !KNOWN_COMMAND_STATES.has(open.state),
		onConfirm: (choice, revision) => {
			// `mutate` marks the mutation pending at once, so a second press in the same tick, or from
			// another view of the card, finds it.
			if (queryClient.isMutating({ mutationKey }) > 0) {
				return;
			}
			send.mutate({
				path: { workspaceSlug, feedbackId },
				body: {
					operationId: crypto.randomUUID(),
					revision,
					command: choice.command,
					problemId: "problemId" in choice ? choice.problemId : undefined,
				},
			});
		},
	};
}
