import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import type { FxRateInfo } from "@tumaet/hephaestus-sdk/generated/types.gen";

import { BudgetAmountDialog, type BudgetAmountDialogProps } from "./BudgetAmountDialog";

const eur: FxRateInfo = {
	currencyCode: "EUR",
	ratePerUsd: 0.879,
	rateDate: new Date("2026-07-24T00:00:00.000Z"),
	source: "ECB",
};

function renderDialog(overrides: Partial<BudgetAmountDialogProps> = {}) {
	return render(
		<BudgetAmountDialog
			open
			title="Set monthly cap"
			description="At the cap, that work pauses until the month resets."
			fieldLabel="Monthly cap (USD)"
			submitLabel="Save cap"
			removeLabel="Remove cap"
			currentValueUsd={50}
			pending={false}
			fx={eur}
			isCurrentMonth
			onOpenChange={vi.fn()}
			onSubmit={vi.fn()}
			{...overrides}
		/>,
	);
}

describe("the cap editor's currency hint", () => {
	it("describes the amount error after an invalid submit", async () => {
		const onSubmit = vi.fn();
		renderDialog({ currentValueUsd: null, onSubmit });

		fireEvent.click(screen.getByRole("button", { name: "Save cap" }));

		const amount = screen.getByRole("spinbutton", { name: "Monthly cap (USD)" });
		await waitFor(() => {
			expect(amount.getAttribute("aria-invalid")).toBe("true");
			expect(
				screen.getByRole("spinbutton", {
					name: "Monthly cap (USD)",
					description: "Enter an amount.",
				}),
			).toBe(amount);
		});
		expect(onSubmit).not.toHaveBeenCalled();
	});

	it("withdraws the estimate when the month behind the open dialog closes", () => {
		const { rerender } = renderDialog();
		screen.getByText(/at today’s rate/iu);

		rerender(
			<BudgetAmountDialog
				open
				title="Set monthly cap"
				description="At the cap, that work pauses until the month resets."
				fieldLabel="Monthly cap (USD)"
				submitLabel="Save cap"
				removeLabel="Remove cap"
				currentValueUsd={50}
				pending={false}
				fx={eur}
				isCurrentMonth={false}
				onOpenChange={vi.fn()}
				onSubmit={vi.fn()}
			/>,
		);

		expect(screen.queryByText(/at today’s rate/iu)).toBeNull();
		expect(screen.queryByLabelText(/about 44 euros/iu)).toBeNull();
	});

	it("says nothing about a rate a caller never claimed a month for", () => {
		renderDialog({ isCurrentMonth: undefined });

		expect(screen.queryByText(/at today’s rate/iu)).toBeNull();
	});
});
