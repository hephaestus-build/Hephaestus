import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import { sourceSetupRows } from "@/domain/integrations/source-setup";
import { withStandardPage } from "@/stories/decorators";

import type { WorkspaceSetupFacts } from "./workspace-setup";
import { WorkspaceSetupSummary } from "./WorkspaceSetupSummary";

const source = {
	reference: exampleReference({
		provider: "GITHUB",
		kind: "tool",
		id: "3",
		sourceKey: "3",
		title: "GitHub",
	}),
	active: true,
	usable: true,
	selected: true,
	ready: true,
	failed: false,
};
const ready: WorkspaceSetupFacts = {
	sources: sourceSetupRows([{ ...source, progress: { status: "synced", total: 12 } }]),
	practiceReviews: { status: "on", automatic: true, onRequest: true },
	reviewModel: { status: "known", serves: true },
	firstReview: { status: "done" },
};

const fresh: WorkspaceSetupFacts = {
	sources: sourceSetupRows([]),

	practiceReviews: { status: "off" },
	reviewModel: { status: "known", serves: false },
	firstReview: { status: "none" },
};

/** The row of the task list whose title this is. A row starts with its title. */
function rowOf(canvas: StoryContext["canvas"], title: string): HTMLElement {
	const rows = within(canvas.getByRole("list", { name: "Setup summary" })).getAllByRole("listitem");
	const row = rows.find((candidate) => candidate.textContent.startsWith(title));
	if (row === undefined) {
		throw new Error(`No row starts with ${title}`);
	}
	return row;
}

/** The link at the end of a row, to the page that changes it. */
function linkOf(canvas: StoryContext["canvas"], title: string): HTMLElement {
	return within(rowOf(canvas, title)).getByRole("link");
}

const meta = preview.meta({
	component: WorkspaceSetupSummary,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	args: { workspaceSlug: "ase", state: { status: "ready", facts: ready } },
});

/** Everything a member needs is in place. Each row ends with the page that changes it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Setup summary" })).toBeVisible();
		await expect(canvas.getAllByText("Done")).toHaveLength(4);
		await expect(linkOf(canvas, "GitHub repositories")).toHaveAccessibleName("Integrations");
		await expect(linkOf(canvas, "GitHub repositories")).toHaveAttribute(
			"href",
			"/w/ase/admin/integrations",
		);
		// A space stands between the tool and the word, also for a reader who sees the page.
		const title = canvas.getByText("repositories");
		const tool = title.firstElementChild;
		const word = title.lastChild;
		if (!tool || !word) {
			throw new Error("The title has no tool or no word.");
		}
		const words = document.createRange();
		words.selectNodeContents(word);
		await expect(words.getBoundingClientRect().left).toBeGreaterThan(
			tool.getBoundingClientRect().right,
		);
		await expect(linkOf(canvas, "Review model")).toHaveAccessibleName("AI models");
		await expect(linkOf(canvas, "Review model")).toHaveAttribute(
			"href",
			"/w/ase/admin/models?purpose=PRACTICE_REVIEW",
		);
		await expect(linkOf(canvas, "Practice reviews")).toHaveAttribute(
			"href",
			"/w/ase/admin/practices/review?section=automated-review",
		);
		await expect(linkOf(canvas, "First review")).toHaveAttribute(
			"href",
			"/w/ase/admin/practices/reviews/overview",
		);
		await expect(canvas.getByText("12 repositories synced.")).toBeVisible();
	},
});

/** A new workspace: no tool, no review model, and the first review waits for an admin. */
export const FreshWorkspace = meta.story({
	args: { state: { status: "ready", facts: fresh } },
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, "Tools")).toHaveTextContent("To do");
		await expect(canvas.getByText(/^Connect a tool/u)).toBeVisible();
		await expect(
			canvas.getByText(
				"Choose a review model so Hephaestus can answer questions in shared threads. Until then, only practices that need no model can run.",
			),
		).toBeVisible();
		// Before the first review, the row ends with the one next step.
		await expect(linkOf(canvas, "First review")).toHaveAccessibleName("Review recent work");
		await expect(linkOf(canvas, "First review")).toHaveAttribute(
			"href",
			"/w/ase/admin/practices/review?section=past-work",
		);
		await expect(canvas.getByText(/Only an admin can start/u)).toBeVisible();
	},
});

/** Connected but never synced, with no sync running yet: the row says it waits, never that it syncs. */
export const WaitingForFirstSync = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				sources: sourceSetupRows([{ ...source, ready: false, progress: { status: "waiting" } }]),
				firstReview: { status: "none" },
			},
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
				sources: sourceSetupRows([
					{ ...source, ready: false, progress: { status: "syncing", percent: 40 } },
				]),
				firstReview: { status: "none" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, "GitHub repositories")).toHaveTextContent("In progress");
		await expect(
			canvas.getByText("Syncing · 40%. Work appears after the first sync."),
		).toBeVisible();
	},
});

