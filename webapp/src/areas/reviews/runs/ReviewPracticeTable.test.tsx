import { render, screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import type { CheckList } from "@/api/types.gen";
import { daysBefore } from "@/stories/story-clock";

import { metOwnCheck, notMetOwnCheck } from "@/mocks/fixtures/review-items";
import { ReviewPracticeTable } from "./ReviewPracticeTable";

function table(checks: CheckList[]) {
	return (
		<ReviewPracticeTable
			checks={checks}
			groupOf={() => undefined}
			filters={{}}
			onFiltersChange={vi.fn()}
			emptyMessage="No checks."
		/>
	);
}

describe("checks marked incorrect", () => {
	it("keeps a marked result distinguishable from its sibling, then restores it", () => {
		const valid = notMetOwnCheck;
		const marked: CheckList = { ...metOwnCheck, markedIncorrectAt: daysBefore(1) };
		const { rerender } = render(table([marked, valid]));
		const rows = within(screen.getByRole("table", { name: "Every practice in this review" }));
		expect(rows.getAllByText("Marked incorrect")).toHaveLength(1);
		rows.getByText("Two controllers query the database directly");

		rerender(table([{ ...marked, markedIncorrectAt: undefined }, valid]));
		expect(rows.queryByText("Marked incorrect")).toBeNull();
		rows.getByText("Two controllers query the database directly");
	});
});
