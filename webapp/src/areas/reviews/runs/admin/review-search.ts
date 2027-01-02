import { z } from "zod";

import type {
	ListReviewProblemsData,
	ListReviewChecksData,
	ListReviewsData,
} from "@/api/types.gen";
import { REVIEW_FILTER_MAX_LENGTH } from "@/areas/reviews/runs/review-format";

import { statusValues } from "@/components/patterns/status/status-def";
import { workKindFilter } from "@/domain/items/item-kinds";
import { CURRENTNESS_VALUES } from "@/domain/learning/claim-currentness";
import { OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import { REVIEW_STATUS_DEFS } from "@/domain/reviews/review-status-defs";
import { SEVERITY_DEFS } from "@/domain/reviews/severity-defs";
import { dayAfterInstant, dayStartInstant, fromDayParam } from "@/lib/date-range-search";
import { enumValues, flag, multiValue, nonEmpty } from "@/lib/search-params";
import { hasText } from "@/lib/text";

import { QUEUE_STATES } from "./queue-filter";
import { type ReviewScope, type ScopeSource, readScope, TIME_ORDERS } from "./review-scope";
import { positiveIdParam, uuidParam } from "./review-selection";

/**
 * Read by the query and by the skeleton that stands in for the checks, so a skeleton cannot draw a
 * different number of rows than the first page it replaces.
 */
export const REVIEW_PAGE_SIZE = 25;

/** The checks list's orderings: the shared time order, then "Most actionable first", which is its own. */
export const RESULT_SORTS = [...TIME_ORDERS, "ACTIONABILITY"] as const;

export type CheckSort = (typeof RESULT_SORTS)[number];

const day = z.iso.date().optional().catch(undefined);
/** The filters that every list shares. */
export const scopeShape = {
	reviewId: uuidParam,
	checkId: uuidParam,
	problemId: uuidParam,
	feedbackId: uuidParam,
	selectedPractice: z.string().min(1).max(REVIEW_FILTER_MAX_LENGTH).optional().catch(undefined),
	itemKind: workKindFilter,
	itemId: positiveIdParam,
	// Only `true`: the record above was tracked from the menu of a row, not filtered by (`review-selection.ts`).
	selected: z.literal(true).optional().catch(undefined),
	from: day,
	to: day,
	groupSlug: multiValue,
	practiceSlug: multiValue,
	// The time order every list shares. The checks list widens it with an ordering of its own.
	order: z.enum(TIME_ORDERS).optional().catch(undefined),
};

export function parseScopeSearch(search: unknown): ReviewScope {
	const parsed = z.object(scopeShape).safeParse(search);
	return parsed.success ? readScope(parsed.data) : {};
}

export function canonicalDateRange<T extends { from?: string; to?: string }>(search: T): T {
	if (!hasText(search.from) || (hasText(search.to) && search.to < search.from)) {
		return { ...search, to: undefined };
	}
	return search;
}

export const checksSearchSchema = z
	.object({
		...scopeShape,
		outcome: enumValues(statusValues(OUTCOME_DEFS)),
		severity: enumValues(statusValues(SEVERITY_DEFS)),
		currentness: z.enum(CURRENTNESS_VALUES).optional().catch(undefined),
		markedIncorrect: flag,
		accepted: flag,
		// The endpoint's `sort`: the shared time order, or this list's own "Most actionable first". A
		// link to a sibling tab carries only a time order (`carriedScope`).
		order: z.enum(RESULT_SORTS).optional().catch(undefined),
	})
	.transform(canonicalDateRange);

export const problemsSearchSchema = z
	.object({
		...scopeShape,
		severity: enumValues(statusValues(SEVERITY_DEFS)),
		currentness: z.enum(CURRENTNESS_VALUES).optional().catch(undefined),
		markedIncorrect: flag,
		accepted: flag,
	})
	.transform(canonicalDateRange);

export const reviewsSearchSchema = z
	.object({
		...scopeShape,
		status: enumValues(statusValues(REVIEW_STATUS_DEFS)),
		// Set by a figure of the queue card; the list shows it as a pill to remove.
		queueState: z.enum(QUEUE_STATES).optional().catch(undefined),
	})
	.transform(canonicalDateRange);

/** The overview applies none of the scope of the lists. */
export const overviewSearchSchema = z
	.object({
		...scopeShape,
		// The Practices table's own filters, apart from the scope the overview does not apply.
		practicesGroup: multiValue,
		showTurnedOff: z.literal(true).optional().catch(undefined),
		// The default, "Needs attention first", is left out of the URL.
		practicesSort: z.literal("BUSIEST").optional().catch(undefined),
		// Kept as the list before had it; a link to a list carries only a time order (`carriedScope`).
		order: z.enum(RESULT_SORTS).optional().catch(undefined),
	})
	.transform(canonicalDateRange);

export type ChecksSearch = z.infer<typeof checksSearchSchema>;
export type ProblemsSearch = z.infer<typeof problemsSearchSchema>;
export type ReviewsSearch = z.infer<typeof reviewsSearchSchema>;

/**
 * A picked pair of days becomes the half-open instant window the API takes: midnight on `from`, and
 * midnight on the day *after* `to`, so the day the reader picked last is included whole.
 */
export function dateWindowQuery(search: { from?: string; to?: string }) {
	const from = fromDayParam(search.from);
	const to = fromDayParam(search.to);
	return {
		from: from ? dayStartInstant(from) : undefined,
		to: to ? dayAfterInstant(to) : undefined,
	};
}

function oneValue(values: string[] | undefined): string | undefined {
	return values?.length === 1 ? values[0] : undefined;
}

export function onePracticeQuery(search: {
	practiceSlug?: string[];
	selectedPractice?: string;
}): string | undefined {
	return hasText(search.selectedPractice) ? search.selectedPractice : oneValue(search.practiceSlug);
}

export function scopeQuery(search: Partial<ScopeSource>) {
	return {
		...dateWindowQuery(search),
		reviewId: search.reviewId,
		practiceSlug: onePracticeQuery(search),
		groupSlug: oneValue(search.groupSlug),
	};
}

export function reviewTabCountsQuery(search: ReviewScope) {
	return {
		...scopeQuery(search),
		itemId: search.itemId,
		itemKind: search.itemKind,
		checkId: search.checkId,
	};
}

export function reviewsQuery(
	search: Partial<ReviewsSearch>,
	size: number,
): NonNullable<ListReviewsData["query"]> {
	return {
		...scopeQuery(search),
		size,
		status: nonEmpty(search.status ?? []),
		queueState: search.queueState,
		itemId: search.itemId,
		sort: search.order,
	};
}

export function checksQuery(
	search: Partial<ChecksSearch>,
	size: number,
): NonNullable<ListReviewChecksData["query"]> {
	return {
		...scopeQuery(search),
		size,
		itemId: search.itemId,
		itemKind: search.itemKind,
		outcome: search.outcome,
		severity: search.severity,
		currentness: search.currentness,
		markedIncorrect: search.markedIncorrect,
		accepted: search.accepted,
		sort: search.order,
	};
}

export function problemsQuery(
	search: Partial<ProblemsSearch>,
	size: number,
): NonNullable<ListReviewProblemsData["query"]> {
	return {
		...scopeQuery(search),
		openOnly: false,
		size,
		checkId: search.checkId,
		itemId: search.itemId,
		itemKind: search.itemKind,
		severity: search.severity,
		currentness: search.currentness,
		markedIncorrect: search.markedIncorrect,
		accepted: search.accepted,
		sort: search.order,
	};
}
