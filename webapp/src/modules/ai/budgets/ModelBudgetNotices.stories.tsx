import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { usageReport } from "@/modules/ai/usage/fixtures";
import { ModelBudgetNotices } from "./ModelBudgetNotices";

const meta = preview.meta({
	component: ModelBudgetNotices,
	parameters: { layout: "padded" },
	args: { workspaceSlug: "acme" },
});

const own = {
	ownProviderInUse: true,
	ownProviderPaused: true,
	ownProviderBudgetVerdict: "EXHAUSTED",
	ownProviderBudgetChoice: "LIMIT",
	ownProviderMonthlyBudgetUsd: 10,
	ownProviderTotalCostUsd: 10,
} as const;
const shared = {
	instancePaused: true,
	instanceBudgetVerdict: "EXHAUSTED",
	instanceTotalCostUsd: 25,
} as const;
export const BothPaused = meta.story({
	args: { usage: { ...usageReport(), ...own, ...shared } },
	play: async ({ canvas }) => {
		const alerts = canvas.getAllByRole("alert");
		await expect(alerts).toHaveLength(2);
		await expect(alerts[0]).toHaveTextContent("Your provider cap is reached");
		await expect(alerts[1]).toHaveTextContent("Shared-model budget reached");
	},
});
export const OrganizationPaused = meta.story({
	args: { usage: { ...usageReport(), ...own, ...shared, organizationLimitReached: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Paused by your organization");
	},
});
export const OwnProviderPaused = meta.story({
	args: { usage: { ...usageReport(), ...own } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Your provider cap is reached");
	},
});
export const SharedPaused = meta.story({
	args: { usage: { ...usageReport(), ...shared } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Shared-model budget reached");
	},
});
export const WithinBudget = meta.story({
	args: { usage: usageReport() },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});
