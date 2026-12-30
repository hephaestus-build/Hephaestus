import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { GITLAB_WORK_LOG, WORK_LOG, WORKSPACE_WORK_LOG } from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { LatestActivity } from "./LatestActivity";

const ready = {
	status: "ready",
	stale: false,
	items: WORKSPACE_WORK_LOG,
	hasMore: true,
	isLoadingMore: false,
	onLoadMore: fn(),
} as const satisfies ActivityWorkLogState;

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: LatestActivity,
	decorators: [withStandardPage],
	args: { state: ready },
});

/** Five rows at most, in the order of the timeline, each with a link to the work. */
export const Default = meta.story({
	args: { state: { ...ready, items: [...WORKSPACE_WORK_LOG, ...WORK_LOG] } },
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Latest activity" });
		await expect(list.children).toHaveLength(5);
		const [newest] = within(list).getAllByRole("link");
		await expect(newest).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/pull/2301",
		);
	},
});

/** Nothing moved in the range: the people below say so, and the section is not there. */
export const Empty = meta.story({
	args: { state: { ...ready, items: [], hasMore: false } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).not.toBeInTheDocument();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading recent activity…")).toHaveAttribute(
			"role",
			"status",
		);
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 503 }, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load recent activity");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

/** A failed refresh keeps the rows already read, with a warning and Retry above them. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			...ready,
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not refresh recent activity",
		);
		await expect(canvas.getByRole("list", { name: "Latest activity" })).toBeVisible();
	},
});

/** An empty range that could not be read again says so, because it may no longer be empty. */
export const RefreshFailedEmpty = meta.story({
	args: {
		state: {
			...ready,
			items: [],
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not refresh recent activity",
		);
		await expect(canvas.queryByRole("list")).not.toBeInTheDocument();
	},
});

/** The previous range's rows stand in while the next range loads, and are marked so. */
export const Stale = meta.story({
	args: { state: { ...ready, stale: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Latest activity" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const GitLab = meta.story({ args: { state: { ...ready, items: GITLAB_WORK_LOG } } });

export const Mixed = meta.story({
	args: {
		state: { ...ready, items: [...WORKSPACE_WORK_LOG.slice(0, 2), ...GITLAB_WORK_LOG.slice(3, 5)] },
	},
	play: async ({ canvas }) => {
		// Each row is its tool's own.
		const pulls = await canvas.findAllByRole("img", { name: /^pull request · /u });
		await expect(pulls).toHaveLength(2);
		await expect(canvas.getByRole("img", { name: /^Merge request · /u })).toBeVisible();
		await expect(await canvas.findByText("40 comments on code")).toBeVisible();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
