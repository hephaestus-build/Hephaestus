import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { forgetSectionFold } from "@/components/patterns/page/section-folds";
import { withStandardPage } from "@/stories/decorators";

import type { WorkspaceSetupFacts } from "./workspace-setup";
import { WorkspaceSetupSummary } from "./WorkspaceSetupSummary";

const ready: WorkspaceSetupFacts = {
	repositories: { status: "synced", repositories: 12 },
	practiceReviews: { status: "on", automatic: true, onRequest: true },
	practices: { status: "known", chosen: 9 },
	reviewModel: { status: "known", serves: true },
	feedbackMode: {
		status: "known",
		onRequest: 0,
		automatic: 9,
		automaticWorkCopyOff: 0,
		off: 0,
		defaultMode: "AUTOMATIC",
		defaultModeChosen: true,
		defaultWorkCopyEnabled: true,
	},
	firstReview: { status: "done" },
};

const fresh: WorkspaceSetupFacts = {
	sources: [],
	repositories: { status: "unknown" },
	practiceReviews: { status: "off" },
	practices: { status: "known", chosen: 0 },
	reviewModel: { status: "known", serves: false },
	feedbackMode: {
		status: "known",
		onRequest: 0,
		automatic: 0,
		automaticWorkCopyOff: 0,
		off: 0,
		defaultMode: "AUTOMATIC",
		defaultModeChosen: false,
		defaultWorkCopyEnabled: false,
	},
	firstReview: { status: "none" },
};

/** The task-list row a title link opens from. */
function rowOf(link: HTMLElement): HTMLElement {
	const row = link.closest("li");
	if (row === null) {
		throw new Error("The link is not inside a row");
	}
	return row;
}

const meta = preview.meta({
	component: WorkspaceSetupSummary,
	decorators: [withStandardPage],
	beforeEach: () => {
		forgetSectionFold("setup-details:ase");
		forgetSectionFold("setup-details:ase-complete");
	},
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	args: { workspaceSlug: "ase", state: { status: "ready", facts: ready } },
});

/** Everything a member needs is in place. Each row links to the page that changes it. */
export const Default = meta.story({
	args: { workspaceSlug: "ase-complete" },
	play: async ({ canvas, userEvent }) => {
		const setup = canvas.getByRole("button", { name: "Setup details" });
		await expect(setup).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(setup);
		await expect(canvas.getAllByText("Done")).toHaveLength(6);
		await expect(canvas.getByRole("link", { name: "Repositories" })).toHaveAttribute(
			"href",
			"/w/ase-complete/admin/integrations/scm",
		);
		await expect(canvas.getByRole("link", { name: "Review model" })).toHaveAttribute(
			"href",
			"/w/ase-complete/admin/models?purpose=PRACTICE_REVIEW",
		);
		await expect(canvas.getByRole("link", { name: "Practice reviews" })).toHaveAttribute(
			"href",
			"/w/ase-complete/admin/practices/review?section=automated-review",
		);
		await expect(canvas.getByText("12 repositories synced.")).toBeVisible();
		await userEvent.click(setup);
	},
});

/** A workspace just created: nothing is set up, and the first review waits for an admin. */
export const FreshWorkspace = meta.story({
	args: { workspaceSlug: "ase-new", state: { status: "ready", facts: fresh } },
	play: async ({ canvas }) => {
		await expect(rowOf(canvas.getByRole("link", { name: "Work sources" }))).toHaveTextContent(
			"To do",
		);
		await expect(canvas.getByText(/^Connect a source/u)).toBeVisible();
		await expect(canvas.getByText("None chosen. Add practices from the catalog.")).toBeVisible();
		await expect(
			canvas.getByText(
				"Until a review model is available, only practices that don’t require one can run.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Review recent work" })).toHaveAttribute(
			"href",
			"/w/ase-new/admin/practices/review?section=past-work",
		);
		await expect(canvas.getByText(/Only an admin can start/u)).toBeVisible();
	},
});

