import { z } from "zod";
import { entryLabel } from "@/domain/navigation/navigation-labels";
import { REVIEW_RECORD_LABELS } from "@/modules/reviews/history/shared/review-records";

import {
	type DetailStackEntry,
	detailStackSchema,
	parseDetailStack,
} from "@/components/patterns/details/drawer/detail-stack";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { REVIEW_RANGES } from "@/modules/reviews/history/overview/review-range";

const LEVEL_KINDS = ["review", "feedback", "item"] as const;

export type PracticeReviewLevelKind = (typeof LEVEL_KINDS)[number];
export type PracticeReviewLevel = DetailStackEntry<PracticeReviewLevelKind>;

/**
 * How far back the overview counts. Longer than Activity's week: reviews run
 * per piece of work, so a week of them is often too few to read a mix from.
 */
const rangeFilterSchema = z.object({
	range: z.enum(REVIEW_RANGES).default("30d").catch("30d"),
});

export const PRACTICE_REVIEWS_SEARCH_DEFAULTS = rangeFilterSchema.parse({});

export const practiceReviewsSearchSchema = rangeFilterSchema.extend({
	...detailStackSchema(LEVEL_KINDS).shape,
});

export type PracticeReviewsSearch = z.infer<typeof practiceReviewsSearchSchema>;

export function practiceReviewsHead(tab: string) {
	return ({ match }: { match: { search: { detail?: string[] } } }) => {
		const front = parsePracticeReviewLevels(match.search.detail).at(-1);
		return workspaceAdminHead(
			front === undefined
				? tab
				: `${REVIEW_RECORD_LABELS[front.kind]} · ${entryLabel("all-reviews")}`,
		)();
	};
}

export function parsePracticeReviewLevels(raw: string[] | undefined): PracticeReviewLevel[] {
	return parseDetailStack(raw, LEVEL_KINDS);
}

export const itemLevel = (itemId: string): PracticeReviewLevel => ({ kind: "item", id: itemId });
