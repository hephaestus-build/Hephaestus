import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { healthy } from "./overview-fixtures";

import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";

import { WorkspaceStatus } from "./WorkspaceStatus";

const meta = preview.meta({
	component: WorkspaceStatus,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	args: { workspaceSlug: "orbit", state: { status: "ready", overview: healthy }, onRetry: fn() },
});

/** No faults, pending decisions or unchecked settings. */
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
			canvas.getByText(/Server silent mode stops feedback outside Hephaestus/u),
		).toBeVisible();
	},
});

/** A stopped queue, model problems and a rejected connection each have their own repair action. */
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
		await expect(canvas.getByText("Review and chat models are unavailable")).toBeVisible();
		await expect(canvas.getByText("Feedback and Mentor replies cannot reach Slack.")).toBeVisible();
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

export const DeliveryProblems = meta.story({
	args: {
		deliveryWindow: { from: "2026-09-21", to: "2026-10-20", utcDates: true },
		state: {
			status: "ready",
			overview: { ...healthy, commentDelivery: { failed: true, unconfirmed: true } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Nothing needs an admin")).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Open delivery failures" })).toHaveAttribute(
			"href",
			expect.stringMatching(/from=2026-09-21.*state=FAILED/u),
		);
		await expect(canvas.getByRole("link", { name: "Open unconfirmed deliveries" })).toHaveAttribute(
			"href",
			expect.stringContaining("state=UNCONFIRMED"),
		);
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
			},
		},
		setupDetails: (
			<WorkspaceSetupSummary
				overview
				workspaceSlug="orbit"
				state={{
					status: "ready",
					facts: {
						repositories: { status: "synced", repositories: 3 },
						practiceReviews: { status: "off" },
						practices: { status: "known", chosen: 0 },
						reviewModel: { status: "known", serves: false },
						feedbackMode: { status: "unknown" },
						firstReview: { status: "none" },
					},
				}}
			/>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: /Choose a review model/u })).toHaveAttribute(
			"href",
			"/w/orbit/admin/models?purpose=PRACTICE_REVIEW",
		);
		const setup = canvas.getByRole("button", { name: "Set up this workspace" });
		await expect(setup).toHaveAttribute("aria-expanded", "true");
		await userEvent.click(setup);
		await expect(setup).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(setup);
	},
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
