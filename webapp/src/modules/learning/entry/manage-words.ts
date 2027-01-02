import { Archive, CircleCheck, CircleDashed } from "lucide-react";
import type { LearningState, ManagedLearningEntry } from "@/api/types.gen";

import type { StatusDefs } from "@/components/patterns/status/status-def";
import { andList } from "@/lib/text";

import { typeName } from "./entry-words";
import { helpsWithNothing } from "./what-helps";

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
			"Members no longer see it on Learning. An earlier Check, Finding or goal that names it still opens it.",
	},
};

/** What the entry is and what it helps with. */
export function entryPlace({ type, helpsWith }: ManagedLearningEntry): string {
	const name = typeName(type);
	if (helpsWithNothing(type)) {
		return `${name}.`;
	}
	return helpsWith.length === 0
		? `${name} that helps with nothing yet.`
		: `${name} that helps with ${andList.format(helpsWith.map((entry) => entry.name))}.`;
}
