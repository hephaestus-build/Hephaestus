import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { usageReport } from "./fixtures";
import { WorkspaceBudgetSnapshot } from "./WorkspaceBudgetSnapshot";

const meta = preview.meta({
	component: WorkspaceBudgetSnapshot,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "acme",
		range: "30d",
		view: { status: "ready", report: usageReport() },
	},
});

export const SharedModels = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("progressbar", { name: "Shared models budget used" }),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Monthly budget" })).toHaveAttribute(
			"href",
			"/w/acme/models/usage?range=30d",
		);
	},
});

export const Loading = meta.story({ args: { view: { status: "loading" } } });
export const ReadError = meta.story({
	args: {
		view: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});

const monthly = {
	status: "ready" as const,
	report: {
		...usageReport(),
		ownProviderInUse: true,
		ownProviderBudgetChoice: "LIMIT" as const,
		ownProviderTotalCostUsd: 8.88,
		ownProviderMonthlyBudgetUsd: 20,
	},
};
export const TwoPayers = meta.story({ args: { view: monthly } });
