import { z } from "zod";

import { feedbackSearch } from "@/areas/mentoring/conversations/feedback/feedback-search";
import { checkFilters } from "@/areas/reviews/checks/summary/check-search";
import {
	checkWorkSchema,
	practiceGroupSortSchema,
	profileReviewSearchSchema,
} from "@/areas/reviews/checks/summary/practice-profile-search";
import {
	DEFAULT_WINDOW,
	WINDOW_VALUES,
} from "@/areas/reviews/checks/workspace/across-workspace-copy";
import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { PRACTICE_PROFILE_LEVEL_KINDS } from "@/domain/navigation/practice-profile-address";
import { pageViewSchema } from "@/modules/platform/navigation/shared/page-view";

// A forward navigation clears the previous level's selection before it opens the next level.
const levelSearchSchema = z.object({
	practiceTab: feedbackSearch.practiceTab,
	...checkFilters,
	feedbackCard: feedbackSearch.feedbackCard,
	checkWork: checkWorkSchema,
	...profileReviewSearchSchema.shape,
});

export const PRACTICE_PROFILE_LEVEL_PARAMS = levelSearchSchema.keyof().options;

const filterSchema = z.object({
	dir: practiceGroupSortSchema,
	feedback: feedbackSearch.feedback,
	...levelSearchSchema.shape,
	window: z.enum(WINDOW_VALUES).default(DEFAULT_WINDOW).catch(DEFAULT_WINDOW),
});

export const PRACTICES_SEARCH_DEFAULTS = filterSchema.parse({});

/** Practices reads its two tabs from one address: `?view=yours` is the reader's own. */
export const practicesSearchSchema = filterSchema.extend({
	view: pageViewSchema,
	// The practice row the workspace's group level marks, written by a switch from the reader's own.
	practice: z.string().min(1).max(200).optional().catch(undefined),
	...detailStackSchema(PRACTICE_PROFILE_LEVEL_KINDS).shape,
});

export type PracticesSearch = z.infer<typeof practicesSearchSchema>;
