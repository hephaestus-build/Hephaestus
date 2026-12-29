import { z } from "zod";
import { REVIEW_RANGES } from "@/areas/reviews/admin/practice-reviews/review-range";

import { feedbackSearch } from "@/areas/mentor/feedback/feedback-search";
import {
	observationFilters,
	observationWorkSchema,
	practiceGroupSortSchema,
	profileReviewSearchSchema,
} from "@/areas/reviews/practice-profile/practice-profile-search";
import {
	DEFAULT_WINDOW,
	WINDOW_VALUES,
} from "@/areas/reviews/practices-across-the-workspace/workspace-practice-window";
import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { PRACTICE_PROFILE_LEVEL_KINDS } from "@/components/practice-vocabulary/practice-profile-address";
import { pageViewSchema } from "@/lib/commands/page-view";

// A forward navigation clears the previous level's selection before it opens the next level.
const levelSearchSchema = z.object({
	practiceTab: feedbackSearch.practiceTab,
	...observationFilters,
	feedbackCard: feedbackSearch.feedbackCard,
	observationWork: observationWorkSchema,
	...profileReviewSearchSchema.shape,
});

export const PRACTICE_PROFILE_LEVEL_PARAMS = levelSearchSchema.keyof().options;

const filterSchema = z.object({
	practiceQuery: z.string().max(200).catch("").default(""),
	dir: practiceGroupSortSchema,
	feedback: feedbackSearch.feedback,
	...levelSearchSchema.shape,
	window: z.enum(WINDOW_VALUES).default(DEFAULT_WINDOW).catch(DEFAULT_WINDOW),
});

export const PRACTICES_SEARCH_DEFAULTS = filterSchema.parse({});

/** Practices reads its two tabs from one address: `?view=yours` is the reader's own. */
export const practicesSearchSchema = filterSchema.extend({
	view: pageViewSchema,
	practiceKind: z
		.string()
		.max(100)
		.regex(/^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$/u)
		.optional()
		.catch(undefined),
	practiceGroup: z.string().min(1).max(200).optional().catch(undefined),
	practiceDecision: z.boolean().optional().catch(undefined),
	// The practice row the workspace's group level marks, written by a switch from the reader's own.
	practice: z.string().min(1).max(200).optional().catch(undefined),
	...detailStackSchema(PRACTICE_PROFILE_LEVEL_KINDS).shape,
});

export type PracticesSearch = z.infer<typeof practicesSearchSchema>;

export const practiceAnalysisSearch = z.object({
	range: z.enum(REVIEW_RANGES).catch("30d").default("30d"),
	practiceId: z
		.string()
		.regex(/^[1-9][0-9]{0,18}$/u)
		.optional()
		.catch(undefined),
});
