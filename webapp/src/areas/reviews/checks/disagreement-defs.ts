import {
	CircleCheckIcon,
	CircleEqualIcon,
	MessageCircleQuestionIcon,
	SplitIcon,
	Undo2Icon,
} from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";

/** Where a disagreement with a Check or a Finding stands. */
export type DisagreementState = "OPEN" | "CORRECTED" | "WITHDRAWN" | "STANDS" | "CRITERION_UNCLEAR";

export const DISAGREEMENT_DEFS: StatusDefs<DisagreementState> = {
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
		description:
			"The disagreement was right. The record changed, and the earlier one no longer counts.",
	},
	WITHDRAWN: {
		label: "Withdrawn",
		icon: Undo2Icon,
		badgeVariant: "secondary",
		description: "Hephaestus took the record back. It no longer counts.",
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