/** Connected but never synced, with no sync running yet: the row says it waits, never that it syncs. */
export const WaitingForFirstSync = meta.story({
	args: {
		state: {
			status: "ready",
			facts: { ...ready, repositories: { status: "waiting" }, firstReview: { status: "none" } },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Waiting for the first sync. Work appears when it finishes."),
		).toBeVisible();
		await expect(canvas.queryByText(/^Syncing/u)).toBeNull();
	},
});

/** The first sync is still running: the row reports the server's progress and is not done. */
export const Syncing = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				repositories: { status: "syncing", percent: 40 },
				firstReview: { status: "none" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas.getByRole("link", { name: "Repositories" }))).toHaveTextContent(
			"In progress",
		);
		await expect(
			canvas.getByText("Syncing · 40%. Work appears after the first sync."),
		).toBeVisible();
	},
});

/** Practice reviews are off, so members get none however the rest is set up. */
export const ReviewsOff = meta.story({
	args: { state: { status: "ready", facts: { ...ready, practiceReviews: { status: "off" } } } },
	play: async ({ canvas }) => {
		await expect(rowOf(canvas.getByRole("link", { name: "Practice reviews" }))).toHaveTextContent(
			"To do",
		);
		await expect(
			canvas.getByText("Off. Turn on practice reviews to review members’ work."),
		).toBeVisible();
	},
});

/** On-request reviews are a complete setup. */
export const OnRequestOnly = meta.story({
	args: {
		workspaceSlug: "ase-complete",
		state: {
			status: "ready",
			facts: { ...ready, practiceReviews: { status: "on", automatic: false, onRequest: true } },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Setup details" }));
		const row = rowOf(canvas.getByRole("link", { name: "Practice reviews" }));
		await expect(row).toHaveTextContent("Done");
		await expect(row).toHaveTextContent("Reviews start only on request.");
	},
});

/** Reviews are on, but no review model is ready. */
export const NoReviewModel = meta.story({
	args: {
		state: {
			status: "ready",
			facts: { ...ready, reviewModel: { status: "known", serves: false } },
		},
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas.getByRole("link", { name: "Review model" }))).toHaveTextContent(
			"To do",
		);
		await expect(
			canvas.getByText(
				"Until a review model is available, only practices that don’t require one can run.",
			),
		).toBeVisible();
	},
});

/** Practices differ in feedback mode, so the row counts each. */
export const MixedFeedbackModes = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				feedbackMode: {
					status: "known",
					onRequest: 6,
					automatic: 2,
					automaticWorkCopyOff: 0,
					off: 1,
					defaultMode: "AUTOMATIC",
					defaultModeChosen: true,
					defaultWorkCopyEnabled: true,
				},
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Setup details" }));
		await expect(
			canvas.getByText(
				"Automatic for 2 practices, off for 1 practice and on request for 6 practices. Hephaestus posts copies on the work.",
			),
		).toBeVisible();
	},
});

/** One fact could not be read. Its row says so and never reads as done. */
/** Connected, but a finished sync found no repository: members have no work to review yet. */
export const ConnectedWithoutRepositories = meta.story({
	args: { state: { status: "ready", facts: { ...ready, repositories: { status: "empty" } } } },
	play: async ({ canvas }) => {
		await expect(rowOf(canvas.getByRole("link", { name: "Repositories" }))).toHaveTextContent(
			"To do",
		);
		await expect(
			canvas.getByText("Connected. Add a repository to start syncing work."),
		).toBeVisible();
	},
});

/** Reviews are on, but neither automatic reviews nor reviews on request can start one. */
export const NoReviewTrigger = meta.story({
	args: {
		state: {
			status: "ready",
			facts: { ...ready, practiceReviews: { status: "on", automatic: false, onRequest: false } },
		},
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas.getByRole("link", { name: "Practice reviews" }))).toHaveTextContent(
			"To do",
		);
		await expect(canvas.getByText(/^No review trigger is active\./u)).toBeVisible();
	},
});

