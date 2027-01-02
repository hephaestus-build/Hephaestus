import type { LucideIcon } from "lucide-react";
import type { LearningType } from "@/api/types.gen";

import { entryIcon, entryLabel } from "@/domain/learning/learning-entry";
import { durationText } from "@/lib/dates";

const PLURALS: Partial<Record<string, string>> = {
	COMPETENCY: "Competencies",
	LEARNING_OUTCOME: "Learning outcomes",
	ACTIVITY: "Activities",
	PRACTICE: "Practices",
	GUIDE: "Guides",
	EXAMPLE: "Examples",
	CASE: "Cases",
} satisfies Record<LearningType, string>;

/** What a screen calls a type. One that a newer server added shows by its own name. */
export const typeName = (type: string) => entryLabel({ kind: type, type });

/** The heading above entries of one type. */
export const typePlural = (type: string) => PLURALS[type] ?? typeName(type);

/** The name of a type inside a sentence: "this practice". */
export const typeNoun = (type: string) => typeName(type).toLowerCase();

export const typeIcon = (type: string): LucideIcon => entryIcon({ kind: type, type });

/** "10 min", "1 h 30 min". */
export const minutesText = (minutes: number) => durationText(minutes * 60);

/** Whether each word of the search stands in one of the texts, in any order. */
export function findsAll(search: string, texts: readonly string[]): boolean {
	const text = texts.join("\n").toLocaleLowerCase();
	return search
		.toLocaleLowerCase()
		.split(/\s+/u)
		.every((word) => text.includes(word));
}
