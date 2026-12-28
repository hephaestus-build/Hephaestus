import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import type { WorkspaceOverview } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";

import { WorkspaceOverviewPage } from "./WorkspaceOverviewPage";

const healthy = {
	checkedAt: new Date("2026-10-20T09:30:00Z"),
	reviews: { automatic: true, onRequest: true, sourceReady: true, faults: [] },
	feedback: { paused: false, automatic: true, onRequest: false, workCopyEnabled: true },
	models: {
		reviewReady: true,
		chatReady: true,
		reviewNeedsBudget: false,
		budgetReached: false,
		unpricedUsage: false,
		reviewUnavailable: false,
		chatUnavailable: false,
	},
	integrations: { connected: ["GITHUB", "SLACK"], faults: [] },
	silentMode: false,
	commentDeliveryFailed: false,
	practicesChosen: true,
	firstReviewAvailable: true,
	pendingPracticeUpdates: 0,
} satisfies WorkspaceOverview;

const meta = preview.meta({
	component: WorkspaceOverviewPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	args: { workspaceSlug: "orbit", state: { status: "ready", overview: healthy }, onRetry: fn() },
});

export const AllWell = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs an admin")).toBeVisible();
	},
});

export const FeedbackStopped = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...healthy,
				feedback: {
					...healthy.feedback,
					paused: true,
					pause: { by: "Theo Marsh", at: new Date("2026-10-19T09:30:00Z") },
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs an admin")).toBeVisible();
		await expect(canvas.getByText("Feedback outside Hephaestus is stopped.")).toBeVisible();
	},
});

export const PauseDetailsUnchecked = meta.story({
	args: {
		state: {
			status: "ready",
			overview: { ...healthy, feedback: { ...healthy.feedback, paused: true } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not check when feedback was stopped")).toBeVisible();
		await expect(canvas.getByText("Feedback outside Hephaestus is stopped.")).toBeVisible();
		await expect(canvas.queryByText("Nothing needs an admin")).not.toBeInTheDocument();
	},
});

export const SilentMode = meta.story({
	args: { state: { status: "ready", overview: { ...healthy, silentMode: true } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs an admin")).toBeVisible();
		await expect(
			canvas.getByText("Server silent mode holds back feedback outside Hephaestus"),
		).toBeVisible();
	},
});

export const ThreeFaults = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...healthy,
				reviews: { ...healthy.reviews, faults: ["QUEUE_STALLED"] },
				models: { ...healthy.models, reviewUnavailable: true, chatUnavailable: true },
				integrations: {
					connected: ["GITHUB", "SLACK"],
					faults: [
						{
							tool: "SLACK",
							cause: "CREDENTIAL_REFUSED",
							action: "RECONNECT",
							openedAt: healthy.checkedAt,
						},
					],
				},
				pendingPracticeUpdates: 2,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Assigned review and chat models are unavailable")).toBeVisible();
		await expect(canvas.getByText("An assigned chat model is unavailable")).toBeVisible();
		await expect(canvas.getByText("An assigned review model is unavailable")).toBeVisible();
		await expect(canvas.queryByText("Nothing needs an admin")).not.toBeInTheDocument();
	},
});

export const PartUnchecked = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...healthy,
				integrations: undefined,
				reviews: { ...healthy.reviews, faults: ["QUEUE_STALLED"] },
			},
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("Could not check Integrations")).toBeVisible();
		await expect(canvas.getByText(/Reviews are waiting/u)).toBeVisible();
		await expect(canvas.queryByText("Nothing needs an admin")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Try again" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});

export const SetupStepTwo = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...healthy,
				reviews: { ...healthy.reviews, automatic: false, onRequest: false },
				models: { ...healthy.models, reviewReady: false },
				practicesChosen: false,
				firstReviewAvailable: false,
			},
		},
		onHideSetup: fn(),
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("link", { name: "Choose a model and budget" })).toHaveAttribute(
			"href",
			"/w/orbit/admin/models",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Hide" }));
		await expect(args.onHideSetup).toHaveBeenCalledOnce();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 } } },
});

export const RefreshFailed = meta.story({
	args: { state: { status: "ready", overview: healthy, refreshFailed: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not refresh the overview")).toBeVisible();
		await expect(canvas.queryByText("Nothing needs an admin")).not.toBeInTheDocument();
	},
});

export const FaultsOnPhone = meta.story({
	...ThreeFaults.input,
	globals: { viewport: { value: "phone390" } },
});

export const FaultsInDark = meta.story({
	...ThreeFaults.input,
	globals: { theme: "dark", viewport: { value: "phone390" } },
});
