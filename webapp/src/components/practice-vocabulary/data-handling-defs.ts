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
} from "@/components/common/status-def";

import type { LlmModel, WorkspaceOnboarding } from "@/api/types.gen";
import type { Fact } from "@/areas/accounts/auth/FactList";

export type DataHandlingTier = LlmModel["dataHandlingTier"];
export type OperatedBy = NonNullable<LlmModel["operatedBy"]>;
export type MemberAiChoice = NonNullable<WorkspaceOnboarding["aiChoice"]>;

export interface DataHandlingDef extends StatusDef {
	facts: readonly Fact[];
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
 * The rows every answer is compared on, in the order the cards show them. An answer sets which
 * models may handle a member's work, not which one runs or how well: both answers that permit AI can
 * reach the same in-house model. So no row ranks model size, quality or speed.
 */
export const MEMBER_AI_CHOICE_DIMENSIONS = [
	"AI help",
	"Your own questions use",
	"Your own questions go to",
] as const;
export type MemberAiChoiceDimension = (typeof MEMBER_AI_CHOICE_DIMENSIONS)[number];

export interface MemberAiChoiceFact {
	tone: "pro" | "caveat" | "con" | "none";
	text: string;
	/** The words for one workspace that has no conversation model ready, where `text` would promise Hephaestus. */
	withoutConversation?: string;
}

export interface MemberAiChoiceDef extends StatusDef {
	facts: Record<MemberAiChoiceDimension, MemberAiChoiceFact>;
	ceiling: DataHandlingTier | null;
}

/**
 * The version of the words that a person reads when they make their AI choice: the definitions below,
 * the cards (`AiChoiceCards`), and the text around them in User settings (`AiChoiceSection`) and on a
 * workspace's setup page (`WorkspaceOnboardingPage`). Each saved choice carries it, so the release that published this
 * version shows what the person saw. Change any of those words, and this becomes the date of the
 * change.
 */
export const AI_CHOICE_WORDING_VERSION = "2026-12-23";

export const MEMBER_AI_CHOICE_DEFS: Record<MemberAiChoice, MemberAiChoiceDef> = {
	IN_HOUSE_ONLY: {
		label: "In-house",
		icon: HouseIcon,
		badgeVariant: "secondary",
		description: "Models your organization runs",
		facts: {
			"AI help": {
				tone: "pro",
				text: "Feedback and conversations",
				withoutConversation: "Practice feedback where set up",
			},
			"Your own questions use": { tone: "pro", text: "Only in-house models" },
			"Your own questions go to": { tone: "pro", text: "Only your organization" },
		},
		ceiling: "IN_HOUSE",
	},
	CLOUD: {
		label: "Cloud",
		icon: CloudIcon,
		badgeVariant: "secondary",
		description: "Adds models from cloud providers",
		facts: {
			"AI help": {
				tone: "pro",
				text: "Feedback and conversations",
				withoutConversation: "Practice feedback where set up",
			},
			"Your own questions use": { tone: "pro", text: "In-house and cloud models" },
			"Your own questions go to": { tone: "caveat", text: "Your organization or a cloud provider" },
		},
		ceiling: "CLOUD",
	},
	NO_AI: {
		label: "No AI",
		icon: CircleOffIcon,
		badgeVariant: "secondary",
		description: "Hephaestus without AI",
		facts: {
			// Not "no feedback": what AI produced earlier stays readable.
			"AI help": { tone: "con", text: "No new AI requests" },
			"Your own questions use": { tone: "none", text: "None" },
			"Your own questions go to": { tone: "pro", text: "Nowhere" },
		},
		ceiling: null,
	},
};

export function memberAiChoiceTitle(choice: MemberAiChoice): string {
	return definitionFor(MEMBER_AI_CHOICE_DEFS, choice).label;
}
