import { hasText } from "@/lib/text";

/** The lists that the scope narrows. Checks and Findings read all work of the last 90 days. */
export type ReviewTab = "reviews" | "feedback";

/** The time orders the reviews and the feedback offer: when its rows were created or recorded, either way round. */
export const TIME_ORDERS = ["NEWEST", "OLDEST"] as const;

export type TimeOrder = (typeof TIME_ORDERS)[number];

export interface ReviewScope {
	practiceSlug?: string[];
	from?: string;
	to?: string;
	itemKind?: string;
	itemId?: string;
	reviewId?: string;
	feedbackId?: string;
	/** The record above was tracked from the menu of a row, not filtered by (`review-selection.ts`). */
	selected?: true;
	/**
	 * The time order both lists share. It orders and does not narrow, so it is no scope facet: the
	 * tab's Reset keeps it, and only "Clear scope" puts it back to newest first.
	 */
	order?: TimeOrder;
}

/** The search of any page of Reviews, as the scope reads it. */
export type ScopeSource = Omit<ReviewScope, "order"> & { order?: string };

/** One part of the scope, as the toolbar shows it. */
export type ScopeFacet = "practice" | "dates" | "kind" | "review" | "item";

/**
 * Which parts of the scope each tab's endpoint can filter by. A part a tab cannot apply stays in its
 * URL, so the next tab gets it back, and the toolbar shows it as not applied.
 */
export const SCOPE_APPLIES: Record<ReviewTab, readonly ScopeFacet[]> = {
	reviews: ["practice", "dates", "review", "item"],
	feedback: ["practice", "dates", "kind", "review", "item"],
};

function present<T>(values: T[] | undefined): T[] | undefined {
	return values !== undefined && values.length > 0 ? values : undefined;
}

function timeOrder(order: string | undefined): TimeOrder | undefined {
	return TIME_ORDERS.find((value) => value === order);
}

export function readScope(search: ScopeSource): ReviewScope {
	return {
		practiceSlug: present(search.practiceSlug),
		from: search.from,
		to: search.to,
		itemKind: search.itemKind,
		itemId: search.itemId,
		reviewId: search.reviewId,
		feedbackId: search.feedbackId,
		selected: search.selected,
		order: timeOrder(search.order),
	};
}

export function carriedScope(previous: ScopeSource): ReviewScope {
	// Only the keys with a value, so a link does not spell out every empty one.
	return Object.fromEntries(
		Object.entries(readScope(previous)).filter(([, value]) => value !== undefined),
	);
}

/**
 * Every part of the scope that narrows a list, cleared: what a list's "clear every filter" clears. The
 * time order stays, because it narrows nothing.
 */
export function clearedScopeFilters(): ReviewScope {
	return {
		practiceSlug: undefined,
		from: undefined,
		to: undefined,
		itemKind: undefined,
		itemId: undefined,
		reviewId: undefined,
		feedbackId: undefined,
		selected: undefined,
	};
}

/** Every part of the scope, the time order included, cleared: what "Clear scope" clears. */
export function clearedScope(): ReviewScope {
	return { ...clearedScopeFilters(), order: undefined };
}

/** The parts of the scope that hold a value. */
export function setScopeFacets(scope: ReviewScope): ScopeFacet[] {
	const set: ScopeFacet[] = [];
	if ((scope.practiceSlug?.length ?? 0) > 0) {
		set.push("practice");
	}
	if (hasText(scope.from)) {
		set.push("dates");
	}
	if (scope.itemKind !== undefined) {
		set.push("kind");
	}
	if (hasText(scope.reviewId)) {
		set.push("review");
	}
	if (hasText(scope.itemId)) {
		set.push("item");
	}
	return set;
}

/** True when a part of the scope that `tab` applies narrows its list. */
export function hasAppliedScope(tab: ReviewTab, scope: ReviewScope): boolean {
	return setScopeFacets(scope).some((facet) => SCOPE_APPLIES[tab].includes(facet));
}
