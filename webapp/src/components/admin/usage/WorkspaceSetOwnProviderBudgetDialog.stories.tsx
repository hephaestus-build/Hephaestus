import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectAmountRejected } from "@/stories/budget-amount-field";
import { expectControlOnScreen, expectDialogFitsViewport } from "@/stories/reflow";

import { WorkspaceSetOwnProviderBudgetDialog } from "./WorkspaceSetOwnProviderBudgetDialog";

const capDialog = async () => within(await screen.findByRole("dialog"));

/** The workspace's cap on spend through its own provider — their money, so theirs to change. */
const meta = preview.meta({
	component: WorkspaceSetOwnProviderBudgetDialog,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		open: true,
		currentCapUsd: 25,
		pending: false,
		serverError: null,
		onOpenChange: fn(),
		onSubmit: fn(),
	},
});

export const WithExistingCap = meta.story();

export const Uncapped = meta.story({
	args: { currentCapUsd: null },
});

export const Pending = meta.story({
	args: { pending: true },
});

/** The rejection lands beside the value that caused it, not in a toast that outlives it. */
export const ServerRejectionSitsAtTheField = meta.story({
	args: { serverError: "Monthly cap must not exceed 99999999.99." },
	play: async () => {
		const dialog = await capDialog();
		const field = dialog.getByRole("spinbutton", { name: /monthly cap/iu });
		await expect(field).toHaveAttribute("aria-invalid", "true");
		await expect(field).toHaveAccessibleDescription(/must not exceed/iu);
	},
});

export const PassesItsFieldAndButtonCopyThrough = meta.story({
	play: async ({ args }) =>
		expectAmountRejected({
			fieldLabel: /monthly cap/iu,
			submitLabel: /save cap/iu,
			typed: "",
			reason: /enter an amount/iu,
			onSubmit: args.onSubmit,
		}),
});

/**
 * WCAG 2.2 SC 1.4.10 at 320 px: with a cap in force the footer stacks, so the height bound matters
 * as much as the width.
 */
export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320, 375, 768] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const dialog = await capDialog();
		await expectDialogFitsViewport();
		for (const name of [/save cap/iu, /remove cap/iu, /^cancel$/iu, /^close$/iu]) {
			await expectControlOnScreen(dialog.getByRole("button", { name }));
		}
	},
});

/** Removing submits `null` — uncapped, not `0`, which would pause everything instead. */
export const RemoveCap = meta.story({
	play: async ({ args }) => {
		const dialog = await capDialog();

		await expect(dialog.getByLabelText(/monthly cap/iu)).toHaveValue(25);

		await userEvent.click(dialog.getByRole("button", { name: /remove cap/iu }));

		await expect(args.onSubmit).toHaveBeenCalledWith(null);
	},
});

export const UncappedOffersNoRemoval = meta.story({
	args: { currentCapUsd: null },
	play: async () => {
		const dialog = await capDialog();
		await expect(dialog.getByLabelText(/monthly cap/iu)).toHaveValue(null);
		await expect(dialog.queryByRole("button", { name: /remove cap/iu })).toBeNull();
	},
});
