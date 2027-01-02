import { assert, describe, expect, it } from "vitest";

import { overviewFeedbackSlots } from "./feedback-outcomes";
import { practiceReviewOverview } from "./overview-fixtures";
import { feedbackComposed, practiceTotals, practiceTotalsNotes } from "./practice-totals";
import { resultSlots, slotsTotal } from "./review-outcomes";

const figure = (count: number) => ({ count, missing: 0 });

function tileFigures() {
	const checks = resultSlots(practiceReviewOverview.checks);
	const count = (key: string) => figure(checks.find((slot) => slot.key === key)?.count ?? -1);
	return {
		total: slotsTotal(checks),
		notMet: count("notMet"),
		doesNotApply: count("DOES_NOT_APPLY"),
		couldNotDetermine: count("COULD_NOT_DETERMINE"),
		markedIncorrect: figure(practiceReviewOverview.resultsMarkedIncorrect),
	};
}

const deliveredTile = () =>
	figure(
		overviewFeedbackSlots(practiceReviewOverview.feedback).find((slot) => slot.key === "DELIVERED")
			?.count ?? -1,
	);

describe("practiceTotals", () => {
	it("pins the totals row to the figures of the tiles", () => {
		const totals = practiceTotals(practiceReviewOverview, practiceReviewOverview.practices);
		expect(totals.checks).toStrictEqual(tileFigures());
		expect(totals.feedback?.delivered).toStrictEqual(deliveredTile());
		const rows = practiceReviewOverview.practices;
		expect(rows.reduce((sum, row) => sum + slotsTotal(resultSlots(row.checks)).count, 0)).toBe(
			totals.checks?.total.count,
		);
		expect(rows.reduce((sum, row) => sum + row.resultsMarkedIncorrect, 0)).toBe(
			totals.checks?.markedIncorrect.count,
		);
	});

	it("counts the feedback composed once, leaving out the pieces replaced by newer ones", () => {
		expect(feedbackComposed(practiceReviewOverview.feedback)).toStrictEqual(figure(21));
		const totals = practiceTotals(practiceReviewOverview, practiceReviewOverview.practices);
		expect(totals.feedback).toStrictEqual({ delivered: figure(14), composed: figure(21) });
		expect(
			practiceReviewOverview.practices.map((row) => feedbackComposed(row.feedback).count),
		).toStrictEqual([10, 8, 2, 2, 0]);
	});

	it("says why the delivered rows add up to more than the pieces delivered", () => {
		const totals = practiceTotals(practiceReviewOverview, practiceReviewOverview.practices);
		expect(totals.feedbackDeliveredInRows).toStrictEqual(figure(16));
		expect(practiceTotalsNotes(totals)).toStrictEqual([
			"Feedback delivered adds up to 16 across the practices, but 14 pieces were delivered. A piece about several practices counts in the row of each. A piece about no practice, or from a personal review, counts in none.",
		]);
	});

	it("counts the practices and checks the filters hide, and keeps them in the totals", () => {
		const shown = practiceReviewOverview.practices.filter(
			(row) => row.practiceSlug !== "thin-controllers",
		);
		const totals = practiceTotals(practiceReviewOverview, shown);
		expect(totals.hidden).toStrictEqual({ practices: 1, checks: figure(33) });
		expect(totals.checks?.total).toStrictEqual(tileFigures().total);
		expect(practiceTotalsNotes(totals)[0]).toBe(
			"The totals include 1 practice that the filters hide, with 33 checks.",
		);
	});

	it("says nothing when the rows add up to the totals", () => {
		const [row] = practiceReviewOverview.practices;
		assert(row);
		const overview = { ...practiceReviewOverview, practices: [row], feedback: row.feedback };
		expect(practiceTotalsNotes(practiceTotals(overview, [row]))).toStrictEqual([]);
	});

	it("says why the rows are out of less when only undelivered feedback is missing from them", () => {
		const [row] = practiceReviewOverview.practices;
		assert(row);
		const feedback = { ...row.feedback, withheld: row.feedback.withheld + 4 };
		const overview = { ...practiceReviewOverview, practices: [row], feedback };
		expect(practiceTotalsNotes(practiceTotals(overview, [row]))).toStrictEqual([
			"Feedback composed adds up to 10 across the practices, but 14 pieces were composed. A piece about several practices counts in the row of each. A piece about no practice, or from a personal review, counts in none.",
		]);
	});

	it("gives only a lower bound of what the filters hide when part of it is withheld", () => {
		const [thinControllers, ...shown] = practiceReviewOverview.practices;
		assert(thinControllers);
		const hidden = { ...thinControllers, checks: { ...thinControllers.checks, notMet: null } };
		const overview = { ...practiceReviewOverview, practices: [hidden, ...shown] };
		expect(practiceTotalsNotes(practiceTotals(overview, shown))[0]).toBe(
			"The totals include 1 practice that the filters hide, with at least 24 checks.",
		);
	});
});
