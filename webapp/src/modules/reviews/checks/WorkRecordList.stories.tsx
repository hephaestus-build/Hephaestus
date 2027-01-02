import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { reviewItem } from "@/mocks/fixtures/review-items";

import { WorkRecordList } from "./WorkRecordList";

const page = { status: "ready", hasMore: false, isLoadingMore: false, onLoadMore: fn() } as const;

const meta = preview.meta({
	component: WorkRecordList,
	parameters: { layout: "padded" },
	args: {
		label: "Answers about testing",
		items: "answers",
		empty: { title: "No answers", description: "No review has answered this question yet." },
		state: { ...page, rows: [{ id: "answer", work: reviewItem }] },
		renderRow: () => <p>The change includes a test for a member who left the workspace.</p>,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Answers about testing" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { ...page, rows: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No answers")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading answers…");
		await expect(canvas.queryByText("No answers")).toBeNull();
	},
});

const onRetry = fn();

export const LoadFailed = meta.story({
	args: { state: { status: "error", error: null, pending: false, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the answers")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
