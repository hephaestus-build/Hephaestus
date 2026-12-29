import { EyeIcon, EyeOffIcon } from "lucide-react";

import type { FeedbackDecision } from "@/api/types.gen";

import type { StatusDefs } from "@/components/patterns/status/status-def";

export type FeedbackDecisionAction = FeedbackDecision["action"];
export type FeedbackDecisionReason = NonNullable<FeedbackDecision["reasonCode"]>;

// Decisions append to history; withdrawal and restoration cannot erase a posted copy.
export const FEEDBACK_DECISION_DEFS: StatusDefs<FeedbackDecisionAction> = {
	WITHDRAW: {
		label: "Withdrawn",
		icon: EyeOffIcon,
		badgeVariant: "warning",
		description:
			"A workspace admin withdrew this feedback. Copies already posted keep their receipts.",
	},
	RESTORE: {
		label: "Restored",
		icon: EyeIcon,
		badgeVariant: "secondary",
		description:
			"A workspace admin restored withdrawn feedback. It is sent again only after every check passes.",
	},
};

// Cover the generated reason union so added reasons cannot reach admins as raw codes.
const FEEDBACK_DECISION_REASON_LABELS: Record<FeedbackDecisionReason, string> = {
	INCORRECT: "Incorrect",
	MISSING_CONTEXT: "Missing important context",
	UNHELPFUL: "Not useful to the developer",
	DUPLICATE: "Already covered elsewhere",
	INAPPROPRIATE_LOCATION: "Wrong place for this feedback",
	OTHER: "Something else",
};

export function feedbackDecisionReasonLabel(reason: FeedbackDecisionReason): string {
	return FEEDBACK_DECISION_REASON_LABELS[reason];
}
