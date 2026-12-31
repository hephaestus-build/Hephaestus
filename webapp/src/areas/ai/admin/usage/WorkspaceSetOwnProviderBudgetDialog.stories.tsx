import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import { expectAmountRejected } from "@/stories/budget-amount-field";
import { expectControlOnScreen, expectDialogFitsViewport } from "@/stories/reflow";

import { WorkspaceSetOwnProviderBudgetDialog } from "./WorkspaceSetOwnProviderBudgetDialog";

const capDialog = async () => within(await screen.findByRole("dialog"));

/** The workspace's cap on spend through its own provider — their money, so theirs to change. */
const meta = preview.meta({
	component: WorkspaceSetOwnProviderBudgetDialog,
	render: renderDialog(WorkspaceSetOwnProviderBudgetDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		currentCapUsd: 25,
		currentChoice: "LIMIT",
		pending: false,
		serverError: null,
		onOpenChange: fn(),
		onSubmit: fn(),
	},
});

export const WithExistingCap = meta.story();

export const NotChosen = meta.story({
	args: { currentCapUsd: null, currentChoice: "NOT_CHOSEN" },
});

export const Pending = meta.story({
	args: { pending: true },
});

/** The rejection lands beside the value that caused it, not in a toast that outlives it. */
export const ServerRejectionSitsAtTheField = meta.story({
	args: { serverError: "Monthly cap must not exceed 99999999.99." },
	play: async () => {
		const dialog = await capDialog();
		const field = dialog.getByRole("textbox", { name: /monthly cap/iu });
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
		for (const name of [/save cap/iu, /no limit/iu, /^cancel$/iu, /^close$/iu]) {
			await expectControlOnScreen(dialog.getByRole("button", { name }));
		}
	},
});

/** No limit submits `null` — not `0`, which would pause everything instead. */
export const ChooseNoLimit = meta.story({
	play: async ({ args }) => {
		const dialog = await capDialog();

		await expect(dialog.getByLabelText(/monthly cap/iu)).toHaveValue("25");

		await userEvent.click(dialog.getByRole("button", { name: /no limit/iu }));

		await expect(args.onSubmit).toHaveBeenCalledWith(null);
	},
});

export const NoLimitChosenOffersOnlyAnAmount = meta.story({
	args: { currentCapUsd: null, currentChoice: "NO_LIMIT" },
	play: async () => {
		const dialog = await capDialog();
		await expect(dialog.getByLabelText(/monthly cap/iu)).toHaveValue("");
		await expect(dialog.queryByRole("button", { name: /no limit/iu })).toBeNull();
	},
});
