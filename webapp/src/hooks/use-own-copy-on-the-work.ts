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
import type { CardCommand } from "@/api/types.gen";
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

/** A command that the card lists is open, unless it is settled. A state that this build does not know is open. */
function isOpen(command: CardCommand | undefined): command is CardCommand {
	return command !== undefined && command.state !== "DONE" && command.state !== "REFUSED";
}

function operationIdOf(sent: unknown): string | undefined {
	return isRecord(sent) && typeof sent.operationId === "string" ? sent.operationId : undefined;
}

/** What the section needs of one piece of feedback; none when the card is not the reader's. */
export type OwnCopyOnTheWork = Pick<
	CopyOnTheWorkProps,
	"state" | "outcome" | "sending" | "commandUnknown" | "onConfirm"
>;

/**
 * The copy on the work of one piece of the reader's own feedback: its card read, and the commands
 * that act on it. The card read says what runs, so it is read again while it lists an open command.
 * A command that this reader sent is read once, when the card stops listing it, for its refusal.
 * Nothing is shown that a read did not return. The result is `undefined` for the uniform 404, which
 * is every feedback that has no copy for this reader.
 */
export function useOwnCopyOnTheWork(
	workspaceSlug: string,
	feedbackId: string,
): OwnCopyOnTheWork | undefined {
	const queryClient = useQueryClient();
	const cardOptions = getFeedbackCardOptions({ path: { workspaceSlug, feedbackId } });
	const card = useQuery({
		...cardOptions,
		refetchInterval: ({ state }) =>
			problemStatusOf(state.error) !== 404 && isOpen(state.data?.pendingCommand) ? POLL_MS : false,
	});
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

	// The command that this reader sent last, read once when the card no longer lists it, and not
	// while the card is being read again after the confirmation.
	const sentId = last?.status === "success" ? operationIdOf(last.data) : undefined;
	const open = card.data?.pendingCommand;
	const listed = isOpen(open) && open.operationId === sentId;
	const cardRevision = card.data?.revision;
	const outcomeOptions = getCardCommandOptions({
		path: { workspaceSlug, feedbackId, operationId: sentId ?? "" },
	});
	const readCommand = outcomeOptions.queryFn;
	const outcomeRead = useQuery({
		queryKey: outcomeOptions.queryKey,
		queryFn:
			sentId === undefined || typeof readCommand !== "function"
				? skipToken
				: async (context) => {
						try {
							const command = await readCommand(context);
							return { command, revision: cardRevision };
						} catch (error) {
							if (problemStatusOf(error) !== 404) {
								throw error;
							}
							forgetCard();
							return { command: undefined, revision: cardRevision };
						}
					},
		enabled: !sending && !listed && card.data !== undefined && !card.isFetching,
		staleTime: Infinity,
	});

	if (card.isError && problemStatusOf(card.error) === 404) {
		return undefined;
	}
	let outcome: CopyCommandOutcome | undefined;
	if (last?.status === "error" && problemStatusOf(last.error) !== 404) {
		outcome = { kind: "rejected", code: problemLabelCodeOf(last.error) ?? "unknown" };
	} else if (
		!sending &&
		outcomeRead.data?.command?.state === "REFUSED" &&
		// A card read that names another revision has moved on, and says more than this refusal.
		outcomeRead.data.revision === cardRevision
	) {
		outcome = { kind: "refused", reason: outcomeRead.data.command.reason };
	}
	// After a confirmation, the card from before it offers nothing until a read has replaced it.
	const stale = queryClient.getQueryState(cardOptions.queryKey)?.isInvalidated === true;
	return {
		state: panelState(card, (read) => {
			const copy = toCopyOnTheWork(read);
			return {
				status: "ready" as const,
				copy: stale ? { ...copy, allowedCommands: [] } : copy,
			};
		}),
		outcome,
		sending,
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
