import { describe, expect, it } from "vitest";

import type { ReviewPracticeCounts } from "@/api/types.gen";
import { practiceReviewOverview } from "@/areas/reviews/admin/practice-reviews/fixtures";

import { practiceResultsRows } from "./practice-results";

const counts = (
	practiceSlug: string,
	results: [number, number, number, number],
	resultsMarkedIncorrect = 0,
): ReviewPracticeCounts => ({
	practiceSlug,
	practiceName: practiceSlug.toUpperCase(),
	group: null,
	feedback: null,
	resultsMarkedIncorrect,
	results: {
		met: results[0],
		notMet: results[1],
		doesNotApply: results[2],
		couldNotDetermine: results[3],
	},
});
const overview = (...practices: ReviewPracticeCounts[]) => ({
	...practiceReviewOverview,
	practices,
});
const inUse = ["a", "b", "c"].map((slug) => ({ slug, name: slug.toUpperCase() }));

describe("practiceResultsRows", () => {
	it("keeps the workspace's order, also for a practice without results, and ends with ended ones", () => {
		const rows = practiceResultsRows(
			inUse,
			overview(counts("old", [1, 0, 0, 0]), counts("c", [2, 9, 0, 0]), counts("a", [4, 1, 3, 0])),
			overview(counts("a", [1, 2, 0, 0])),
		);
		expect(rows.map(({ slug }) => slug)).toStrictEqual(["a", "b", "c", "old"]);
		expect(rows[0]).toMatchObject({
			now: { notMet: 1, decided: 5 },
			before: { notMet: 2, decided: 3 },
			undecided: 3,
		});
		expect(rows[1]?.now).toStrictEqual({ notMet: 0, decided: 0 });
	});

	it("suspects the criteria from five marks that are a quarter of the results", () => {
		const suspects = practiceResultsRows(
			inUse,
			overview(
				counts("a", [2, 2, 0, 0], 4),
				counts("b", [10, 10, 1, 0], 5),
				counts("c", [10, 7, 2, 1], 5),
			),
		);
		expect(suspects.filter(({ suspect }) => suspect).map(({ slug }) => slug)).toStrictEqual(["c"]);
	});

	it("keeps a withheld count apart from zero", () => {
		const hidden = { ...counts("a", [0, 0, 0, 0]), results: null };
		expect(practiceResultsRows(inUse, overview(hidden))[0]?.now).toBeNull();
	});
});
