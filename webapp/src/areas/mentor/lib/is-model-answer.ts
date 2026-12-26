import type { ConversationEntry } from "@/api/types.gen";

/** A system message outside a turn is a date line. Every part of a recap belongs to its turn. */
export function isModelAnswer(
	entry: Pick<ConversationEntry, "kind" | "surface" | "turnId">,
): boolean {
	return entry.kind === "ANSWER" && (entry.surface !== "SYSTEM" || entry.turnId !== undefined);
}
