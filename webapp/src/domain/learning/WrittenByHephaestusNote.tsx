import { cn } from "cn";

export interface WrittenByHephaestusNoteProps {
	className?: string;
}

/** The words of the AI label, also quoted by the user docs. */
export const WRITTEN_BY_HEPHAESTUS = "Written by Hephaestus, an AI system. It can be wrong.";

/**
 * The AI label under text that Hephaestus wrote: "Written by Hephaestus, an AI system. It can be wrong."
 *
 * **Use it** under each Check, Problem and piece of feedback, on the developer's pages and in practice reviews.
 * **Not for** an answer in the conversation: `MessageAttribution` labels that. Not for text that a person wrote.
 *
 * It is a sentence, not a badge: one value for every text is not a status. It names the system, not a
 * model, because a workflow can decide a Check in its own code, and no Check records which. It has no
 * data, so it has no loading or error state.
 */
export function WrittenByHephaestusNote({ className }: WrittenByHephaestusNoteProps) {
	return <p className={cn("text-xs text-muted-foreground", className)}>{WRITTEN_BY_HEPHAESTUS}</p>;
}
