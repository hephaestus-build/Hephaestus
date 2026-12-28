import type { JourneyCost } from "./journey-cost.ts";

/**
 * What each journey costs today. Lower a number when a change saves it; raise one only as a decision
 * the review of that change can see. `rounds` tracks the wall-clock cost of a cold load: each round is
 * a network round trip the reader waits for before the page shows its content.
 */
export const budgets = {
	practiceProfile: {
		reads: [
			"GET /user",
			"GET /user/features",
			"GET /user/restore-notice",
			"GET /w/conversation",
			"GET /w/members/me",
			"GET /w/onboarding/me",
			"GET /w/practice-groups/standings",
			"GET /w/practice-profile/overview",
			"GET /w/practices/feedback/practice-page",
			"GET /w/practices/reviewed",
			"GET /w/practices/standings",
			"GET /w/work-options",
			"GET /workspaces",
		],
		// The address names no tab, so one more round asks which one to open. A tab that the person
		// chose before saves it.
		rounds: 5,
		moved: ["page"],
	},
	askHephaestus: {
		reads: [
			"GET /user",
			"GET /user/features",
			"GET /user/restore-notice",
			"GET /w/conversation",
			"GET /w/conversation/entries",
			"GET /w/members/me",
			"GET /w/onboarding/me",
			"GET /w/work-options",
			"GET /workspaces",
		],
		rounds: 4,
		moved: ["page"],
	},
	feedbackList: {
		reads: [
			"GET /user",
			"GET /user/features",
			"GET /user/restore-notice",
			"GET /w/feedback-settings",
			"GET /w/members/me",
			"GET /w/onboarding/me",
			"GET /w/practice-groups",
			"GET /w/practice-settings",
			"GET /w/practices",
			"GET /w/practices/reviews/feedback?size=25&page=0",
			"GET /w/practices/reviews/tab-counts",
			"GET /w/work-options",
			"GET /workspaces",
		],
		rounds: 4,
		moved: ["other", "sidebar"],
	},
	profileToAsk: {
		reads: ["GET /w/conversation/entries"],
		rounds: 1,
		moved: [],
	},
} satisfies Record<string, JourneyCost>;
