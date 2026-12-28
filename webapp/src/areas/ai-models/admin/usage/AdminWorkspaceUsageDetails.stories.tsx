import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { story, NOW } from "#screenshot-story";
import { AdminWorkspaceUsageDetails } from "./AdminWorkspaceUsageDetails";
import { usageReport } from "./fixtures";

const month = "2026-10";
const report = usageReport(month);
const meta = preview.meta({
	component: AdminWorkspaceUsageDetails,
	args: {
		workspace: {
			...report,
			displayName: story.workspaces.orbit.name,
			workspaceSlug: story.workspaces.orbit.slug,
			events: 42,
		},
		detail: { status: "ready", report },
		month,
		now: NOW,
		fx: undefined,
		isCurrentMonth: true,
	},
});

export const ByUseAndDay = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "By use" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "By day" })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { detail: { status: "loading" } } });

export const Unavailable = meta.story({
	args: { detail: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.detail.status === "error") await expect(args.detail.onRetry).toHaveBeenCalledOnce();
	},
});

export const OnAPhone = meta.story({ globals: { viewport: { value: "reflow" } } });
