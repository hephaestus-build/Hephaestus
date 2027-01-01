import { Archive, CircleCheck, CircleDashed } from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";

import type { LearningState } from "./learning-api";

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
