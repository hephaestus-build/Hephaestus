import { expect, fn, waitFor } from "storybook/test";

import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { boards, longBoard, manyBoards } from "@/stories/figjam-boards";
import { BoardTable } from "./BoardTable";

const paging = { hasMore: false, isLoadingMore: false, onLoadMore: fn() };

const meta = preview.meta({
	component: BoardTable,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", boards, total: { count: 4, query: "" }, ...paging },
		itemLink: (id) => <a href={`#item-${id}`} />,
	},
});

/** Each board with its newest submission, what it holds, and how long it stays. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"4 boards. Only you can see the boards that you submitted.",
		);
		await waitFor(async () =>
			expect(canvas.getByRole("link", { name: /Closed stops: what riders need/u })).toHaveAttribute(
				"href",
				"#item-81",
			),
		);
		await expect(canvas.getByText("Part of a page")).toBeVisible();
	},
});

/** More boards wait for a press. */
export const MoreBoards = meta.story({
	args: { state: { status: "ready", boards, ...paging, hasMore: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /more boards/iu }));
		await expect(paging.onLoadMore).toHaveBeenCalled();
	},
});

export const NoneInThisPeriod = meta.story({
	args: { state: { status: "ready", boards: [], ...paging } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No boards in this period")).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Failed"), pending: false, onRetry: fn() },
	},
});

/** A list that the reader loaded three times keeps every board in one table. */
export const ManyBoards = meta.story({
	args: { state: { status: "ready", boards: manyBoards, ...paging, hasMore: true } },
	play: async ({ canvas }) => {
		await waitFor(async () => expect(canvas.getByText("Workshop 60")).toBeVisible());
	},
});

/** Long names wrap in their own cell, and the numbers keep their place. */
export const LongTitles = meta.story({
	args: { state: { status: "ready", boards: [longBoard, ...boards], ...paging } },
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByText(/two workshops at East Quay/u)).toBeVisible(),
		);
		await expectNoPageOverflow();
	},
});
export const LongTitlesOnPhone = LongTitles.extend({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});

export const ConnectedAndSent = meta.story({
	args: {
		files: {
			status: "ready",
			...paging,
			hasMore: true,
			items: [
				{
					id: "99",
					kind: "figma.file",
					reference: exampleReference({
						provider: "FIGMA",
						sourceKey: "17",
						id: "99",
						itemId: "99",
						kind: "figma.file",
						title: "Payment",
						path: "Project 362",
					}),
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("link", { name: /Payment/u })).toHaveAttribute(
			"href",
			"#item-99",
		);
		await expect(canvas.getAllByText(/Sent by you/u).length).toBeGreaterThan(0);
	},
});
export const LoadingFiles = meta.story({ args: { files: { status: "loading" } } });
export const FilesUnavailable = meta.story({
	args: {
		files: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
});
export const RefreshFailed = meta.story({
	args: {
		files: {
			status: "ready",
			...paging,
			items: [],
			refreshFailure: { error: new Error("Unavailable"), onRetry: fn(), pending: false },
		},
	},
});
export const Empty = meta.story({
	args: {
		state: { status: "ready", boards: [], ...paging },
		files: { status: "ready", ...paging, items: [] },
	},
});

export const SubmissionsUnavailable = ConnectedAndSent.extend({
	args: {
		state: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Payment/u })).toBeVisible();
		await expect(canvas.getByText("We could not load the boards")).toBeVisible();
	},
});
