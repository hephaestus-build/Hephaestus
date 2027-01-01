import { Archive, CircleCheck, CircleDashed } from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";
import { capitalise } from "@/lib/text";

import type { LearningKind, LearningState } from "./learning-api";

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
export function learningKindName(kind: LearningKind): string {
	if (kind === "COMPETENCY") {
		return "Competency";
	}
	return kind === "PRACTICE" ? "Practice" : capitalise(kind.toLowerCase().replaceAll("_", " "));
}
