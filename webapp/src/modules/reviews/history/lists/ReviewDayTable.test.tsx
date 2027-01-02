import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import type { ItemRef } from "@/api/types.gen";
import { Table, TableBody, TableRow } from "@/components/ui/table";
import { outlineDocument, reviewItem, trackerIssue } from "@/mocks/fixtures/review-items";

import { ReviewItemCell } from "@/modules/reviews/history/shared/ReviewItemCell";

/** The cell's text: the name, then the line under it. */
function workCell(item: ItemRef): string | null {
	render(
		<Table>
			<TableBody>
				<TableRow>
					<ReviewItemCell item={item} linked={false} />
				</TableRow>
			</TableBody>
		</Table>,
	);
	return screen.getByRole("cell").textContent;
}

function workTitle(reference: typeof reviewItem.reference) {
	return reference.title ?? reference.nativeLabel;
}
describe("ReviewItemCell", () => {
	it.each([trackerIssue, reviewItem, outlineDocument])(
		"names $kind without nesting another control in the row",
		(item) => {
			const cell = workCell(item);
			expect(cell).toContain(item.reference.nativeLabel);
			expect(cell).toContain(item.reference.origin.name);
			expect(cell).toContain(workTitle(item.reference));
			expect(screen.queryByRole("link")).toBeNull();
			expect(screen.queryByRole("button")).toBeNull();
		},
	);
	it("shows neither a previous title nor a destination for unavailable work", () => {
		expect(workCell({ ...reviewItem, reference: { availability: "UNAVAILABLE" } })).toBe(
			"Work unavailable",
		);
		expect(screen.queryByRole("link")).toBeNull();
	});
});
