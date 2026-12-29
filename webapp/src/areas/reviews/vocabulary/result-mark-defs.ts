import { BadgeCheckIcon, CircleSlashIcon } from "lucide-react";

import type { ResultMark } from "@/api/types.gen";

import type { StatusDef } from "@/components/patterns/status/status-def";

export type ResultMarkKind = ResultMark["kind"];

// Accepted marks cannot override Incorrect.
export const RESULT_MARK_DEFS: Record<ResultMarkKind, StatusDef & { note: string }> = {
	INCORRECT: {
		label: "Marked incorrect",
		icon: CircleSlashIcon,
		badgeVariant: "destructive",
		description:
			"A workspace admin marked this result incorrect. Its pending feedback stops and posted comments on the work are retracted.",
		note: "An unmarked result hasn’t necessarily been verified.",
	},
	ACCEPTED: {
		label: "Marked accepted",
		icon: BadgeCheckIcon,
		badgeVariant: "success",
		description:
			"A workspace admin accepted this result. It records the review’s quality and changes no feedback.",
		note: "Accepted results leave the open lists. Acceptance doesn’t change any outcome.",
	},
};

export const RESULT_MARK_ACTIONS: Record<ResultMarkKind, string> = {
	INCORRECT: "Mark incorrect",
	ACCEPTED: "Mark accepted",
};

export const REMOVE_MARK_ACTION = "Remove mark";
