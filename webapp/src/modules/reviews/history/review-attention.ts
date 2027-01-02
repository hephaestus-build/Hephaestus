import type { ReviewOverviewCheckCounts } from "@/api/types.gen";
import { PRACTICE_MARKER_THRESHOLDS } from "@/domain/reviews/review-attention-thresholds";
import { shareOf } from "@/lib/numbers";
import { exactCount, shownFigure, shownSum } from "@/lib/small-counts";

export type PracticeMarker = "NEVER_APPLIES" | "OFTEN_UNDECIDED";

export interface PracticeMarkerDef {
	label: string;
	reason: (count: number, whole: number) => string;
}

export const PRACTICE_MARKER_DEFS: Record<PracticeMarker, PracticeMarkerDef> = {
	NEVER_APPLIES: {
		label: "Mostly does not apply",
		reason: (count, whole) =>
			`Does not apply in ${count} of ${whole} checks. Consider taking it out of your workflows.`,
	},
	OFTEN_UNDECIDED: {
		label: "Often could not determine",
		reason: (count, whole) =>
			`Could not determine in ${count} of ${whole} checks. The review may lack the evidence to decide.`,
	},
};

/** A share is only judged over a whole split: a withheld count earns no marker. */
export function practiceMarker(
	counts: ReviewOverviewCheckCounts | null,
): { marker: PracticeMarker; count: number; whole: number } | undefined {
	if (counts === null) {
		return undefined;
	}
	const { doesNotApply, couldNotDetermine } = counts;
	const whole = exactCount(shownSum(Object.values(counts).map(shownFigure)));
	if (whole === undefined || doesNotApply === null || couldNotDetermine === null) {
		return undefined;
	}
	if (whole < PRACTICE_MARKER_THRESHOLDS.minimumResults) {
		return undefined;
	}
	if (shareOf(doesNotApply, whole) >= PRACTICE_MARKER_THRESHOLDS.neverAppliesShare) {
		return { marker: "NEVER_APPLIES", count: doesNotApply, whole };
	}
	if (shareOf(couldNotDetermine, whole) >= PRACTICE_MARKER_THRESHOLDS.oftenUndecidedShare) {
		return { marker: "OFTEN_UNDECIDED", count: couldNotDetermine, whole };
	}
	return undefined;
}

const MARKER_RANK: Record<PracticeMarker, number> = { NEVER_APPLIES: 0, OFTEN_UNDECIDED: 1 };
const UNMARKED_RANK = 2;

/** Withheld rows keep their place after the shown ones, as the server sends them. */
export function needsALookFirst<
	T extends {
		checks: ReviewOverviewCheckCounts | null;
		disputedAnswers: number | null;
	},
>(rows: readonly T[]): T[] {
	const rank = (row: T) => {
		const found = practiceMarker(row.checks);
		return found === undefined ? UNMARKED_RANK : MARKER_RANK[found.marker];
	};
	return rows
		.map((row, index) => ({ row, index, rank: rank(row) }))
		.sort(
			(a, b) =>
				Number(a.row.checks === null) - Number(b.row.checks === null) ||
				a.rank - b.rank ||
				(b.row.disputedAnswers ?? 0) - (a.row.disputedAnswers ?? 0) ||
				(b.row.checks?.couldNotDetermine ?? 0) - (a.row.checks?.couldNotDetermine ?? 0) ||
				a.index - b.index,
		)
		.map(({ row }) => row);
}
