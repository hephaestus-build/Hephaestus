import { z } from "zod";

import { FEEDBACK_TABS, type FeedbackTab } from "@/domain/feedback/feedback-card-model";

export const DEFAULT_FEEDBACK_TAB: FeedbackTab = "open";

export const feedbackSearch = {
	/** The tab over the cards. A tab that is gone, such as `all` of an older link, reads as the default. */
	feedback: z.enum(FEEDBACK_TABS).default(DEFAULT_FEEDBACK_TAB).catch(DEFAULT_FEEDBACK_TAB),
};
