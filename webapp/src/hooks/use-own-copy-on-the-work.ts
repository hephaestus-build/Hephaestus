import {
	skipToken,
	useIsMutating,
	useMutation,
	useMutationState,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";

import {
	getCardCommandOptions,
	getFeedbackCardOptions,
	sendCardCommandMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CardCommand, FeedbackCard } from "@/api/types.gen";
import { panelState } from "@/components/common/panel-state";
import { toCopyOnTheWork } from "@/components/practice-profile/own-copy-on-the-work";
import type { CopyCommandOutcome } from "@/components/practice-vocabulary/copy-commands";
import type { CopyOnTheWorkProps } from "@/components/practice-vocabulary/CopyOnTheWork";
import { isRecord } from "@/lib/is-record";
import { problemLabelCodeOf, problemStatusOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

/** How often a card that lists an open command is read. Main has no stream that carries its change. */
const POLL_MS = 2000;

/**
 * Every card read of the workspace. Two practice cards of one review share one copy on the work, so a
 * command on one changes both: no read of a card may keep the state from before it.
 */
const CARD_READS: ReadonlySet<string> = new Set(["getFeedbackCard"]);

const KNOWN_COMMAND_STATES: ReadonlySet<string> = new Set(["PENDING", "DONE", "REFUSED"]);

/** What the card reads as once a command did what it was sent for. */
const RESULT_OF: ReadonlyMap<string, FeedbackCard["copyState"]> = new Map([
	["WITHDRAW", "WITHDRAWN"],
	["POST_EXACT", "POSTED"],
]);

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
	// Whatever a command endpoint answers with the uniform 404, the card is read from nothing.
	const forgetCard = () => {
		void queryClient.resetQueries({ queryKey: cardOptions.queryKey, exact: true });
	};

	// Every view of this card, and every mount of it, shares one confirmation in flight.
	const mutationKey = ["card-command", workspaceSlug, feedbackId] as const;
	const sending = useIsMutating({ mutationKey }) > 0;
	const send = useMutation({
		...sendCardCommandMutation(),
		mutationKey,
		onError: (error) => {
			if (problemStatusOf(error) === 404) {
				forgetCard();
			}
		},
		onSettled: () => {
			// Not awaited: the confirmation is over. The card is read again, which is the fresh preview.
			void invalidateWorkspaceReads(queryClient, workspaceSlug, CARD_READS);
		},
	});
	const last = useMutationState({
		filters: { mutationKey },
		select: (mutation) => mutation.state,
	}).at(-1);
	const sentId = last?.status === "success" ? operationIdOf(last.data) : undefined;
	const outcomeOptions = getCardCommandOptions({
		path: { workspaceSlug, feedbackId, operationId: sentId ?? "" },
	});

	const card = useQuery({
		...cardOptions,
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
	const readCommand = outcomeOptions.queryFn;
	const outcomeRead = useQuery({
		queryKey: outcomeOptions.queryKey,
		queryFn:
			sentId === undefined || typeof readCommand !== "function"
				? skipToken
				: async (context) => {
						try {
							const command = await readCommand(context);
							if (!isOpen(command)) {
								// The card was read before the command settled, so it is out of date in every view. Not
								// awaited: a card read that fails does not lose the answer.
								void queryClient.invalidateQueries({ queryKey: cardOptions.queryKey, exact: true });
							}
							return { command };
						} catch (error) {
							if (problemStatusOf(error) !== 404) {
								throw error;
							}
							forgetCard();
							return { command: undefined };
						}
					},
		enabled: !sending && card.isSuccess && !checking && !isOpen(open),
		// Read again until the answer is final, also after a read that failed.
		refetchInterval: (query) => (isFinalRead(query.state.data) ? false : POLL_MS),
		staleTime: (query) => (isFinalRead(query.state.data) ? Infinity : 0),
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
		// Only beside a card that is current and lists nothing open, and not beside one that a later
		// command brought to the result that this one was refused.
		!checking &&
		!isOpen(open) &&
		card.data?.copyState !== RESULT_OF.get(settled.command)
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
