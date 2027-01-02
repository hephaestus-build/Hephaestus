import { z } from "zod";

import type { ListReviewsData } from "@/api/types.gen";

import { statusValues } from "@/components/patterns/status/status-def";
import { workKindFilter } from "@/domain/items/item-kinds";
import { REVIEW_STATUS_DEFS } from "@/domain/reviews/review-status-defs";
import { dayAfterInstant, dayStartInstant, fromDayParam } from "@/lib/date-range-search";
import { enumValues, multiValue, nonEmpty } from "@/lib/search-params";
import { hasText } from "@/lib/text";

import {
	type ReviewScope,
	type ScopeSource,
	readScope,
	TIME_ORDERS,
} from "@/modules/reviews/history/review-scope";
import { positiveIdParam, uuidParam } from "@/modules/reviews/history/review-selection";
import { QUEUE_STATES } from "./queue-filter";

/**
 * Read by the query and by the skeleton that stands in for the rows, so a skeleton cannot draw a
 * different number of rows than the first page it replaces.
 */
export const REVIEW_PAGE_SIZE = 25;

const day = z.iso.date().optional().catch(undefined);
/** The filters that the reviews and the feedback share. */
export const scopeShape = {
	reviewId: uuidParam,
	feedbackId: uuidParam,
	itemKind: workKindFilter,
	itemId: positiveIdParam,
	// Only `true`: the record above was tracked from the menu of a row, not filtered by (`review-selection.ts`).
	selected: z.literal(true).optional().catch(undefined),
	from: day,
	to: day,
	practiceSlug: multiValue,
	// The time order both lists share.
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

/** What Checks and Findings read: the work of everyone that the reader can open. */
export const ALL_WORK = { work: "EVERYONE", days: 90 } as const;

/** Checks and Findings read all work. They keep the scope of the lists beside them, and apply none of it. */
export const unscopedSearchSchema = z.object(scopeShape).transform(canonicalDateRange);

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
		showArchived: z.literal(true).optional().catch(undefined),
		// The default, "Needs attention first", is left out of the URL.
		practicesSort: z.literal("BUSIEST").optional().catch(undefined),
	})
	.transform(canonicalDateRange);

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

export function onePracticeQuery(search: { practiceSlug?: string[] }): string | undefined {
	return oneValue(search.practiceSlug);
}

export function scopeQuery(search: Partial<ScopeSource>) {
	return {
		...dateWindowQuery(search),
		reviewId: search.reviewId,
		practiceSlug: onePracticeQuery(search),
	};
}

export function reviewTabCountsQuery(search: ReviewScope) {
	return {
		...scopeQuery(search),
		itemId: search.itemId,
		itemKind: search.itemKind,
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
