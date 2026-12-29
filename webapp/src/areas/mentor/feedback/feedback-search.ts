import { z } from "zod";

/**
 * Which feedback cards the page lists, chosen by the tab row over them. The choice is the
 * `feedback` search param; an older link's `newest`, a tab that is gone, reads as the default.
 */
export const FEEDBACK_TABS = ["open", "resolved", "all"] as const;

export type FeedbackTab = (typeof FEEDBACK_TABS)[number];

export const DEFAULT_FEEDBACK_TAB: FeedbackTab = "open";

export const PRACTICE_TABS = ["feedback", "results", "guide"] as const;

export type PracticeTab = (typeof PRACTICE_TABS)[number];

export const DEFAULT_PRACTICE_TAB: PracticeTab = "feedback";

export const PRACTICE_FEEDBACK_VIEWS = ["history", "feedback", "observations"] as const;
export type PracticeFeedbackView = (typeof PRACTICE_FEEDBACK_VIEWS)[number];

export const feedbackSearch = {
	feedback: z.enum(FEEDBACK_TABS).default(DEFAULT_FEEDBACK_TAB).catch(DEFAULT_FEEDBACK_TAB),
	practiceTab: z.enum(PRACTICE_TABS).default(DEFAULT_PRACTICE_TAB).catch(DEFAULT_PRACTICE_TAB),
	/** The card a link opens and marks on the practice's Feedback tab. */
	feedbackCard: z.uuid().optional().catch(undefined),
};
