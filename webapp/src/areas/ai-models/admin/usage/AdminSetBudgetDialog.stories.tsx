import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { expectAmountRejected } from "@/stories/budget-amount-field";

import { AdminSetBudgetDialog } from "./AdminSetBudgetDialog";

const meta = preview.meta({
	component: AdminSetBudgetDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<AdminSetBudgetDialog
					{...args}
					workspace={open ? args.workspace : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		workspace: {
			workspaceSlug: "example-workspace",
			displayName: "Example Workspace",
			instanceMonthlyBudgetUsd: 25,
			instanceTotalCostUsd: 25.0142,
			instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
			ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
			ownProviderTotalCostUsd: 0,
			events: 118,
			instanceBudgetChoice: "LIMIT",
			ownProviderBudgetChoice: "NO_LIMIT",
			instanceBudgetVerdict: "EXHAUSTED",
			ownProviderBudgetVerdict: "WITHIN" as const,
			ownProviderPaused: false,
			ownProviderInUse: false,
			instancePaused: false,
		},
		pending: false,
		onOpenChange: fn(),
		onSubmit: fn(),
	},
});

export const WithExistingCap = meta.story();

/** The upgrade kept no limit without a person's choice; the dialog offers No limit to confirm it. */
export const NoLimitNotChosenByPerson = meta.story({
	args: {
		workspace: {
			workspaceSlug: "sandbox",
			displayName: "Sandbox",
			instanceTotalCostUsd: 0.42,
			instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
			ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
			ownProviderTotalCostUsd: 0,
			events: 3,
			instanceBudgetChoice: "NO_LIMIT_NOT_CHOSEN_BY_PERSON",
			ownProviderBudgetChoice: "NO_LIMIT",
			instanceBudgetVerdict: "WITHIN",
			ownProviderBudgetVerdict: "WITHIN" as const,
			ownProviderPaused: false,
			ownProviderInUse: false,
			instancePaused: false,
		},
	},
});

export const Pending = meta.story({
	args: { pending: true },
});

/** The server refused the amount; its reason sits at the field. */
export const ServerRejectionSitsAtTheField = meta.story({
	args: { serverError: "Monthly budget must not exceed 99999999.99." },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		const field = dialog.getByRole("textbox", { name: "Monthly budget (USD)" });
		await expect(field).toHaveAttribute("aria-invalid", "true");
		await expect(field).toHaveAccessibleDescription(/must not exceed/iu);
	},
});

/** The caller names the field and the button; an empty amount is refused with the caller's words. */
export const PassesItsFieldAndButtonCopyThrough = meta.story({
	// The dialog is portalled, so {@link expectAmountRejected} queries the document, not the canvas.
	play: async ({ args }) =>
		expectAmountRejected({
			fieldLabel: /monthly budget/iu,
			submitLabel: /save budget/iu,
			typed: "",
			reason: /enter an amount/iu,
			onSubmit: args.onSubmit,
		}),
});
