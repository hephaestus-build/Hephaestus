import { describe, expect, it } from "vitest";

import type { ReviewPair, ReviewPairStatus } from "@tumaet/hephaestus-sdk/generated/types.gen";

import { coverageOf, coverageTree } from "./coverage-tree";

function pair(
	practiceSlug: string,
	status: ReviewPairStatus,
	resultId: string | null = null,
): ReviewPair {
	return { practiceSlug, status, reason: null, resultId };
}

const NAMES: Record<string, string> = { tests: "Tests cover the change", docs: "Docs explain it" };
const practiceName = (slug: string) => NAMES[slug] ?? slug;
const observationHref = (resultId: string) => `/observations/${resultId}`;

describe("coverageOf", () => {
	it("is Reviewed when every pair was judged or reused", () => {
		expect(coverageOf([pair("tests", "JUDGED"), pair("docs", "REUSED")]).mark).toBe("REVIEWED");
	});

	it("is Not reviewed when no pair was reviewed", () => {
		expect(coverageOf([pair("tests", "NOT_REVIEWED")]).mark).toBe("NOT_REVIEWED");
	});

	it("is Partly reviewed with a reviewed pair and a not reviewed pair", () => {
		expect(coverageOf([pair("tests", "JUDGED"), pair("docs", "NOT_REVIEWED")]).mark).toBe(
			"PARTLY_REVIEWED",
		);
	});

	it("is Planned while any pair is still listed", () => {
		expect(coverageOf([pair("tests", "JUDGED"), pair("docs", "LISTED")]).mark).toBe("PLANNED");
	});

	it("counts a withheld pair apart and never as not reviewed", () => {
		const coverage = coverageOf([pair("tests", "JUDGED"), pair("docs", "WITHHELD")]);
		expect(coverage.mark).toBe("REVIEWED");
		expect(coverage.withheld).toBe(1);
		expect(coverage.notReviewed).toBe(0);
	});

	it("never reads a status this build does not know as withheld", () => {
		const unknown = Object.assign(pair("tests", "JUDGED"), { status: "SKIPPED_LATER" });
		expect(coverageOf([unknown])).toStrictEqual({
			mark: "UNKNOWN",
			withheld: 0,
			reviewed: 0,
			notReviewed: 0,
			listed: 0,
		});
	});

	it("is at most Partly reviewed when a pair has a status this build does not know", () => {
		const unknown = Object.assign(pair("tests", "JUDGED"), { status: "SKIPPED_LATER" });
		expect(coverageOf([unknown, pair("docs", "JUDGED")]).mark).toBe("PARTLY_REVIEWED");
	});

	it("is only Withheld when every pair was withheld", () => {
		expect(coverageOf([pair("tests", "WITHHELD"), pair("docs", "WITHHELD")])).toStrictEqual({
			mark: "WITHHELD",
			withheld: 2,
			reviewed: 0,
			notReviewed: 0,
			listed: 0,
		});
	});
});

describe("coverageTree", () => {
	const tree = coverageTree(
		[
			{ path: "src/a.ts", pairs: [pair("tests", "JUDGED", "r1"), pair("docs", "WITHHELD")] },
			{ path: "src/b.ts", pairs: [pair("tests", "NOT_REVIEWED")] },
			{ path: "README.md", pairs: [pair("docs", "REUSED", "r2")] },
		],
		practiceName,
		observationHref,
	);

	it("puts one leaf per practice under each file, linked only when it has an observation", () => {
		const src = tree.items.find((item) => item.value === "src");
		const a = src?.children?.find((item) => item.value === "src/a.ts");
		expect(a?.children).toStrictEqual([
			{ value: "src/a.ts#tests", label: "Tests cover the change", href: "/observations/r1" },
			{ value: "src/a.ts#docs", label: "Docs explain it" },
		]);
	});

	it("rolls every pair under a folder into its mark", () => {
		expect(tree.coverage.get("src")).toStrictEqual({
			mark: "PARTLY_REVIEWED",
			withheld: 1,
			reviewed: 1,
			notReviewed: 1,
			listed: 0,
		});
		expect(tree.coverage.get("README.md")?.mark).toBe("REVIEWED");
		expect(tree.coverage.get("src/a.ts#docs")?.mark).toBe("WITHHELD");
	});

	it("keeps each pair's row for its reason and link", () => {
		expect(tree.pairs.get("src/b.ts#tests")).toStrictEqual({
			path: "src/b.ts",
			practiceName: "Tests cover the change",
			pair: pair("tests", "NOT_REVIEWED"),
		});
	});

	it("has no rows without files", () => {
		expect(coverageTree([], practiceName, observationHref).items).toStrictEqual([]);
	});
});
