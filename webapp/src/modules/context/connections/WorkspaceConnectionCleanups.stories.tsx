import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { levelCleanup } from "./connection-level-fixtures";
import { WorkspaceConnectionCleanups } from "./WorkspaceConnectionCleanups";

const meta = preview.meta({
	component: WorkspaceConnectionCleanups,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", cleanups: [levelCleanup("GITLAB")] },
		onRelease: fn(async () => undefined),
	},
});

/** GitLab did not confirm that the old webhook is gone. */
export const OneRemoval = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Provider resource cleanup")).toBeVisible();
		await expect(canvas.getByText("Group webhook")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Confirm removal" })).toBeVisible();
	},
});

/** Nothing waits, so the connection shows no part for it. */
export const NothingWaits = meta.story({
	args: { state: { status: "ready", cleanups: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/cleanup/iu)).toBeNull();
	},
});

/** The list is on its way. The part shows only when it has something to say. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/cleanup/iu)).toBeNull();
	},
});

export const ReadFailed = meta.story({
	args: {
		state: {
			status: "error",
			pending: false,
			error: { status: 503, detail: "The server is unavailable." },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load provider resource cleanup")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});
