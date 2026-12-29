import { FlaskConical, FlaskConicalOff, Hourglass, MessageCircleOff } from "lucide-react";

import type { PracticeTrialState } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/**
 * Whether what a saved practice text checks was tried on real work, and whether a trial gave an
 * answer (ADR 0118). Nothing but an answer ends the warning, and no state stops an admin from using
 * the text.
 */
export const PRACTICE_TRIAL_STATE_DEFS: StatusDefs<PracticeTrialState> = {
	NOT_TRIED: {
		label: "Not tried",
		icon: FlaskConicalOff,
		badgeVariant: "warning",
		description: "Nobody has tried this on real work yet.",
	},
	RUNNING: {
		label: "Trial running",
		icon: Hourglass,
		badgeVariant: "secondary",
		description: "A trial is running. No trial has given an answer yet.",
	},
	NO_ANSWER: {
		label: "Tried, no answer",
		icon: MessageCircleOff,
		badgeVariant: "warning",
		description: "This was tried on real work, but no trial gave an answer.",
	},
	ANSWERED: {
		label: "Tried, with an answer",
		icon: FlaskConical,
		badgeVariant: "outline",
		description: "A trial on real work gave an answer.",
	},
};
