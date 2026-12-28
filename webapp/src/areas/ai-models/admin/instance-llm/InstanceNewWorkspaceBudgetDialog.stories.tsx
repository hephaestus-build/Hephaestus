import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { InstanceNewWorkspaceBudgetDialog } from "./InstanceNewWorkspaceBudgetDialog";

const meta = preview.meta({
	component: InstanceNewWorkspaceBudgetDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<InstanceNewWorkspaceBudgetDialog
					{...args}
					budget={open ? args.budget : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		budget: { choice: "NOT_CHOSEN" },
		pending: false,
		onOpenChange: fn(),
		onSubmit: fn(),
	},
});

/** No default yet: the dialog offers an amount or No limit. */
export const NotSet = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("textbox", { name: "Monthly budget (USD)" })).toHaveValue("");
		await userEvent.click(dialog.getByRole("button", { name: "No limit" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(null);
	},
});

export const ChangesAnAmount = meta.story({
	args: { budget: { choice: "LIMIT", monthlyBudgetUsd: 40 } },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		const field = dialog.getByRole("textbox", { name: "Monthly budget (USD)" });
		await userEvent.clear(field);
		await userEvent.type(field, "25");
		await userEvent.click(dialog.getByRole("button", { name: "Save default" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(25);
	},
});

/** A default of No limit can only be replaced with an amount here, or cleared on the card. */
export const ReplacesNoLimit = meta.story({
	args: { budget: { choice: "NO_LIMIT" } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.queryByRole("button", { name: "No limit" })).not.toBeInTheDocument();
	},
});

export const Pending = meta.story({
	args: { budget: { choice: "LIMIT", monthlyBudgetUsd: 40 }, pending: true },
});

/** The server refused the amount; its reason sits at the field. */
export const ServerRejection = meta.story({
	args: { serverError: "Monthly budget must not exceed 99999999.99." },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(
			dialog.getByRole("textbox", { name: "Monthly budget (USD)" }),
		).toHaveAccessibleDescription(/must not exceed/iu);
	},
});
