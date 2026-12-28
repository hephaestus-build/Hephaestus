import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AdminWorkspaceBudget } from "@/areas/ai-models/admin/usage/AdminWorkspaceBudget";
import { orbitDetails } from "../../../../../e2e/screenshots/areas/server";
import { AdminWorkspacePage } from "./AdminWorkspacePage";

const withoutBudget = {
	...orbitDetails,
	usage: {
		...orbitDetails.usage,
		instanceMonthlyBudgetUsd: undefined,
		instanceBudgetChoice: "NOT_CHOSEN",
	},
};

const meta = preview.meta({
	component: AdminWorkspacePage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		state: { status: "ready", details: orbitDetails },
		onChangeBudget: fn(),
		budget: <AdminWorkspaceBudget details={orbitDetails} />,
	},
});

export const WithBudget = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByRole("progressbar", { name: "Shared-model budget used" }),
		).toBeVisible();
		await expect(canvas.getByText("Theo Marsh")).toBeVisible();
		await expect(canvas.getByText("Refused")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Change budget" }));
		await expect(args.onChangeBudget).toHaveBeenCalledWith(orbitDetails);
	},
});

export const WithoutBudget = meta.story({
	args: {
		state: {
			status: "ready",
			details: withoutBudget,
		},
		budget: <AdminWorkspaceBudget details={withoutBudget} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not chosen", { exact: true })).toBeVisible();
		await expect(canvas.queryByRole("progressbar")).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const AtNight = meta.story({ globals: { theme: "dark" } });
