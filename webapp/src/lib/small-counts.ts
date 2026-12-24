/**
 * The smallest count of people, or of reviews, that a view shows, as words only. The server owns the rule
 * (`SmallCounts.MINIMUM`) and sends no smaller count: it sends null, or leaves the count out. The
 * webapp never applies the rule itself.
 */
export const SMALLEST_COUNT = 5;

/** What a withheld count reads as: "Fewer than 5". */
export const FEWER_THAN_SMALLEST = `Fewer than ${SMALLEST_COUNT}`;

/** A withheld count of a view that shows zero as zero: "1 to 4". */
export const ONE_TO_BELOW_SMALLEST = `1 to ${SMALLEST_COUNT - 1}`;

/** Why a count can be missing, in the words of the user guide. */
export const SHOWN_FROM_SMALLEST = `Shown from ${SMALLEST_COUNT} people, to protect individuals`;

/** A withheld count can itself be small or give away a small part. */
export const REVIEW_FIGURE_WITHHELD = "Not shown";

/**
 * Review figures added up, of which the server may have withheld some: `count` adds up the shown
 * ones, and `missing` says how many are withheld. A group of figures that is withheld as a whole is
 * `null` instead, so the two read differently.
 */
export interface ShownSum {
	count: number;
	missing: number;
}

/** One figure as the server sends it: `null` is a withheld one. */
export function shownFigure(figure: number | null): ShownSum {
	return figure === null ? { count: 0, missing: 1 } : { count: figure, missing: 0 };
}

export function shownSum(sums: readonly ShownSum[]): ShownSum {
	let count = 0;
	let missing = 0;
	for (const sum of sums) {
		count += sum.count;
		missing += sum.missing;
	}
	return { count, missing };
}

/** The number, where nothing is missing from it, to compare or divide. */
export function exactCount(sum: ShownSum | null): number | undefined {
	return sum === null || sum.missing > 0 ? undefined : sum.count;
}

/**
 * Show the number or "At least" the shown part. A withheld figure can cover five or more reviews.
 */
export function sumText(sum: ShownSum | null): string {
	if (sum === null) {
		return REVIEW_FIGURE_WITHHELD;
	}
	if (sum.missing === 0) {
		return String(sum.count);
	}
	if (sum.count > 0) {
		return `At least ${sum.count}`;
	}
	return REVIEW_FIGURE_WITHHELD;
}
