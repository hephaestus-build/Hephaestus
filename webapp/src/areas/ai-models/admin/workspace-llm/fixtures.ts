import type { ModelAssignment, AvailableLlmModel } from "@/api/types.gen";

const CONVERSATION_SERVED_ALONE = {
	IN_HOUSE: ["IN_HOUSE", "CLOUD"],
	CLOUD: ["CLOUD"],
	UNDECLARED: [],
} as const satisfies Record<ModelAssignment["dataHandlingTier"], ModelAssignment["servedTiers"]>;

/**
 * The members one ready assignment serves when it is the only one of its purpose, as the server
 * reports it: a review assignment serves every member, except that only an In-house one serves the
 * members who chose In-house. A conversation one serves only the choices within its tier.
 */
export function servedAlone(
	purpose: ModelAssignment["purpose"],
	tier: ModelAssignment["dataHandlingTier"],
): ModelAssignment["servedTiers"] {
	if (purpose === "CONVERSATION") {
		return [...CONVERSATION_SERVED_ALONE[tier]];
	}
	return tier === "IN_HOUSE" ? ["IN_HOUSE", "CLOUD", "UNDECLARED"] : ["CLOUD", "UNDECLARED"];
}

export const mockAvailableModels: AvailableLlmModel[] = [
	{
		dataHandlingTier: "CLOUD",
		id: 1,
		scope: "SHARED",
		displayName: "GPT-5",
		connectionDisplayName: "OpenAI production",
		brand: "OPENAI",
		purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
		pricingMode: "PRICED",
		per1mInputUsd: 3,
		per1mOutputUsd: 15,
		reasoningEffort: "MEDIUM",
	},
	{
		dataHandlingTier: "IN_HOUSE",
		id: 2,
		scope: "SHARED",
		displayName: "Local Llama (self-hosted)",
		connectionDisplayName: "On-prem GPU",
		brand: "META",
		purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
		pricingMode: "NO_CHARGE",
	},
	{
		dataHandlingTier: "UNDECLARED",
		id: 10,
		scope: "WORKSPACE",
		displayName: "My OpenAI key",
		connectionDisplayName: "My provider",
		brand: "OPENAI",
		purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
		pricingMode: "UNPRICED",
		reasoningEffort: "MEDIUM",
	},
];
