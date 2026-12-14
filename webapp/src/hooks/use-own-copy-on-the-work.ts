import {
	type QueryClient,
	skipToken,
	useMutation,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";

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

async function refreshCards(queryClient: QueryClient, workspaceSlug: string) {
	return invalidateWorkspaceReads(queryClient, workspaceSlug, CARD_READS);
}

/**
 * The next read of a command, or none once it settled. A state that this build does not know ends
 * the polling as well: the card read that follows says what is true. A command that the server does
 * not know, the uniform 404, ends it too.
 */
function pollDelay(state: {
	data: CardCommand | undefined;
	error: unknown;
	dataUpdateCount: number;
}): number | false {
	if (state.data !== undefined && state.data.state !== "PENDING") {
		return false;
	}
	if (problemStatusOf(state.error) === 404) {
		return false;
	}
	return POLL_STEPS_MS[Math.min(state.dataUpdateCount, POLL_STEPS_MS.length - 1)] ?? false;
}

/** What the copy on the work's section needs of one piece of feedback; none when the card is not the reader's. */
export type OwnCopyOnTheWork = Pick<CopyOnTheWorkProps, "state" | "outcome" | "onConfirm">;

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
	const card = useQuery(getFeedbackCardOptions({ path: { workspaceSlug, feedbackId } }));
	const [tracked, setTracked] = useState<string>();
	const [rejection, setRejection] = useState<string>();
	// Synchronous, since a second press lands before the state of the first has rendered.
	const sending = useRef(false);

	// A reload resumes the command that the card says is open, and never sends it again. Latched, so
	// that its outcome stays after the card has left its pending state.
	const open = card.data?.pendingCommand?.operationId;
	if (tracked === undefined && open !== undefined) {
		setTracked(open);
	}

	const send = useMutation({
		...sendCardCommandMutation(),
		onSuccess: (command) => {
			setTracked(command.operationId);
			void refreshCards(queryClient, workspaceSlug);
		},
		onError: (error) => {
			setRejection(problemLabelCodeOf(error) ?? "unknown");
			// Nothing changed. The card is read again, which is the fresh preview.
			void refreshCards(queryClient, workspaceSlug);
		},
		onSettled: () => {
			sending.current = false;
		},
	});

	const commandOptions = getCardCommandOptions({
		path: { workspaceSlug, feedbackId, operationId: tracked ?? "" },
	});
	const command = useQuery({
		...commandOptions,
		queryFn: tracked === undefined ? skipToken : commandOptions.queryFn,
		refetchInterval: ({ state }) => pollDelay(state),
	});
	const settled = command.data?.state === "PENDING" ? undefined : command.data;
	const settledId = settled?.operationId;
	const refreshedFor = useRef<string>(undefined);
	useEffect(() => {
		if (settledId !== undefined && refreshedFor.current !== settledId) {
			refreshedFor.current = settledId;
			void refreshCards(queryClient, workspaceSlug);
		}
	}, [queryClient, workspaceSlug, settledId]);

	if (card.isError && problemStatusOf(card.error) === 404) {
		return undefined;
	}
	let outcome: CopyCommandOutcome | undefined;
	if (rejection !== undefined) {
		outcome = { kind: "rejected", code: rejection };
	} else if (settled?.state === "REFUSED") {
		outcome = { kind: "refused", reason: settled.reason };
	}
	return {
		state: panelState(card, (read) => ({
			status: "ready" as const,
			copy: toCopyOnTheWork(read),
		})),
		outcome,
		onConfirm: (choice, revision) => {
			if (sending.current) {
				return;
			}
			sending.current = true;
			setRejection(undefined);
			setTracked(undefined);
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
