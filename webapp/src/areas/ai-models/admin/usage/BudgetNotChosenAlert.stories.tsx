import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { BudgetNotChosenAlert } from "./BudgetNotChosenAlert";

/**
 * Both consoles render it. The words name who chooses: a workspace admin for the provider cap, an
 * instance admin for the shared-model budget.
 */
const meta = preview.meta({
	component: BudgetNotChosenAlert,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { purse: "OWN_PROVIDER", subjectName: null },
});

/** On the workspace's own page, its admin is the one who chooses. */
export const OwnProviderCap = meta.story({
	play: async ({ canvas }) => {
		const alert = await canvas.findByRole("status");
		await expect(alert).toHaveTextContent("Choose a cap for your own provider");
		await expect(alert).toHaveTextContent(
			"Nobody has chosen this cap yet, so paid models on your own provider wait. Choose a monthly amount or No limit.",
		);
	},
});

/** The workspace admin reads it, but an instance admin chooses. */
export const SharedModelBudget = meta.story({
	args: { purse: "SHARED" },
	play: async ({ canvas }) => {
		const alert = await canvas.findByRole("status");
		await expect(alert).toHaveTextContent("No shared-model budget is chosen yet");
		await expect(alert).toHaveTextContent(
			"Paid shared models wait until an instance admin chooses a monthly amount or No limit for this workspace.",
		);
	},
});

/** On the instance console, the instance admin reads it and chooses. */
export const SharedModelBudgetOfANamedWorkspace = meta.story({
	args: { purse: "SHARED", subjectName: "Acme" },
	play: async ({ canvas }) => {
		const alert = await canvas.findByRole("status");
		await expect(alert).toHaveTextContent("Acme has no shared-model budget yet");
		await expect(alert).toHaveTextContent(
			"Its paid shared models wait. Choose a monthly amount or No limit.",
		);
	},
});

/** On the instance console, the provider cap is the workspace's own money, so its admins choose. */
export const ProviderCapOfANamedWorkspace = meta.story({
	args: { subjectName: "Acme" },
	play: async ({ canvas }) => {
		const alert = await canvas.findByRole("status");
		await expect(alert).toHaveTextContent("Acme has no provider cap yet");
		await expect(alert).toHaveTextContent(
			"Paid models on its own provider wait until Acme’s admins choose a monthly amount or No limit.",
		);
	},
});

export const Dark = meta.story({
	args: { purse: "SHARED", subjectName: "Acme" },
	globals: { theme: "dark" },
});
