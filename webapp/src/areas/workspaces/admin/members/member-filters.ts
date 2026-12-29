export const memberFilters = [
	"NOT_SIGNED_IN",
	"OUTSIDE_REVIEW_SCOPE",
	"NO_AI",
	"IN_HOUSE_ONLY",
	"CLOUD",
	"UNANSWERED",
] as const;
export type MemberFilter = (typeof memberFilters)[number];
