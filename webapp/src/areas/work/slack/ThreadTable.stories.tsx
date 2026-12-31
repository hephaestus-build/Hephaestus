import { expect, fn, waitFor, within } from "storybook/test";

import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { longThreadRow, manyThreads, threads } from "@/stories/slack-threads";
import { ThreadTable } from "./ThreadTable";

const paging = { hasMore: false, isLoadingMore: false, onLoadMore: fn() };

const meta = preview.meta({
	component: ThreadTable,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", threads, total: { count: 26, query: "" }, ...paging },
		itemLink: (id) => <a href={`#item-${id}`} />,
		channelLink: (id) => <a href={`#channel-${id}`} />,
	},
});

/** Each thread with its channel, its people, and whether somebody replied. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("26 threads");
		const [, answered, waiting, unknown] = canvas.getAllByRole("row");
		await expect(
			within(answered ?? canvas.getByRole("table")).getByRole("link", { name: "#route-planning" }),
		).toHaveAttribute("href", "#channel-routes");
		await expect(answered).toHaveTextContent("and 2 more");
		await expect(waiting).toHaveTextContent("No reply yet");
		// Slack can hold a reply that is not here.
		await expect(unknown).not.toHaveTextContent("No reply yet");
	},
});

/** More threads wait for a press. */
export const MoreThreads = meta.story({
	args: { state: { status: "ready", threads, ...paging, hasMore: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /more threads/iu }));
		await expect(paging.onLoadMore).toHaveBeenCalled();
	},
});

export const NoneInThisPeriod = meta.story({
	args: { state: { status: "ready", threads: [], ...paging } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No threads in this period")).toBeVisible();
	},
});

export const StillImporting = meta.story({
	args: { state: { status: "ready", threads: [], ...paging }, importing: ["Slack"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Slack is still importing, so work can be missing."),
		).toBeVisible();
		await expect(canvas.queryByText("No threads in this period")).toBeNull();
	},
});

/** The list has work already. The line over it says that more can come. */
export const StillImportingWithWork = meta.story({
	args: { importing: ["Slack"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Slack is still importing, so work can be missing."),
		).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Threads" })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Failed"), pending: false, onRetry: fn() },
	},
});

/** A list that the reader loaded three times keeps every thread in one table. */
export const ManyThreads = meta.story({
	args: {
		state: {
			status: "ready",
			threads: manyThreads,
			total: { count: 214, query: "" },
			...paging,
			hasMore: true,
		},
	},
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByText("Question 60 about the route")).toBeVisible(),
		);
	},
});

/** Long words wrap in their own cell, and the numbers keep their place. */
export const LongTitles = meta.story({
	args: { state: { status: "ready", threads: [longThreadRow, ...threads], ...paging } },
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByText(/Which entrance should the directions name/u)).toBeVisible(),
		);
		await expectNoPageOverflow();
	},
});
export const LongTitlesOnPhone = LongTitles.extend({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
