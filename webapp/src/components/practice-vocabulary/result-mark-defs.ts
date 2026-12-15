import { BadgeCheckIcon, CircleSlashIcon } from "lucide-react";

import type { ResultMark } from "@/api/types.gen";

import type { StatusDef } from "@/components/common/status-def";

export type ResultMarkKind = ResultMark["kind"];

// Accepted marks cannot override Incorrect; developer disagreement belongs to feedback responses.
export const RESULT_MARK_DEFS: Record<ResultMarkKind, StatusDef & { note: string }> = {
	INCORRECT: {
		label: "Marked incorrect",
		icon: CircleSlashIcon,
		badgeVariant: "destructive",
		description:
			"A workspace admin marked this observation incorrect. Its pending feedback stops and posted comments on the work are retracted.",
		note: "Only observations an admin found wrong are marked. An unmarked one is not confirmed correct.",
	},
	ACCEPTED: {
		label: "Marked accepted",
		icon: BadgeCheckIcon,
		badgeVariant: "success",
		description:
			"A workspace admin accepted this observation. It records the review’s quality and changes no feedback.",
		note: "Accepted observations leave the open lists. Acceptance does not change any outcome.",
	},
};

export const RESULT_MARK_ACTIONS: Record<ResultMarkKind, string> = {
	INCORRECT: "Mark incorrect",
	ACCEPTED: "Mark accepted",
};

export const REMOVE_MARK_ACTION = "Remove mark";
