import {
	CircleHelpIcon,
	CheckIcon,
	ClockIcon,
	EyeIcon,
	FileDiffIcon,
	type LucideIcon,
} from "lucide-react";
import type { Reviewer } from "@/api/types.gen";
import type { ActivityTone } from "./activity-tones";

export type ReviewerState = Reviewer["state"];

interface ReviewerStateDef {
	icon: LucideIcon;
	tone: ActivityTone;
	/** Where the review stands, after the reviewer's name: "Bob Brenner approved". */
	label: string;
}

export const UNKNOWN_REVIEWER_STATE_DEF: ReviewerStateDef = {
	icon: CircleHelpIcon,
	tone: "muted",
	label: "has an unknown review state",
};

/** A reviewer’s last recorded response is independent of the overall decision. */
export const REVIEWER_STATE_DEFS = {
	CHANGES_REQUESTED: {
		icon: FileDiffIcon,
		tone: "danger",
		label: "requested changes",
	},
	APPROVED: {
		icon: CheckIcon,
		tone: "success",
		label: "approved",
	},
	COMMENTED: {
		icon: EyeIcon,
		tone: "muted",
		label: "commented",
	},
	REQUESTED: {
		icon: ClockIcon,
		tone: "attention",
		label: "review requested",
	},
} as const satisfies Record<ReviewerState, ReviewerStateDef>;
