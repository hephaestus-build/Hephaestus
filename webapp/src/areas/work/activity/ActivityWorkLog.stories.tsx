import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import {
	ada,
	GITLAB_WORK_LOG,
	LONG_WORK_LOG,
	WORK_LOG,
	WORKSPACE_WORK_LOG,
} from "@/stories/activity-story-data";
import { withProvider, withStandardPage } from "@/stories/decorators";
import { expectListPlaceholders } from "@/stories/loading-more";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ActivityWorkLog } from "./ActivityWorkLog";
import type { CopyWorkActionProps } from "./CopyWorkAction";

const onLoadMore = fn();
const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

/**
 * One row per pull request or issue, not per event: forty comments on one pull request are one row
 * with "40". A lifecycle event reads by its label, a comment by its count.
 */
const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ActivityWorkLog,
	decorators: [withStandardPage],
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
		providerType: "GITHUB",
		subject: { people: "one", login: ada.login },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const [today] = canvas.getAllByRole("list");
		await expect(today).toHaveAccessibleName("Today");
		// Two reviews and forty comments on Chen's pull request are one row.
		await expect(canvas.getByRole("img", { name: "40 comments on code" })).toBeVisible();
		await expect(
			canvas.getByText("Changes requested", { selector: "[aria-hidden=true]" }),
		).toBeVisible();
		// The work the provider no longer has keeps its row, named and drawn by what it was.
		await expect(canvas.getByText("A pull request that’s no longer available")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "No longer available" })).toBeVisible();
		// A comment-only review reads "Commented" beside the eye, and is named for what it was.
		await expect(canvas.getByRole("img", { name: "Commented" })).toBeVisible();
		// Ada's own work names nobody; Chen's names Chen.
		await expect(canvas.getAllByText("by Chen Wei")).toHaveLength(2);
		await expect(canvas.queryByText("Ada Lovelace")).not.toBeInTheDocument();
	},
});

/** Several people's timeline: each row shows who did it. */
export const Workspace = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORKSPACE_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
		subject: { people: "several" },
	},
	play: async ({ canvas }) => {
		const people = canvas.getAllByRole("list", { name: "Collaboration" });
		await expect(people).toHaveLength(3);
		await expect(people[1]).toHaveTextContent("+2");
	},
});

export const LongTitles = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: LONG_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "1000 comments on code" })).toBeVisible();
	},
});

export const MoreToLoad = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: true,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		// The end of the log is in view, so the next page loads with no press; the press stays.
		await waitFor(async () => expect(onLoadMore).toHaveBeenCalled());
		await expect(canvas.getByRole("button", { name: "Show earlier activity" })).toBeVisible();
	},
});

/** While another range loads, the previous range's rows stay, dimmed and marked busy. */
export const Stale = meta.story({
	args: {
		state: {
			status: "ready",
			stale: true,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		const [today] = canvas.getAllByRole("list");
		await expect(today?.closest("[aria-busy]")).toHaveAttribute("aria-busy", "true");
	},
});

/** An earlier day of placeholder rows follows the last day, inside the busy log. */
export const LoadingMore = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: true,
			isLoadingMore: true,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		const placeholder = canvasElement.querySelector("[data-loading-row]");
		const log = placeholder?.parentElement;
		await expect(log).not.toBeUndefined();
		if (log == null) {
			return;
		}
		// The day's label, then three rows of state icon, title, reference and time.
		await expectListPlaceholders(log, { rows: 1, bars: 1 + 3 * 4 });
		// After the last day, before the end of the list.
		await expect(placeholder?.nextElementSibling).toHaveAttribute("data-list-end");
	},
});

export const LoadMoreFailed = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: true,
			isLoadingMore: false,
			loadMoreError: new Error("Network down"),
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load earlier activity");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** A refresh failed: the work already read stays, under a warning that it may be out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Couldn’t refresh activity");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		const [today] = canvas.getAllByRole("list");
		await expect(today).toHaveAccessibleName("Today");
	},
});

export const RefreshRetrying = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Empty = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: [],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No project activity in this range")).toBeVisible();
	},
});

/** The first sync may still run, so the empty list does not read as no work. */
export const EmptyWhileSyncing = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: [],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
			syncing: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No project activity in this range")).toBeVisible();
		await expect(canvas.getByText(/Sync in progress/u)).toBeVisible();
	},
});

export const GitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: {
		providerType: "GITLAB",
		state: {
			status: "ready",
			stale: false,
			items: GITLAB_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("A merge request that’s no longer available")).toBeVisible();
		await expect(canvas.getAllByRole("img", { name: "Merged merge request" })).toHaveLength(2);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: LONG_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: { state: { status: "error", pending: false, error: new Error("Network down"), onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
