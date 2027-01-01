import { capitalise } from "@/lib/text";

/** A competency or a piece of learning material, as another one names it. */
export interface EntryRef {
	key: string;
	/** `COMPETENCY`, `PRACTICE`, or a kind that a newer server added. */
	kind: string;
	name: string;
}

const KIND_LABELS: Record<string, string> = { COMPETENCY: "Competency", PRACTICE: "Practice" };

/** What a screen calls a kind. A kind that this build does not know shows by its own name. */
export function kindLabel(kind: string): string {
	return KIND_LABELS[kind] ?? capitalise(kind.toLowerCase().replaceAll("_", " "));
}
