import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { WorkspaceSetupLinks } from "./WorkspaceSetupLinks";

const show = fn();

const meta = preview.meta({
	component: WorkspaceSetupLinks,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		setup: {
			status: "ready",
			facts: {
				repositories: { status: "synced", repositories: 2 },
				practiceReviews: { status: "on", automatic: true, onRequest: true },
				practices: { status: "known", chosen: 6 },
				reviewModel: { status: "known", serves: true },
				feedbackMode: {
					status: "known",
					automatic: 6,
					onRequest: 0,
					off: 0,
					automaticWorkCopyOff: 0,
					defaultMode: "AUTOMATIC",
					defaultModeChosen: true,
					defaultWorkCopyEnabled: true,
				},
				firstReview: { status: "done" },
			},
		},
		notices: { status: "ready", open: 1 },
		showAgain: { pending: false, onShow: show },
	},
});

export const Ready = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("6 of 6 done")).toBeVisible();
		await expect(canvas.getByText("1 open notice")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Setup" })).toHaveAttribute(
			"href",
			"/w/orbit/overview#setup-summary",
		);
		await expect(canvas.getByRole("link", { name: "Connection notices" })).toHaveAttribute(
			"href",
			"/w/orbit/integrations#connection-notices",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Show Get started again" }));
		await expect(show).toHaveBeenCalledOnce();
	},
});

export const Loading = meta.story({
	args: { setup: { status: "loading" }, notices: { status: "loading" }, showAgain: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checking setup…")).toBeVisible();
		await expect(canvas.getByText("Checking connection notices…")).toBeVisible();
	},
});

export const NoticesUnavailable = meta.story({
	args: {
		notices: { status: "error", error: new Error("Offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Connection notices are unavailable.")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Connection notices" })).toBeVisible();
	},
});
