import type {
	ReviewOverview,
	ReviewOverviewFeedbackCounts,
	ReviewPracticeCounts,
} from "@/api/types.gen";
import { exactCount, shownFigure, type ShownSum, shownSum } from "@/lib/small-counts";

import { familyCount, resultSlots, slotsTotal } from "./review-outcomes";

export interface PracticeTotals {
	/** The observation figures; `null` where the server withholds the range's whole split. */
	results: {
		total: ShownSum;
		notMet: ShownSum;
		doesNotApply: ShownSum;
		couldNotDetermine: ShownSum;
		markedIncorrect: ShownSum;
	} | null;
	/** Pieces of feedback delivered, each once, as the Feedback tile counts them; `null` as above. */
	feedback: {
		delivered: ShownSum;
		/** What Feedback delivered is out of: every piece composed, each once (`feedbackComposed`). */
		composed: ShownSum;
	} | null;
	/** What the Feedback delivered column adds up to over every practice, hidden or shown. */
	feedbackDeliveredInRows: ShownSum;
	/** The same for what it is out of. */
	feedbackComposedInRows: ShownSum;
	hidden: { practices: number; results: ShownSum };
}

/**
 * The feedback composed, what the Feedback delivered column is "of": every piece in any state, sent,
 * still waiting or withheld, but not a piece replaced by a newer one, since the newer one stands for
 * it and would count the same feedback twice. So "6 of 9" reads as the share of the feedback written
 * that reached the developer, and a practice whose feedback is mostly withheld or waiting shows it.
 */
export function feedbackComposed(counts: ReviewOverviewFeedbackCounts): ShownSum {
	return shownSum(
		[
			counts.ready,
			counts.delivered,
			counts.unconfirmed,
			counts.withheld,
			counts.rejected,
			counts.failed,
		].map(shownFigure),
	);
}

/** A row the server withholds: neither its observations nor its feedback is counted. */
export function isWithheldRow({
	results,
	feedback,
}: Pick<ReviewPracticeCounts, "results" | "feedback">): boolean {
	return results === null && feedback === null;
}

/** A withheld split adds one missing part to a sum over rows, since it has no number to give. */
const withheldSplit = shownFigure(null);

const resultsOf = ({ results }: ReviewPracticeCounts) =>
	results === null ? withheldSplit : slotsTotal(resultSlots(results));

const deliveredOf = ({ feedback }: ReviewPracticeCounts) =>
	feedback === null ? withheldSplit : familyCount(feedback, "DELIVERED");

const composedOf = ({ feedback }: ReviewPracticeCounts) =>
	feedback === null ? withheldSplit : feedbackComposed(feedback);

/** The totals of the range, with the rows on screen to tell how much the filters hide. */
export function practiceTotals(
	overview: ReviewOverview,
	shown: readonly ReviewPracticeCounts[],
): PracticeTotals {
	const shownSlugs = new Set(shown.map((counts) => counts.practiceSlug));
	const hiddenRows = overview.practices.filter((counts) => !shownSlugs.has(counts.practiceSlug));
	const { results, resultsMarkedIncorrect, feedback } = overview;
	return {
		results: results && {
			total: slotsTotal(resultSlots(results)),
			notMet: shownFigure(results.notMet),
			doesNotApply: shownFigure(results.doesNotApply),
			couldNotDetermine: shownFigure(results.couldNotDetermine),
			markedIncorrect: shownFigure(resultsMarkedIncorrect),
		},
		feedback: feedback && {
			delivered: familyCount(feedback, "DELIVERED"),
			composed: feedbackComposed(feedback),
		},
		feedbackDeliveredInRows: shownSum(overview.practices.map(deliveredOf)),
		feedbackComposedInRows: shownSum(overview.practices.map(composedOf)),
		hidden: {
			practices: hiddenRows.length,
			results: shownSum(hiddenRows.map(resultsOf)),
		},
	};
}

const plural = (count: number, one: string, many: string) => `${count} ${count === 1 ? one : many}`;

/** ", with 4 observations", "at least" where some are withheld, and nothing where all are. */
function hiddenResultsNote({ count, missing }: ShownSum): string {
	if (missing > 0 && count === 0) {
		return "";
	}
	const results = plural(count, "observation", "observations");
	return `, with ${missing > 0 ? "at least " : ""}${results}`;
}

/** How the rows and the total differ, which only two whole numbers can be said to do. */
function feedbackDifference(
	what: "delivered" | "composed",
	rows: ShownSum,
	total: ShownSum | null,
): string | undefined {
	const inRows = exactCount(rows);
	const pieces = exactCount(total);
	if (inRows === undefined || pieces === undefined || inRows === pieces) {
		return undefined;
	}
	return `Feedback ${what} adds up to ${inRows} across the practices, but ${plural(pieces, "piece was", "pieces were")} ${what}.`;
}

/**
 * Where the rows and the totals row differ, and why, one sentence each: nothing when the rows add up
 * to the totals.
 */
export function practiceTotalsNotes(totals: PracticeTotals): string[] {
	const notes: string[] = [];
	if (totals.hidden.practices > 0) {
		notes.push(
			`The totals include ${plural(totals.hidden.practices, "practice", "practices")} that the filters hide${hiddenResultsNote(totals.hidden.results)}.`,
		);
	}
	const difference =
		feedbackDifference(
			"delivered",
			totals.feedbackDeliveredInRows,
			totals.feedback?.delivered ?? null,
		) ??
		feedbackDifference(
			"composed",
			totals.feedbackComposedInRows,
			totals.feedback?.composed ?? null,
		);
	if (difference !== undefined) {
		notes.push(
			`${difference} A piece about several practices counts in the row of each. A piece about no practice, or from a personal review, counts in none.`,
		);
	}
	return notes;
}
