import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectAmountRejected } from "@/stories/budget-amount-field";
import { expectSettledVisible } from "@/stories/overlay";

import { BudgetAmountDialog, type BudgetAmountDialogProps } from "./BudgetAmountDialog";
import type { Fx } from "./fx";

const capDialog = async () => within(await screen.findByRole("dialog"));

const EUR: Fx = {
	currencyCode: "EUR",
	ratePerUsd: 0.878966,
	rateDate: new Date("2026-07-24T00:00:00.000Z"),
	source: "ECB",
};

const meta = preview.meta({
	component: BudgetAmountDialog,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		open: true,
		title: "Set monthly cap",
		description: "At the cap, that work pauses until the month resets. Enter $0 to pause now.",
		fieldLabel: "Monthly cap (USD)",
		submitLabel: "Save cap",
		removeLabel: "Remove cap",
		currentValueUsd: 25,
		pending: false,
		serverError: null,
		onOpenChange: fn(),
		onSubmit: fn(),
	},
});

export const WithExistingCap = meta.story();

export const Uncapped = meta.story({
	args: { currentValueUsd: null },
});

export const Pending = meta.story({
	args: { pending: true },
});

export const ServerRejection = meta.story({
	args: { serverError: "Monthly cap must not exceed 99999999.99." },
});

const rejects =
	(typed: string, reason: RegExp) =>
	async ({ args }: StoryContext<BudgetAmountDialogProps>) =>
		expectAmountRejected({
			fieldLabel: /monthly cap/iu,
			submitLabel: /save cap/iu,
			typed,
			reason,
			onSubmit: args.onSubmit,
		});

export const InvalidEmptyValue = meta.story({ play: rejects("", /enter an amount/iu) });

/** The field snaps a typed amount to a whole cent when it is committed, so no sub-cent amount reaches the server. */
export const SubCentValueSnapsToACent = meta.story({
	play: async ({ args }) => {
		const dialog = await capDialog();
		const input = dialog.getByLabelText(/monthly cap/iu);
		await userEvent.clear(input);
		await userEvent.type(input, "25.005");
		await userEvent.click(dialog.getByRole("button", { name: /save cap/iu }));

		await expect(args.onSubmit).toHaveBeenCalledOnce();
		await expect(args.onSubmit).toHaveBeenCalledWith(expect.toBeOneOf([25, 25.01]));
	},
});

/** The minus sign is refused in a field whose minimum is zero, so a negative amount cannot be typed. */
export const NegativeSignIsRefused = meta.story({
	play: async ({ args }) => {
		const dialog = await capDialog();
		const input = dialog.getByLabelText(/monthly cap/iu);
		await userEvent.clear(input);
		await userEvent.type(input, "-5");
		await expect(input).toHaveValue("5");
		await userEvent.click(dialog.getByRole("button", { name: /save cap/iu }));
		await expect(args.onSubmit).toHaveBeenCalledWith(5);
	},
});

/** The estimate rounds to whole units: to the cent beside a round `$50` it would overclaim. */
export const WithLiveCurrencyHint = meta.story({
	args: { currentValueUsd: 50, fx: EUR, isCurrentMonth: true },
	play: async ({ args }) => {
		const dialog = await capDialog();
		await expectSettledVisible(await dialog.findByText(/at today’s rate\./u));
		dialog.getByLabelText("about 44 euros");

		const input = dialog.getByLabelText(/monthly cap/iu);
		await userEvent.clear(input);
		await userEvent.type(input, "120");
		await expectSettledVisible(await dialog.findByLabelText("about 105 euros"));

		// An empty field has nothing to estimate, so the hint leaves rather than reading "≈ €0".
		await userEvent.clear(input);
		await expect(dialog.queryByText(/at today’s rate/u)).toBeNull();
		await expect(args.onSubmit).not.toHaveBeenCalled();
	},
});

export const OnAClosedMonthTheHintIsWithdrawn = meta.story({
	args: { currentValueUsd: 50, fx: EUR, isCurrentMonth: false },
});

export const WithoutCurrencyHint = meta.story({
	play: async () => {
		const dialog = await capDialog();
		await expect(dialog.queryByText(/at today’s rate/u)).toBeNull();
	},
});

/** `0` is an amount, not the empty field it resembles — and not a second way to remove a cap. */
export const ZeroPausesImmediately = meta.story({
	play: async ({ args }) => {
		const dialog = await capDialog();
		const input = dialog.getByLabelText(/monthly cap/iu);
		await userEvent.clear(input);
		await userEvent.type(input, "0");
		await userEvent.click(dialog.getByRole("button", { name: /save cap/iu }));

		await expect(input).toBeValid();
		await expect(dialog.queryByRole("alert")).toBeNull();
		dialog.getByRole("button", { name: /remove cap/iu });
		await expect(args.onSubmit).toHaveBeenCalledWith(0);
	},
});