/** Every practice has feedback Off: reviews record observations, but nobody gets feedback. */
export const FeedbackOff = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				feedbackMode: {
					status: "known",
					onRequest: 0,
					automatic: 0,
					automaticWorkCopyOff: 0,
					off: 9,
					defaultMode: "OFF",
					defaultModeChosen: true,
					defaultWorkCopyEnabled: true,
				},
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Setup details" }));
		await expect(rowOf(canvas.getByRole("link", { name: "Feedback mode" }))).toHaveTextContent(
			"Done",
		);
		await expect(canvas.getByText(/^Off\. Reviews still record observations/u)).toBeVisible();
	},
});

/** Every practice is Automatic and posts on the work. */
export const FeedbackAutomatic = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				feedbackMode: {
					status: "known",
					onRequest: 0,
					automatic: 9,
					automaticWorkCopyOff: 0,
					off: 0,
					defaultMode: "AUTOMATIC",
					defaultModeChosen: true,
					defaultWorkCopyEnabled: true,
				},
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Setup details" }));
		await expect(rowOf(canvas.getByRole("link", { name: "Feedback mode" }))).toHaveTextContent(
			"Done",
		);
		await expect(
			canvas.getByText(
				"Automatic. Feedback reaches practice pages and conversations. Hephaestus posts copies on the work.",
			),
		).toBeVisible();
	},
});

/** The admin chose Automatic and left the work copy off: the row is done and says nothing is posted there. */
export const FeedbackAutomaticWorkCopyOff = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				feedbackMode: {
					status: "known",
					onRequest: 0,
					automatic: 0,
					automaticWorkCopyOff: 9,
					off: 0,
					defaultMode: "AUTOMATIC",
					defaultModeChosen: true,
					defaultWorkCopyEnabled: false,
				},
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Setup details" }));
		await expect(rowOf(canvas.getByRole("link", { name: "Feedback mode" }))).toHaveTextContent(
			"Done",
		);
		await expect(canvas.getByText(/doesn’t post feedback on the work\.$/u)).toBeVisible();
	},
});

export const UnknownRow = meta.story({
	args: {
		state: { status: "ready", facts: { ...ready, reviewModel: { status: "unknown" } } },
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas.getByRole("link", { name: "Review model" }))).toHaveTextContent(
			"Unknown",
		);
		await expect(canvas.getByText("Couldn’t check the status.")).toBeVisible();
		await expect(canvas.getAllByText("Done")).toHaveLength(5);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Setup details" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** No fact could be read at all. */
export const LoadError = meta.story({
	args: {
		state: { status: "error", pending: false, error: new Error("Network error"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Couldn’t load the setup summary")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const RetryPending = meta.story({
	args: {
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Only unfinished tasks appear here. The server confirms completion. */
export const Onboarding = meta.story({
	args: { overview: true, state: { status: "ready", facts: fresh } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: /Connect a source/u })).toHaveAttribute(
			"href",
			"/w/ase/admin/integrations",
		);
		await expect(canvas.getByRole("link", { name: /Next step · Connect a source/u })).toBeVisible();
		await expect(canvas.getByText(/GitHub, GitLab, Slack or Figma/u)).toBeVisible();
		await expect(canvas.getByText("0 of 6 complete")).toBeVisible();
		const toggle = canvas.getByRole("button", { name: "Set up this workspace" });
		const { left } = toggle.getBoundingClientRect();
		await userEvent.click(toggle);
		await expect(toggle).toHaveAttribute("aria-expanded", "false");
		await expect(toggle.getBoundingClientRect().left).toBe(left);
		await userEvent.click(toggle);
	},
});

/** Once setup is complete the page keeps a single status beside its title. */
export const CompletedOverview = meta.story({
	args: { workspaceSlug: "ase-complete", overview: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Setup complete")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByText("Done")).toBeNull();
	},
});

export const DocumentsAndChannels = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				sources: [
					{
						provider: "OUTLINE",
						active: true,
						usable: true,
						selected: true,
						ready: true,
						failed: false,
					},
					{
						provider: "SLACK",
						active: true,
						usable: false,
						selected: true,
						ready: false,
						failed: true,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Outline is ready for reviews.")).toBeVisible();
		await expect(canvas.getByText(/^Reconnect Slack/u)).toBeVisible();
		await expect(canvas.queryByText("Repositories")).not.toBeInTheDocument();
	},
});
