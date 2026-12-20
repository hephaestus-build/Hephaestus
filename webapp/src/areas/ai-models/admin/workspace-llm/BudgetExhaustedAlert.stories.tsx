import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { BudgetExhaustedAlert } from "./BudgetExhaustedAlert";

const meta = preview.meta({
	component: BudgetExhaustedAlert,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { scope: "own", context: "models", workspaceSlug: "acme" },
});

/** A cap that is reached needs no explanation beyond the reset day, so no docs link. */
export const ProviderCapReached = meta.story({
	args: { scope: "own", verdict: "EXHAUSTED" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: /no confirmed cost/u })).toBeNull();
	},
});

/** "Unverified measurements" is explained only in the admin guide, so the alert links it. */
export const ProviderCapUnenforceable = meta.story({
	args: { scope: "own", verdict: "UNVERIFIABLE" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Why usage has no confirmed cost (opens in a new tab)" }),
		).toHaveAttribute(
			"href",
			expect.stringMatching(/\/admin\/ai-providers#missing-prices-and-unverified-measurements$/u),
		);
	},
});

export const SharedBudgetReached = meta.story({
	args: { scope: "shared", verdict: "EXHAUSTED" },
});

/** Only an instance admin can price a shared model, so the workspace admin reads why in the admin guide. */
export const SharedBudgetUnverifiable = meta.story({
	args: { scope: "shared", verdict: "UNVERIFIABLE" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Why usage has no confirmed cost (opens in a new tab)" }),
		).toHaveAttribute(
			"href",
			expect.stringMatching(/\/admin\/ai-providers#missing-prices-and-unverified-measurements$/u),
		);
	},
});

export const ProviderCapReachedOnUsagePage = meta.story({
	args: { scope: "own", verdict: "EXHAUSTED", context: "usage" },
});

export const SharedBudgetReachedOnUsagePage = meta.story({
	args: { scope: "shared", verdict: "EXHAUSTED", context: "usage" },
});
