import { z } from "zod";

import { startOfDay, subDays } from "date-fns";
import { REVIEW_FILTER_MAX_LENGTH } from "@/areas/reviews/practice-trace/trace-format";
import {
	DEFAULT_PRACTICE_GROUP_SORT,
	type SortDirection,
} from "@/areas/reviews/vocabulary/practice-group-list-order";
import type { FilterOption } from "@/components/patterns/results/FilterToggle";
import { statusValues } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	OWN_REVIEW_STATUS_DEFS,
	type ReviewStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { multiValue, narrowToEnum, nonEmpty } from "@/lib/search-params";

const SORT_DIRECTIONS = ["asc", "desc"] as const satisfies readonly SortDirection[];

/** How many reviews a page of Reviews of your work holds, and so how many rows its skeleton draws. */
export const PROFILE_REVIEWS_PAGE_SIZE = 10;

/** The orders the reviews list offers besides its default, newest first. */
export const REVIEW_ORDERS = ["OLDEST"] as const;

export type ReviewOrder = (typeof REVIEW_ORDERS)[number];

/** How far back the reviews list reaches; absent is every review. */
export const REVIEW_TIMEFRAMES = ["7d", "30d", "90d"] as const;

export const REVIEW_TIMEFRAME_DEFS = {
	"7d": { days: 7, label: "Last 7 days" },
	"30d": { days: 30, label: "Last 30 days" },
	"90d": { days: 90, label: "Last 90 days" },
} as const;

export function reviewRangeStart(now: number, range: ReviewTimeframe): Date {
	return subDays(startOfDay(now), REVIEW_TIMEFRAME_DEFS[range].days - 1);
}

export type ReviewTimeframe = (typeof REVIEW_TIMEFRAMES)[number];

/** The timeframe's choice that narrows nothing; it never reaches the address, where every one is the default. */
export const ALL_TIME = "all";

/**
 * "Last 7 days | Last 30 days | Last 90 days | All time": one segmented timeframe for Reviews of
 * your work and a practice's Observations tab.
 */
export const REVIEW_TIMEFRAME_OPTIONS: readonly FilterOption<ReviewTimeframe | typeof ALL_TIME>[] =
	[
		...REVIEW_TIMEFRAMES.map((value) => ({ value, label: REVIEW_TIMEFRAME_DEFS[value].label })),
		{ value: ALL_TIME, label: "All time" },
	];

/**
 * A work's id in the address: a positive 64-bit number, kept as text. The router reads a numeric
 * value from the address as a number, so it is coerced back.
 */
const itemIdSchema = z.coerce.string().regex(/^[1-9]\d{0,18}$/u);

/**
 * The statuses Reviews of your work can hold: a review is listed only once it records something
 * about the reader, so a waiting review is never in it, and a link that asks for one asks for none.
 */
export const LISTED_REVIEW_STATUSES: readonly ReviewStatus[] = statusValues(
	OWN_REVIEW_STATUS_DEFS,
).filter((status) => status !== "QUEUED");

export const practiceGroupSortSchema = z
	.enum(SORT_DIRECTIONS)
	.default(DEFAULT_PRACTICE_GROUP_SORT)
	.catch(DEFAULT_PRACTICE_GROUP_SORT);

export const observationFilters = {
	observation: z.uuid().optional().catch(undefined),
	observationQuery: z.string().min(1).max(REVIEW_FILTER_MAX_LENGTH).optional().catch(undefined),
	observationOutcome: multiValue.transform((values) =>
		narrowToEnum(values, statusValues(OUTCOME_DEFS)),
	),
	observationSince: z.enum(REVIEW_TIMEFRAMES).optional().catch(undefined),
};

export const observationWorkSchema = itemIdSchema.optional().catch(undefined);

export const profileReviewSearchSchema = z.object({
	// Free strings: the server derives kinds from the registered integrations, so an unknown kind
	// costs a 400 the list reports instead of a filter quietly ignored. A link from before named one kind.
	reviewKind: multiValue.transform((values) =>
		nonEmpty(
			(values ?? []).filter((kind) => kind.length > 0 && kind.length <= REVIEW_FILTER_MAX_LENGTH),
		),
	),
	reviewSince: z.enum(REVIEW_TIMEFRAMES).optional().catch(undefined),
	reviewStatus: multiValue.transform((values) => narrowToEnum(values, LISTED_REVIEW_STATUSES)),
	reviewOrder: z.enum(REVIEW_ORDERS).optional().catch(undefined),
	reviewItem: itemIdSchema.optional().catch(undefined),
	reviewGroup: z.string().min(1).max(REVIEW_FILTER_MAX_LENGTH).optional().catch(undefined),
	reviewPractice: z.string().min(1).max(REVIEW_FILTER_MAX_LENGTH).optional().catch(undefined),
	reviewOutcome: multiValue.transform((values) => narrowToEnum(values, statusValues(OUTCOME_DEFS))),
});

/** Clear review-specific tabs, filters, and focus on a review switch so old filters cannot hide the next review. */
export const REVIEW_SELECTION_CLEARED = {
	reviewGroup: undefined,
	reviewPractice: undefined,
	reviewOutcome: undefined,
} satisfies Partial<z.infer<typeof profileReviewSearchSchema>>;
