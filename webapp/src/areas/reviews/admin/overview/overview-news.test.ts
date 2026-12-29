import { describe, expect, it } from "vitest";

import { overviewPeriod, scopeOf, type Workspace } from "@/stories/linked-overview-fixtures";

import { overviewNews } from "./overview-news";
import { earlierCounts, type OverviewPeriod, reviewsAt } from "./overview-period";

function news(workspace: Workspace, change: (current: OverviewPeriod) => void = () => undefined) {
	const current = overviewPeriod(workspace, "30d");
	change(current);
	return overviewNews({
		current,
		previous: overviewPeriod(workspace, "30d", true),
		previousName: "the previous 30 days",
		scope: scopeOf(current),
	});
}

describe("overviewNews", () => {
	it("leads with feedback that could not be delivered, and its days hold every failure", () => {
		const { buckets, feedback } = overviewPeriod("broken", "30d").overview;
		const failed = String(feedback?.failed);
		const failures = buckets.map(({ breakdown }) => breakdown?.feedback?.FAILED);
		const items = news("broken");
		expect(items[0]).toMatchObject({
			key: "failed-feedback",
			days: { from: 27, to: 29 },
		});
		expect(items[0]?.text).toContain(`${failed} pieces of feedback`);
		expect(failures.slice(0, 27).every((count) => count === 0)).toBe(true);
	});

	it("says nothing about failures when the days do not add up to the total", () => {
		const items = news("broken", ({ overview }) => {
			Object.assign(overview, { feedback: { ...overview.feedback, failed: 999 } });
		});
		expect(items.map(({ key }) => key)).not.toContain("failed-feedback");
	});

	it("links the practice with most Not met results before a small rise in unclear results", () => {
		const items = news("normal");
		expect(items[1]).toMatchObject({
			key: "not-met-practice",
			text: "“Errors carry their context” accounts for 19 of 35 results marked “Not met”.",
			records: { list: "results", search: { outcome: ["NOT_MET"] } },
		});
	});

	it("compares unclear results with a known zero, but never with a hidden number", () => {
		const current = overviewPeriod("normal", "30d");
		const previous = overviewPeriod("normal", "30d", true);
		current.overview.practices = current.overview.practices.filter(
			(row) => row.results?.couldNotDetermine === 6,
		);
		const read = () =>
			overviewNews({
				current,
				previous,
				previousName: "the previous 30 days",
				scope: scopeOf(current),
			});
		const headline = () => read().find(({ key }) => key === "undecided-practice");
		expect(headline()?.text).toBe(
			"Hephaestus recorded 6 “Could not determine” results for “The change explains itself”, up from 0 in the previous 30 days.",
		);
		previous.overview.practices = previous.overview.practices.map((row) => ({
			...row,
			results: null,
		}));
		expect(headline()).toBeUndefined();
	});

	it("leaves a small rise in unclear results out of a long period", () => {
		const items = news("normal", ({ overview }) => {
			overview.practices = overview.practices.filter((row) => row.results?.couldNotDetermine === 6);
			overview.buckets = [
				{ start: overview.from, results: 901, reviews: 54, feedback: 40, breakdown: null },
			];
		});
		expect(items.map(({ key }) => key)).not.toContain("undecided-practice");
	});

	it("does not call a fall what only the unfinished day explains", () => {
		const current = overviewPeriod("busy", "7d");
		const previous = structuredClone(current);
		previous.overview.buckets.splice(6, 1, {
			start: new Date(0),
			reviews: 6000,
			results: 0,
			feedback: 0,
			breakdown: null,
		});
		const items = overviewNews({
			current,
			previous,
			previousName: "the previous 7 days",
			scope: scopeOf(current),
		});
		expect(items.map(({ key }) => key)).not.toContain("volume");
	});

	it("never gives more than two sentences", () => {
		for (const workspace of ["normal", "quiet", "busy", "broken", "documents"] as const) {
			expect(news(workspace).length).toBeLessThanOrEqual(2);
		}
	});
});

it("sets each day of a month against the same weekday", () => {
	const current = overviewPeriod("busy", "30d");
	const previous = overviewPeriod("busy", "30d", true);
	const earlier = earlierCounts(current, previous, reviewsAt);
	expect(earlier?.counts[0]).toBe(previous.overview.buckets[2]?.reviews);
	expect(earlier?.counts[28]).toBe(current.overview.buckets[0]?.reviews);
});
