import {
	Building2Icon,
	CircleHelpIcon,
	CircleOffIcon,
	CloudIcon,
	EyeIcon,
	HandshakeIcon,
	HouseIcon,
	LockIcon,
} from "lucide-react";
import {
	UNKNOWN_STATUS_DEF,
	definitionFor,
	type StatusDef,
	type StatusDefs,
	statusValues,
} from "@/components/patterns/status/status-def";

import type { LlmModel, WorkspaceOnboarding } from "@/api/types.gen";

export type DataHandlingTier = LlmModel["dataHandlingTier"];
export type OperatedBy = NonNullable<LlmModel["operatedBy"]>;
export type MemberAiChoice = NonNullable<WorkspaceOnboarding["aiChoice"]>;

export interface DataHandlingDef extends StatusDef {
	facts: readonly { icon: StatusDef["icon"]; term: string; detail: string }[];
}

export const UNKNOWN_DATA_HANDLING_DEF: DataHandlingDef = { ...UNKNOWN_STATUS_DEF, facts: [] };

export const DATA_HANDLING_DEFS: Record<DataHandlingTier, DataHandlingDef> = {
	IN_HOUSE: {
		label: "In-house",
		icon: HouseIcon,
		badgeVariant: "secondary",
		description: "Runs on systems your organization operates.",
		facts: [
			{ icon: Building2Icon, term: "Operated by", detail: "Your organization." },
			{
				icon: LockIcon,
				term: "Where it goes",
				detail: "Processed on systems your organization operates.",
			},
		],
	},
	CLOUD: {
		label: "Cloud",
		icon: CloudIcon,
		badgeVariant: "secondary",
		description: "A provider configured by your organization handles AI requests.",
		facts: [
			{
				icon: HandshakeIcon,
				term: "Operated by",
				detail: "A provider configured by your organization.",
			},
			{
				icon: EyeIcon,
				term: "Kept and read",
				detail: "Provider retention and access depend on its terms.",
			},
		],
	},
	UNDECLARED: {
		label: "Not declared",
		icon: CircleHelpIcon,
		badgeVariant: "warning",
		description: "An admin has not declared who operates this model.",
		facts: [],
	},
};

export const DATA_HANDLING_TIERS = statusValues(DATA_HANDLING_DEFS);

/** Client twin of the server's `DataHandlingFacts.tier()`, for the live form preview. */
export function deriveDataHandlingTier(operatedBy: OperatedBy | undefined): DataHandlingTier {
	if (operatedBy === undefined) {
		return "UNDECLARED";
	}
	return operatedBy === "OWN_ORGANISATION" ? "IN_HOUSE" : "CLOUD";
}

export const OPERATED_BY_DEFS: StatusDefs<OperatedBy> = {
	OWN_ORGANISATION: {
		label: "Your organization",
		icon: Building2Icon,
		badgeVariant: "secondary",
		description: "Systems your organization runs.",
	},
	PROVIDER: {
		label: "A provider",
		icon: HandshakeIcon,
		badgeVariant: "secondary",
		description: "A provider configured by your organization.",
	},
};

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
