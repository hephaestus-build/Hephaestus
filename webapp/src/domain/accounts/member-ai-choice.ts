import { CircleOffIcon, CloudIcon, HouseIcon } from "lucide-react";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";

export type MemberAiChoice = NonNullable<WorkspaceOnboarding["aiChoice"]>;

/**
 * The date of the words that a person reads when they make their AI choice: the definitions below,
 * `AiChoiceField`, `AiChoiceSection` and `WorkspaceOnboardingPage`. The server records it with each
 * answer. Change any of those words, and this becomes the date of the change.
 */
export const AI_CHOICE_WORDING_VERSION = "2026-12-28";

export const MEMBER_AI_CHOICE_DEFS: StatusDefs<MemberAiChoice> = {
	IN_HOUSE_ONLY: {
		label: "In-house",
		icon: HouseIcon,
		badgeVariant: "secondary",
		description: "Only models your organization runs. Without one, your work gets no review.",
	},
	CLOUD: {
		label: "Cloud",
		icon: CloudIcon,
		badgeVariant: "secondary",
		description: "In-house models, or a cloud provider that receives your questions and work.",
	},
	NO_AI: {
		label: "No AI",
		icon: CircleOffIcon,
		badgeVariant: "secondary",
		description: "No answers and no reviews of your work. You can still read past feedback.",
	},
};

export function memberAiChoiceTitle(choice: MemberAiChoice): string {
	return definitionFor(MEMBER_AI_CHOICE_DEFS, choice).label;
}
