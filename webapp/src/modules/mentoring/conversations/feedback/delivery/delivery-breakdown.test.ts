import { describe, expect, it } from "vitest";

import { deliveredByDestinationCounts } from "@/mocks/fixtures/review-overview";
import { deliveredByDestination, withheldByReason } from "./delivery-breakdown";

const SCOPE = { from: "2026-09-10", to: "2026-10-09" };
/** The scope as a Feedback link carries it: every key, the ones it does not narrow by empty. */
const SEARCH = { ...SCOPE, practiceSlug: undefined };

describe("deliveredByDestination", () => {
	it("counts delivered feedback per destination and tool", () => {
		const rows = deliveredByDestination(
			{ byDestination: deliveredByDestinationCounts, partlyDelivered: 0 },
			SCOPE,
		);
		expect(rows.map((row) => [row.key, row.count])).toStrictEqual([
			["GITHUB", 8],
			["CONVERSATION", 2],
			["PRACTICE_PAGE", 4],
		]);
		expect(rows[0]?.target).toStrictEqual({
			list: "feedback",
			search: { ...SEARCH, state: ["DELIVERED"], destination: ["ON_WORK"], tool: "GITHUB" },
		});
	});

	it("leaves out a destination that delivered nothing", () => {
		const rows = deliveredByDestination(
			{
				byDestination: [{ destination: "ON_WORK", tool: "GITLAB", count: 0 }],
				partlyDelivered: 0,
			},
			SCOPE,
		);
		expect(rows).toStrictEqual([]);
	});

	it("does not link a count that the list cannot select", () => {
		const rows = deliveredByDestination(
			{
				byDestination: [
					{ destination: "ON_WORK", tool: null, count: 1 },
					{ destination: "ON_WORK", tool: "NEW_TOOL", count: 2 },
					{ destination: "CONVERSATION", tool: null, count: 3 },
				],
				partlyDelivered: 0,
			},
			SCOPE,
		);
		expect(rows.map((row) => [row.def.label, row.target])).toStrictEqual([
			["On the work", undefined],
			["On the work", undefined],
			["In conversation", undefined],
		]);
	});

	it("counts partly delivered feedback in its own row, which opens only that feedback", () => {
		const rows = deliveredByDestination({ byDestination: [], partlyDelivered: 2 }, SCOPE);
		expect(rows.map((row) => [row.key, row.def.label, row.count])).toStrictEqual([
			["PARTLY_DELIVERED", "Partly delivered", 2],
		]);
		expect(rows[0]?.target).toStrictEqual({
			list: "feedback",
			search: { ...SEARCH, partlyDelivered: true },
		});
	});
});

describe("withheldByReason", () => {
	it("groups the reasons as the Why withheld filter does, then the rejected", () => {
		const rows = withheldByReason(
			[
				{ reason: "ITEM_MERGED", description: "", count: 2 },
				{ reason: "ITEM_CLOSED", description: "", count: 1 },
				{ reason: "NO_AI", description: "", count: 1 },
			],
			{ rejected: 2 },
			SCOPE,
		);
		expect(rows.map((row) => [row.key, row.def.label, row.count])).toStrictEqual([
			["WORK_MOVED_ON", "The work moved on", 3],
			["PERSON", "The person’s choice", 1],
			["REJECTED", "Rejected", 2],
		]);
		expect(rows[0]?.target?.search).toStrictEqual({
			...SEARCH,
			state: ["WITHHELD"],
			withheldFamily: ["WORK_MOVED_ON"],
		});
		expect(rows[2]?.target?.search).toStrictEqual({ ...SEARCH, state: ["REJECTED"] });
	});

	it("names the withheld feedback whose reason it does not know, without a link", () => {
		const rows = withheldByReason(
			[
				{ reason: "VOLUME_CAPPED", description: "", count: 1 },
				{ reason: "SOMETHING_NEW", description: "", count: 2 },
			],
			{ rejected: 0 },
			SCOPE,
		);
		expect(rows.at(-1)).toMatchObject({ key: "UNKNOWN", count: 2 });
		expect(rows.at(-1)?.target).toBeUndefined();
	});
});