/** Practice reviews are off, so members get none however the rest is set up. */
export const ReviewsOff = meta.story({
	args: { state: { status: "ready", facts: { ...ready, practiceReviews: { status: "off" } } } },
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, "Practice reviews")).toHaveTextContent("To do");
		await expect(
			canvas.getByText("Off. Turn on practice reviews to review members’ work."),
		).toBeVisible();
	},
});

/** Reviews start only when someone asks: set up, but not for every piece of work. */
export const OnRequestOnly = meta.story({
	args: {
		state: {
			status: "ready",
			facts: { ...ready, practiceReviews: { status: "on", automatic: false, onRequest: true } },
		},
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, "Practice reviews")).toHaveTextContent("Incomplete");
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
		await expect(rowOf(canvas, "Review model")).toHaveTextContent("To do");
		await expect(
			canvas.getByText(
				"Choose a review model so Hephaestus can answer questions in shared threads. Until then, only practices that need no model can run.",
			),
		).toBeVisible();
	},
});

/** Connected, but a finished sync found no repository: members have no work to review yet. */
export const ConnectedWithoutRepositories = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				sources: sourceSetupRows([
					{ ...source, ready: false, selected: false, progress: { status: "empty" } },
				]),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, "GitHub repositories")).toHaveTextContent("To do");
		await expect(canvas.getByText(/^Add a repository to GitHub/u)).toBeVisible();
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
		await expect(rowOf(canvas, "Practice reviews")).toHaveTextContent("To do");
		await expect(canvas.getByText(/^No review trigger is active\./u)).toBeVisible();
	},
});

/** One fact could not be read. Its row says so and never reads as done. */
export const UnknownRow = meta.story({
	args: {
		state: { status: "ready", facts: { ...ready, reviewModel: { status: "unknown" } } },
	},
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, "Review model")).toHaveTextContent("Unknown");
		await expect(canvas.getByText("We could not check the status.")).toBeVisible();
		await expect(canvas.getAllByText("Done")).toHaveLength(3);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Setup summary" })).toHaveAttribute(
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
		await expect(canvas.getByText("We could not load the setup summary")).toBeVisible();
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

export const DocumentsAndChannels = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				sources: sourceSetupRows([
					{
						reference: exampleReference({
							provider: "OUTLINE",
							kind: "tool",
							id: "1",
							title: "Outline",
						}),
						active: true,
						usable: true,
						selected: true,
						ready: true,
						failed: false,
					},
					{
						reference: exampleReference({
							provider: "SLACK",
							kind: "tool",
							id: "2",
							title: "Slack",
						}),
						active: true,
						usable: false,
						selected: true,
						ready: false,
						failed: true,
					},
				]),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Outline is ready for reviews.")).toBeVisible();
		await expect(canvas.getByText(/^Reconnect Slack/u)).toBeVisible();
		await expect(canvas.queryByText("Repositories")).not.toBeInTheDocument();
	},
});

export const SeparateProjects = meta.story({
	args: {
		state: {
			status: "ready",
			facts: {
				...ready,
				sources: sourceSetupRows([
					{
						...source,
						reference: exampleReference({
							provider: "GITLAB",
							kind: "tool",
							id: "8",
							host: "code.example.org",
							title: "GitLab",
						}),
						progress: { status: "synced", total: 3 },
					},
					{
						...source,
						reference: exampleReference({
							provider: "GITLAB",
							kind: "tool",
							id: "9",
							host: "git.example.org",
							title: "GitLab",
						}),
						selected: false,
						ready: false,
					},
					{ ...source, reference: { availability: "UNAVAILABLE" } },
				]),
			},
		},
	},
	play: async ({ canvas }) => {
		const readyProject = rowOf(canvas, "GitLab · code.example.org projects");
		await expect(readyProject).toHaveTextContent("3 projects synced.");
		const openProject = rowOf(canvas, "GitLab · git.example.org projects");
		await expect(openProject).toHaveTextContent("Add a project");
		await expect(openProject).not.toHaveTextContent("3 projects synced.");
		await expect(linkOf(canvas, "Unavailable connection")).toHaveAttribute(
			"href",
			"/w/ase/admin/integrations",
		);
	},
});

/** On a phone, the status stays beside the title and the link stands below the sentence. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const row = within(rowOf(canvas, "Review model"));
		const sentence = row.getByText(/^Ready\./u);
		await expect(row.getByRole("link").getBoundingClientRect().top).toBeGreaterThanOrEqual(
			sentence.getBoundingClientRect().bottom,
		);
		await expect(row.getByText("Done").getBoundingClientRect().bottom).toBeLessThanOrEqual(
			sentence.getBoundingClientRect().top,
		);
	},
});
