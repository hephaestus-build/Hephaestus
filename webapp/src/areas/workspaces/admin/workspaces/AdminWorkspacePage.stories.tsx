import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { orbitDetails } from "@/stories/server-fixtures";
import { ServerStoryWorkspaceBudget } from "@/stories/ServerStoryParts";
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
		budget: <ServerStoryWorkspaceBudget details={orbitDetails} />,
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
		budget: <ServerStoryWorkspaceBudget details={withoutBudget} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not chosen", { exact: true })).toBeVisible();
		await expect(canvas.queryByRole("progressbar")).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const AfterAdoption = meta.story({
	args: { canHandOver: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Make someone else the owner" })).toHaveAttribute(
			"href",
			"/w/orbit/admin/members",
		);
	},
});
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
