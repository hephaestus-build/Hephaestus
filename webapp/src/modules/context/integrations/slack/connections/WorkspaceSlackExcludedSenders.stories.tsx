import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceSlackExcludedSenders } from "./WorkspaceSlackExcludedSenders";

const meta = preview.meta({
	component: WorkspaceSlackExcludedSenders,
	parameters: { layout: "padded" },
	args: {
		optOuts: [
			{
				slackUserId: "U0974LJBPBK",
				name: "Grace Hopper",
				optedOutAt: new Date("2026-07-20T09:12:00Z"),
			},
			{ slackUserId: "U0512ABCDEF", name: null, optedOutAt: new Date("2026-06-02T14:30:00Z") },
		],
		state: { status: "ready" },
	},
});

/** A person without a linked Hephaestus account shows by their Slack user ID. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Excluded Slack senders" })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Excluded since" })).toBeVisible();
		await expect(canvas.getByRole("cell", { name: "Grace Hopper" })).toBeVisible();
		await expect(canvas.getByRole("cell", { name: "Slack user U0512ABCDEF" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { optOuts: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No one is on this list.")).toBeVisible();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { optOuts: [], state: { status: "loading" } },
});

export const Failed = meta.story({
	args: {
		optOuts: [],
		state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load the list of excluded senders")).toBeVisible();
		await expect(canvas.queryByText("No one is on this list.")).toBeNull();
	},
});

/** A failed refresh keeps the last list and says that it can be out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This list may be out of date")).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Excluded Slack senders" })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Excluded since" })).toBeVisible();
		await expect(canvas.getByRole("cell", { name: "Grace Hopper" })).toBeVisible();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	decorators: [
		(Story) => (
			<div className="w-72 max-w-full">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Excluded Slack senders" });
		await expect(table.offsetWidth).toBeLessThanOrEqual(table.parentElement?.clientWidth ?? 0);
	},
});
