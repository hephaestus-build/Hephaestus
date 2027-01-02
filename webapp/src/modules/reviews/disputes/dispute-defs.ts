import {
	CircleCheckIcon,
	CircleEqualIcon,
	MessageCircleQuestionIcon,
	SplitIcon,
	Undo2Icon,
} from "lucide-react";

import type { DisputeAbout, DisputeDecision } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/** The limit on DisputeRequest.reason and DisputeDecisionRequest.reason. */
export const REASON_MAX_LENGTH = 4000;

/** After "disputed". */
export const DISPUTE_ABOUT: Record<DisputeAbout, string> = {
	ANSWER: "the answer",
	CRITERION: "the question",
	COVERAGE: "what was looked at",
	PERSON: "who is named",
	CLAIM: "the Finding",
	EVIDENCE: "the evidence",
};

/** Where a dispute with a Check or a Finding stands. A Check is corrected, never withdrawn. */
export type DisputeState = "OPEN" | DisputeDecision;

export const DISPUTE_DEFS: StatusDefs<DisputeState> = {
	OPEN: {
		label: "Open",
		icon: MessageCircleQuestionIcon,
		badgeVariant: "secondary",
		description: "Nobody has decided it yet. Until then, the record counts as before.",
	},
	CORRECTED: {
		label: "Corrected",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The dispute was right. The record changed, and the earlier one no longer counts.",
	},
	WITHDRAWN: {
		label: "Withdrawn",
		icon: Undo2Icon,
		badgeVariant: "secondary",
		description: "Hephaestus took the Finding back. It no longer counts.",
	},
	STANDS: {
		label: "Stands",
		icon: CircleEqualIcon,
		badgeVariant: "outline",
		description: "The record stays as it is. The reason is given with the decision.",
	},
	CRITERION_UNCLEAR: {
		label: "Question was unclear",
		icon: SplitIcon,
		badgeVariant: "outline",
		description:
			"The question can be read both ways, so both readings are kept. This case is used to make the question clearer.",
	},
};
