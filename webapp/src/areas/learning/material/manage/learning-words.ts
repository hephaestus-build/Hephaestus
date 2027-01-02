import { Archive, CircleCheck, CircleDashed } from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";
import { andList, capitalise, countOf } from "@/lib/text";

import type { LearningRef, LearningState, ManagedEntry } from "./learning-api";

/** The Manage pages show the badge of a state that hides an entry from members, and none for `ACTIVE`. */
export const LEARNING_STATE_DEFS: StatusDefs<LearningState> = {
	DRAFT: {
		label: "Not published",
		icon: CircleDashed,
		badgeVariant: "secondary",
		description: "Only workspace admins see it. Publish its draft to show it to members.",
	},
	ACTIVE: {
		label: "In use",
		icon: CircleCheck,
		badgeVariant: "outline",
		description: "Members see it on Learning.",
	},
	ARCHIVED: {
		label: "Archived",
		icon: Archive,
		badgeVariant: "warning",
		description:
			"Members no longer see it on Learning. An earlier Check or Finding that names it still opens it.",
	},
};

/** "Competency" or "Practice". A kind that this build does not name shows by its name. */
export function learningKindName(kind: string): string {
	if (kind === "COMPETENCY") {
		return "Competency";
	}
	return kind === "PRACTICE" ? "Practice" : capitalise(kind.toLowerCase().replaceAll("_", " "));
}

const isInUse = ({ state }: LearningRef) => state === "ACTIVE";

/** What the entry is and where it stands. Members find only an entry in use. */
export function learningPlace(entry: ManagedEntry): string {
	if (entry.kind === "COMPETENCY") {
		return `Competency with ${countOf(entry.material.length, "practice", "practices")}.`;
	}
	const kind = learningKindName(entry.kind);
	const place =
		entry.competencies.length === 0
			? `${kind} under no competency.`
			: `${kind} under ${andList.format(entry.competencies.map(({ name }) => name))}.`;
	// Members see material under Other while none of its competencies is in use.
	return isInUse(entry) && !entry.competencies.some(isInUse)
		? `${place} Members find it under Other.`
		: place;
}

/** The competencies of a workspace in its order. */
export function competenciesOf(entries: readonly ManagedEntry[]): ManagedEntry[] {
	return entries
		.filter(({ kind }) => kind === "COMPETENCY")
		.sort((a, b) => (a.position ?? 0) - (b.position ?? 0));
}
