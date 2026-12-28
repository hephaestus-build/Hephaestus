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
		reviewModel: "GPT-4o mini",
		budget: { spentUsd: 41, budgetUsd: 100 },
	},
	integrations: { connected: ["GITHUB", "SLACK"], faults: [] },
	silentMode: false,
	commentDeliveryFailed: false,
	practicesChosen: true,
	firstReviewAvailable: true,
	practiceUpdates: { total: 0 },
	reviewActivity: { total: 39, latest: new Date("2026-10-20T07:30:00Z") },
	feedbackSent: 12,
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
		await expect(
			canvas.getByRole("link", { name: /Reviews.*39 in the last 30 days/u }),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: /AI models.*GPT-4o mini/u })).toBeVisible();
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
		await expect(canvas.queryByText("Nothing needs an admin")).not.toBeInTheDocument();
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
		await expect(canvas.queryByText("Nothing needs an admin")).not.toBeInTheDocument();
		await expect(
			canvas.getByText(/Server silent mode holds back feedback outside Hephaestus/u),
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
							openedAt: new Date("2026-10-19T09:30:00Z"),
						},
					],
				},
				practiceUpdates: { total: 1, name: "Describe what changed and why" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Assigned review and chat models are unavailable")).toBeVisible();
		await expect(canvas.getByText("An assigned chat model is unavailable")).toBeVisible();
		await expect(canvas.getByText(/An assigned review model is unavailable/u)).toBeVisible();
		await expect(canvas.getByText("GitHub works · Slack refused access")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Review update" })).toBeVisible();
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
				models: {
					...healthy.models,
					reviewReady: false,
					reviewModel: undefined,
					budget: undefined,
				},
				practicesChosen: false,
				firstReviewAvailable: false,
				reviewActivity: { total: 0 },
				feedbackSent: 0,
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
