import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";

import { WorkspaceBudgetSnapshot } from "./WorkspaceBudgetSnapshot";

const unmeasured = { calls: 0, upperBoundUsd: 0 };
const report: WorkspaceLlmUsageReport = {
	month: "2026-10",
	byDay: [],
	byJobType: [],
	instanceBudgetChoice: "LIMIT",
	instanceBudgetVerdict: "WITHIN",
	instanceMonthlyBudgetUsd: 100,
	instancePaused: false,
	instanceTotalCostUsd: 41,
	instanceUnmeasured: unmeasured,
	ownProviderBudgetChoice: "NO_LIMIT",
	ownProviderBudgetVerdict: "WITHIN",
	ownProviderInUse: false,
	ownProviderPaused: false,
	ownProviderTotalCostUsd: 0,
	ownProviderUnmeasured: unmeasured,
	unpricedEventCount: 0,
};

const meta = preview.meta({
	component: WorkspaceBudgetSnapshot,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "acme",
		now: new Date("2026-10-20T09:30:00Z"),
		view: { status: "ready", report },
	},
});

export const AtCurrentPace = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("progressbar", { name: "Shared models budget used" }),
		).toBeVisible();
		await expect(canvas.getByText(/at this pace by month end/u)).toBeVisible();
	},
});

export const Loading = meta.story({ args: { view: { status: "loading" } } });
export const ReadError = meta.story({
	args: {
		view: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});
