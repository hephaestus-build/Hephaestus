import { describe, expect, it } from "vitest";

import { mergeTimeQuery, mergeTimesOf } from "./merge-times";

const TYPE = {
	key: "github.pull_request",
	label: "Pull requests",
	provider: "GITHUB",
	kind: "github.pull_request",
};
const answer = (count: number, median?: number, quartiles?: { lower: number; upper: number }) => ({
	groups: [{ by: {}, n: { count, query: `n=${count}` }, median, quartiles }],
});

describe("mergeTimeQuery", () => {
	it("asks for one step of the requests of one type that merged in the days", () => {
		expect(
			mergeTimeQuery("github.pull_request", { from: "2026-12-01", to: "2026-12-31" }, "merge"),
		).toStrictEqual({
			type: ["github.pull_request"],
			stage: "merged",
			from: "2026-12-01",
			to: "2026-12-31",
			measure: "merge",
		});
	});
});

describe("mergeTimesOf", () => {
	it("gives each step the server's median and quartiles in milliseconds, its number and its query", () => {
		const flow = mergeTimesOf(TYPE, {
			"first-review": answer(7, 3600, { lower: 1800, upper: 7200 }),
			merge: answer(9, 86_400, { lower: 43_200, upper: 172_800 }),
		});

		expect(flow).toStrictEqual({
			key: "github.pull_request",
			title: "Pull requests",
			provider: "GITHUB",
			kind: "github.pull_request",
			steps: [
				{
					key: "first-review",
					label: "Time to first review",
					count: 7,
					query: "n=7",
					typical: { median: 3_600_000, middle: { q1: 1_800_000, q3: 7_200_000 } },
				},
				{
					key: "merge",
					label: "Time to merge",
					count: 9,
					query: "n=9",
					typical: { median: 86_400_000, middle: { q1: 43_200_000, q3: 172_800_000 } },
				},
			],
		});
	});

	it("has no figure, and no zero, for a step that no request has", () => {
		const flow = mergeTimesOf(TYPE, { "first-review": answer(0), merge: answer(2, 60) });

		expect(flow?.steps.map(({ key, count, typical }) => ({ key, count, typical }))).toStrictEqual([
			{ key: "first-review", count: 0, typical: undefined },
			{ key: "merge", count: 2, typical: { median: 60_000, middle: undefined } },
		]);
	});

	it("has no row for a step that the read does not answer, and no entry without a row", () => {
		expect(
			mergeTimesOf(TYPE, { "first-review": { groups: [] }, merge: answer(2, 60) })?.steps.map(
				({ key }) => key,
			),
		).toStrictEqual(["merge"]);
		expect(
			mergeTimesOf(TYPE, { "first-review": { groups: [] }, merge: { groups: [] } }),
		).toBeUndefined();
	});
});
