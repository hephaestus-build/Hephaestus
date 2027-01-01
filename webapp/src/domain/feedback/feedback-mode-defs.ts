import { CircleStopIcon, HandIcon, SendIcon } from "lucide-react";

import {
	FEEDBACK_MODE_DESCRIPTIONS,
	FEEDBACK_MODE_LABELS,
	type FeedbackMode,
} from "@/domain/learning/practice-feedback-mode";

import type { StatusDefs } from "@/components/patterns/status/status-def";

// Feedback-mode words are owned by lib/practice-feedback-mode; this registry supplies presentation.
export const FEEDBACK_MODE_DEFS: StatusDefs<FeedbackMode> = {
	OFF: {
		label: FEEDBACK_MODE_LABELS.OFF,
		icon: CircleStopIcon,
		badgeVariant: "secondary",
		description: FEEDBACK_MODE_DESCRIPTIONS.OFF,
	},
	ON_REQUEST: {
		label: FEEDBACK_MODE_LABELS.ON_REQUEST,
		icon: HandIcon,
		badgeVariant: "outline",
		description: FEEDBACK_MODE_DESCRIPTIONS.ON_REQUEST,
	},
	AUTOMATIC: {
		label: FEEDBACK_MODE_LABELS.AUTOMATIC,
		icon: SendIcon,
		badgeVariant: "success",
		description: FEEDBACK_MODE_DESCRIPTIONS.AUTOMATIC,
	},
};
