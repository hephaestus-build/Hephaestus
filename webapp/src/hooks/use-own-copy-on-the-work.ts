import {
	type QueryClient,
	type QueryKey,
	skipToken,
	useIsMutating,
	useMutation,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect, useRef } from "react";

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
import { problemLabelCodeOf, problemStatusOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

/**
 * How long to wait before the next read of a running command: every 2 s at first, backing off to
 * 10 s. Main has no stream that carries a card's change, so the command is read.
 */
const POLL_STEPS_MS = [2000, 2000, 3000, 5000, 8000, 10_000] as const;

/**
 * Every card read of the workspace. Two practice cards of one review share one copy on the work, so a
 * command on one changes both: no read of a card may keep the state from before it.
 */
const CARD_READS: ReadonlySet<string> = new Set(["getFeedbackCard"]);

/**
 * Reads every card of the workspace again, and waits for this card's own read only: another card's
 * slow read must not keep this card from showing its result.
 */
async function refreshCards(
	queryClient: QueryClient,
	workspaceSlug: string,
	cardKey: QueryKey,
): Promise<void> {
	void invalidateWorkspaceReads(queryClient, workspaceSlug, CARD_READS);
	// A later refresh replaces a read that is on its way, and the replaced read ends at once. So wait
	// until no read of this card is left.
	do {
		await queryClient.refetchQueries({ queryKey: cardKey, exact: true }, { cancelRefetch: false });
	} while (queryClient.isFetching({ queryKey: cardKey, exact: true }) > 0);
}

/**
 * What the views of one card share, so a card that is mounted twice, or mounted again, agrees with
 * itself. A cache entry of its own, since a mutation callback outlives the view that started it.
 */
interface CommandView {
	/** The command that the card follows. */
	tracked?: string | undefined;
	/** The code of the last refusal of a confirmation. */
	rejection?: string | undefined;
	/**
	 * The card read that stood when a confirmation was answered with the uniform 404: the section
	 * stays hidden until a card read newer than it has come back. Only such a read clears it.
	 */
	goneAfter?: number | undefined;
}

function commandViewKey(workspaceSlug: string, feedbackId: string) {
	return ["own-copy-on-the-work", workspaceSlug, feedbackId] as const;
}

function patchView(queryClient: QueryClient, key: QueryKey, change: CommandView) {
	queryClient.setQueryData<CommandView>(key, (old) => ({ ...old, ...change }));
}

/**
 * The next read of a command, or none once it settled, or once the server does not know it (the
 * uniform 404). A state that this build does not know is not a settlement: the read goes on, and the
 * card read says when to stop (`quiet` below).
 */
function pollDelay(state: {
	data: CardCommand | undefined;
	error: unknown;
	dataUpdateCount: number;
}): number | false {
	if (state.data?.state === "DONE" || state.data?.state === "REFUSED") {
		return false;
	}
	if (problemStatusOf(state.error) === 404) {
		return false;
	}
	return POLL_STEPS_MS[Math.min(state.dataUpdateCount, POLL_STEPS_MS.length - 1)] ?? false;
}

const KNOWN_COMMAND_STATES: ReadonlySet<string> = new Set(["PENDING", "DONE", "REFUSED"]);

/** What the copy on the work's section needs of one piece of feedback; none when the card is not the reader's. */
export type OwnCopyOnTheWork = Pick<
	CopyOnTheWorkProps,
	"state" | "outcome" | "sending" | "commandUnknown" | "onConfirm"
>;

/**
 * The copy on the work of one piece of the reader's own feedback: its card read, and the commands
 * that act on it. A command is sent once, then read until it settles, then both cards of its copy are
 * read again; nothing is shown that a read did not return. The result is `undefined` for the uniform
 * 404, which is every feedback that has no copy for this reader.
 */
export function useOwnCopyOnTheWork(
	workspaceSlug: string,
	feedbackId: string,
): OwnCopyOnTheWork | undefined {
	const queryClient = useQueryClient();
	const cardOptions = getFeedbackCardOptions({ path: { workspaceSlug, feedbackId } });
	const card = useQuery(cardOptions);
	const viewKey = commandViewKey(workspaceSlug, feedbackId);
	const viewRead = useQuery<CommandView>({
		queryKey: viewKey,
		queryFn: skipToken,
		staleTime: Infinity,
	});
	const view: CommandView = viewRead.data ?? {};
	// Every view of this card, and every mount of it, shares the one confirmation in flight.
	const mutationKey = ["card-command", workspaceSlug, feedbackId] as const;
	const sending = useIsMutating({ mutationKey }) > 0;

	const send = useMutation({
		...sendCardCommandMutation(),
		mutationKey,
		// The callbacks hold the mutation open until this card has been read again, so no view offers
		// a command from the old read while the confirmation is on its way or has just landed. They
		// outlive the view that sent it, so they write to the shared view, not to its state.
		onSuccess: async (command) => {
			patchView(queryClient, viewKey, { tracked: command.operationId });
			await refreshCards(queryClient, workspaceSlug, cardOptions.queryKey);
		},
		onError: async (error) => {
			if (problemStatusOf(error) === 404) {
				patchView(queryClient, viewKey, {
					goneAfter: queryClient.getQueryState(cardOptions.queryKey)?.dataUpdatedAt ?? 0,
				});
			} else {
				patchView(queryClient, viewKey, { rejection: problemLabelCodeOf(error) ?? "unknown" });
			}
			// Nothing changed. The card is read again, which is the fresh preview.
			await refreshCards(queryClient, workspaceSlug, cardOptions.queryKey);
		},
	});

	// A reload resumes the command that the card says is open, and never sends it again. So does a
	// read that names another one than the last tracked: another tab started it. A confirmation that
	// is on its way names its own command once it lands.
	const open = card.data?.pendingCommand?.operationId;
	const tracked = sending ? view.tracked : (open ?? view.tracked);
	useEffect(() => {
		if (!sending && open !== undefined && open !== view.tracked) {
			patchView(queryClient, viewKey, { tracked: open });
		}
	}, [queryClient, viewKey, sending, open, view.tracked]);

	const commandOptions = getCardCommandOptions({
		path: { workspaceSlug, feedbackId, operationId: tracked ?? "" },
	});
	const lastRead = queryClient.getQueryState(commandOptions.queryKey);
	// The last read of the command had a state that this build does not know, and the card, read since,
	// no longer lists the command as open: nothing is left to wait for.
	const quiet =
		lastRead?.data !== undefined &&
		!KNOWN_COMMAND_STATES.has(lastRead.data.state) &&
		open !== tracked &&
		card.dataUpdatedAt > lastRead.dataUpdatedAt;
	const command = useQuery({
		...commandOptions,
		queryFn: tracked === undefined ? skipToken : commandOptions.queryFn,
		enabled: !quiet,
		refetchInterval: ({ state }) => pollDelay(state),
	});
	// A read of the command that the server does not know ends it, whatever an earlier read said.
	const commandGone = command.isError && problemStatusOf(command.error) === 404;
	const settled =
		!commandGone && (command.data?.state === "DONE" || command.data?.state === "REFUSED")
			? command.data
			: undefined;
	const unknownState =
		!commandGone && command.data !== undefined && !KNOWN_COMMAND_STATES.has(command.data.state);
	// A command that is gone is read for its card at each such answer. A settled one is read once for
	// its card. A state that this build does not know is read for it at each read, because the card
	// then says whether the command is still open.
	let refreshKey: string | undefined;
	if (commandGone) {
		refreshKey = `gone:${tracked ?? ""}:${command.errorUpdatedAt}`;
	} else if (settled !== undefined) {
		refreshKey = settled.operationId;
	} else if (unknownState) {
		refreshKey = `${command.data.operationId}:${command.dataUpdatedAt}`;
	}
	const refreshedFor = useRef<string>(undefined);
	useEffect(() => {
		if (refreshKey !== undefined && refreshedFor.current !== refreshKey) {
			refreshedFor.current = refreshKey;
			void refreshCards(queryClient, workspaceSlug, cardOptions.queryKey);
		}
	}, [queryClient, workspaceSlug, cardOptions.queryKey, refreshKey]);

	if (card.isError && problemStatusOf(card.error) === 404) {
		return undefined;
	}
	// Hidden until a card read that is newer than the answer has said that the reader still has it.
	if (
		(view.goneAfter !== undefined && card.dataUpdatedAt <= view.goneAfter) ||
		(commandGone && card.dataUpdatedAt < command.errorUpdatedAt)
	) {
		return undefined;
	}
	let outcome: CopyCommandOutcome | undefined;
	if (view.rejection !== undefined) {
		outcome = { kind: "rejected", code: view.rejection };
	} else if (settled?.state === "REFUSED") {
		outcome = { kind: "refused", reason: settled.reason };
	}
	return {
		state: panelState(card, (read) => ({
			status: "ready" as const,
			copy: toCopyOnTheWork(read),
		})),
		outcome,
		sending,
		commandUnknown: unknownState,
		onConfirm: (choice, revision) => {
			// `mutate` marks the mutation pending at once, so a second press in the same tick, or from
			// another view of the card, finds it.
			if (queryClient.isMutating({ mutationKey }) > 0) {
				return;
			}
			patchView(queryClient, viewKey, { tracked: undefined, rejection: undefined });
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
