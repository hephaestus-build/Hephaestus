import { describe, expect, it } from "vitest";

import { listReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";

import { keepSameWorkspace } from "./keep-same-subject";

const rows = { pages: [], pageParams: [] };

function listOf(workspaceSlug: string, query: { practiceSlug?: string; status?: string[] }) {
	return listReviewsInfiniteOptions({ path: { workspaceSlug }, query });
}

describe("keepSameWorkspace", () => {
	it("keeps the rows while the filters of the same workspace change", () => {
		const keep = keepSameWorkspace("acme");
		expect(keep(rows, listOf("acme", { practiceSlug: "small-changes", status: ["FAILED"] }))).toBe(
			rows,
		);
	});

	it("never lets the rows of another workspace stand in", () => {
		const keep = keepSameWorkspace("acme");
		expect(keep(rows, listOf("tutors", {}))).toBeUndefined();
		expect(keep(rows, undefined)).toBeUndefined();
	});
});
