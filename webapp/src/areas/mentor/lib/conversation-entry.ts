import { z } from "zod";

import { isRecord } from "@/lib/is-record";

import type {
	Conversation,
	ConversationEntry,
	ConversationRead,
	ConversationTurn,
	ConversationTurnRequest,
} from "@/api/types.gen";
import {
	zConversation,
	zConversationEntry,
	zConversationRead,
	zConversationTurn,
	zConversationTurnRequest,
	zConversationVoteRequest,
} from "@/api/zod.gen";

export type ConversationLiveEvent =
	| { type: "snapshot"; conversation: Conversation }
	| { type: "turn"; turn: ConversationTurn }
	| { type: "entry"; entry: ConversationEntry }
	| { type: "read"; read: ConversationRead };

function parseJson(data: string): unknown {
	try {
		return JSON.parse(data);
	} catch {
		return undefined;
	}
}

/**
 * One named event of `GET /conversation/events`, or `undefined` when its payload does not match.
 * An `EventSource` bypasses the SDK, so the generated schemas check each payload.
 */
export function parseLiveEvent(type: string, data: string): ConversationLiveEvent | undefined {
	const decoded = parseJson(data);
	switch (type) {
		case "snapshot": {
			const parsed = zConversation.safeParse(decoded);
			return parsed.success ? { type, conversation: parsed.data } : undefined;
		}
		case "turn": {
			const parsed = zConversationTurn.safeParse(decoded);
			return parsed.success ? { type, turn: parsed.data } : undefined;
		}
		case "entry": {
			const parsed = zConversationEntry.safeParse(decoded);
			return parsed.success ? { type, entry: parsed.data } : undefined;
		}
		case "read": {
			const parsed = zConversationRead.safeParse(decoded);
			return parsed.success ? { type, read: parsed.data } : undefined;
		}
		default: {
			return undefined;
		}
	}
}

/** The mutation cache types every mutation's variables as `unknown`, so a pending message is read back here. */
export function turnRequestOf(variables: unknown): ConversationTurnRequest | undefined {
	const parsed = z.object({ body: zConversationTurnRequest }).safeParse(variables);
	return parsed.success ? parsed.data.body : undefined;
}

const zVoteCast = z.object({
	entryId: z.string(),
	/** `null` clears the vote. */
	vote: zConversationVoteRequest.shape.vote.nullable(),
});

/** A vote the developer casts on one message. */
export type VoteCast = z.infer<typeof zVoteCast>;

/** A vote that is still on its way, read back from the mutation cache. */
export function voteCastOf(variables: unknown): VoteCast | undefined {
	return zVoteCast.safeParse(variables).data;
}

/**
 * A message the developer sent that the server has not stored yet. `failed` keeps the words on
 * screen with the reason, so a retry sends them again under the same `requestId` and never asks
 * twice.
 */
export type PendingMessage = {
	requestId: string;
	text: string;
	parentEntryId?: string;
	createdAt: Date;
} & ({ status: "sending" } | { status: "failed"; reason: string });

/** A system message outside a turn is a date line. Every part of a recap belongs to its turn. */
export function isModelAnswer(
	entry: Pick<ConversationEntry, "kind" | "surface" | "turnId">,
): boolean {
	return entry.kind === "ANSWER" && (entry.surface !== "SYSTEM" || entry.turnId !== undefined);
}

/** An erased system message still opens the replies that outlive it. */
export function isRemovedEntry(
	entry: Pick<ConversationEntry, "kind" | "deleted" | "surface" | "thread">,
): boolean {
	return (
		entry.deleted &&
		entry.kind === "ANSWER" &&
		!(entry.surface === "SYSTEM" && (entry.thread?.replyCount ?? 0) > 0)
	);
}

/** The time a pending read request asks the server to mark, read back from the mutation cache. */
export function readAtOf(variables: unknown): Date | undefined {
	if (!isRecord(variables) || !isRecord(variables.body)) {
		return undefined;
	}
	const { at } = variables.body;
	return at instanceof Date ? at : undefined;
}
