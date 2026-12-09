import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import type { ReviewFileCoverage } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { WITHHELD_CONTENT } from "@/components/practice-vocabulary/review-content-state";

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
	it("shows each file a review covered with its mark", () => {
		show(COVERAGE);
		const readme = screen.getByRole("treeitem", { name: "README.md" });
		expect(readme.getAttribute("aria-describedby")).not.toBeNull();
		expect(screen.getByRole("tree", { name: "Per file" }).textContent).toContain("Reviewed");
	});

	it("says it does not list the left-out files when their list is missing, and never a zero", () => {
		show({ ...COVERAGE, excluded: null, excludedCount: null, excludedTruncated: null });
		expect(screen.getByText("This review does not list the files it left out.")).not.toBeNull();
		expect(screen.queryByText(/^0 /u)).toBeNull();
	});

	it("counts the left-out files without a split by reason when their list is capped", () => {
		show({
			...COVERAGE,
			excluded: [{ path: "a.bin", reason: "BINARY_FILE" }],
			excludedCount: 10_001,
			excludedTruncated: true,
		});
		expect(screen.getByText("10,001 files were too large or binary.")).not.toBeNull();
		expect(screen.queryByText(/Binary files, so/u)).toBeNull();
	});

	it("names no cause when the reviewed version is gone", () => {
		show({ ...COVERAGE, contentState: "UNAVAILABLE", files: [], practices: [] });
		expect(screen.getByText(WITHHELD_CONTENT.UNAVAILABLE)).not.toBeNull();
		expect(screen.queryByRole("tree")).toBeNull();
	});
});
