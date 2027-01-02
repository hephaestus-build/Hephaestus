import type { JourneyCost } from "./journey-cost.ts";

/**
 * What each journey costs today. Lower a number when a change saves it; raise one only as a decision
 * the review of that change can see. `rounds` tracks the wall-clock cost of a cold load: each round is
 * a network round trip the reader waits for before the page shows its content.
 */
export const budgets = {
	profile: {
		reads: [
			"GET /user",
			"GET /user/restore-notice",
			"GET /w/learning/outcomes",
			"GET /w/members/me",
			"GET /w/mentoring/conversations/main",
			"GET /w/onboarding/me",
			"GET /w/plans/goals",
			"GET /w/practices/feedback/practice-page",
			"GET /w/reviews/questions?work=MINE&days=90",
			"GET /w/reviews/readiness",
			"GET /w/tools",
			"GET /workspaces",
		],
		rounds: 4,
		moved: ["page"],
	},
	askHephaestus: {
		reads: [
			"GET /user",
			"GET /user/restore-notice",
			"GET /w/members/me",
			"GET /w/mentoring/conversations/main",
			"GET /w/mentoring/conversations/main/entries",
			"GET /w/onboarding/me",
			"GET /w/tools",
			"GET /workspaces",
		],
		rounds: 4,
		moved: ["page"],
	},
	feedbackList: {
		reads: [
			"GET /user",
			"GET /user/restore-notice",
			"GET /w/learning/entries",
			"GET /w/members/me",
			"GET /w/onboarding/me",
			"GET /w/practices/reviews/feedback?size=25&page=0",
			"GET /w/practices/reviews/tab-counts",
			"GET /w/tools",
			"GET /workspaces",
		],
		rounds: 4,
		moved: [],
	},
	profileToAsk: {
		reads: ["GET /w/mentoring/conversations/main/entries"],
		rounds: 1,
		moved: [],
	},
} satisfies Record<string, JourneyCost>;
