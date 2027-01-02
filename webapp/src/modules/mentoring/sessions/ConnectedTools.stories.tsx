import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { TOOLS } from "./activity-fixtures";
import { ConnectedTools } from "./ConnectedTools";

const meta = preview.meta({
	component: ConnectedTools,
	args: { state: { status: "ready", tools: TOOLS } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(2);
		await expect(rows[0]).toHaveTextContent("GitHub");
		await expect(rows[1]).toHaveTextContent("Slack");
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", tools: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No connected tools")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading connected tools…");
	},
});

export const CouldNotLoad = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your connected tools")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});
