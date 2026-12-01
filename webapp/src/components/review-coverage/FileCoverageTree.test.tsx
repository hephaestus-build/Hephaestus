import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import type { ReviewFileCoverage } from "@/api/types.gen";

import { FileCoverageTree } from "./FileCoverageTree";

const COVERAGE: ReviewFileCoverage = {
	reviewId: "review-1",
	status: "CLOSED",
	contentState: "SHOWN",
	practices: [
		{
			practiceSlug: "tests",
			practiceName: "Tests cover the change",
			level: "MEMBER",
			item: null,
			counts: { listed: 0, notReviewed: 0, reused: 0, reviewed: 1, withheld: 0 },
		},
	],
	files: [
		{
			path: "README.md",
			pairs: [{ practiceSlug: "tests", status: "JUDGED", reason: null, resultId: "r1" }],
		},
	],
	fileCount: 1,
	truncated: false,
	excluded: [],
	excludedCount: 0,
	excludedTruncated: false,
};

function show(coverage: ReviewFileCoverage) {
	render(
		<FileCoverageTree
			state={{ status: "ready", coverage }}
			observationHref={(resultId) => `#${resultId}`}
		/>,
	);
}

describe("FileCoverageTree", () => {
	it("shows the files a review covered", () => {
		show(COVERAGE);
		expect(screen.getByRole("tree", { name: "Per file" })).not.toBeNull();
	});

	it("says no left-out files are known once the record expired, and never a zero", () => {
		show({ ...COVERAGE, excluded: null, excludedCount: null, excludedTruncated: null });
		expect(
			screen.getByText("It is no longer known which files this review left out."),
		).not.toBeNull();
	});

	it("counts the left-out files without a split by reason when their list is capped", () => {
		show({
			...COVERAGE,
			excluded: [{ path: "a.bin", reason: "BINARY_FILE" }],
			excludedCount: 10_001,
			excludedTruncated: true,
		});
		expect(screen.getByText("10,001 files were too large or binary.")).not.toBeNull();
	});

	it("names no cause when the reviewed version is gone", () => {
		show({ ...COVERAGE, contentState: "UNAVAILABLE", files: [], practices: [] });
		expect(screen.getByText("Evidence no longer available")).not.toBeNull();
		expect(screen.queryByRole("tree")).toBeNull();
	});
});
