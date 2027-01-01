import type { PracticeGroupStanding, PracticeStanding } from "@/api/types.gen";

/**
 * The name of each standing, as its badge shows it and a sentence about a change of standing
 * says it. The standing registry of Reviews owns the rest of each standing's words.
 */
export const STANDING_LABEL = {
	DEVELOPING: "Needs attention",
	MIXED: "Mixed feedback",
	STRENGTH: "Going well",
	NO_OPPORTUNITY: "No standing yet",
	NOT_OBSERVED: "No standing yet",
} as const satisfies Record<PracticeGroupStanding["standing"], string>;

/** The name of each trend, as its chip shows it and a sentence about a change of trend says it. */
export const TREND_LABEL = {
	IMPROVING: "Met more often",
	DECLINING: "Met less often",
	UNCERTAIN: "No clear direction",
	INSUFFICIENT_EVIDENCE: "Not enough to compare",
} as const satisfies Record<NonNullable<PracticeStanding["direction"]>, string>;
