import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { WorkComments } from "./WorkComments";

const report = {
	from: new Date("2026-10-12T00:00:00Z"),
	to: new Date("2026-10-19T00:00:00Z"),
	postedByDay: [{ day: new Date("2026-10-14"), count: 3 }],
	publicOutcomes: [{ state: "DELIVERED", currentCount: 3, previousCount: 2 }],
	openFailures: [
		{
			reason: "GITHUB/REMOVAL_FAILED",
			description: "Comment removal failed on GitHub",
			count: 1,
			oldestFailure: new Date("2026-10-17"),
		},
	],
};
const comment = {
	id: "8448c76b-3ebd-46c1-8ea4-b5ebbe9709b1",
	feedbackId: "a1bdeaea-1c43-4653-9eb3-10a37b0be456",
	reviewId: "1193d09f-e7ea-4a05-a3e0-e3b91cfb6290",
	item: { id: "219", label: "#219", kind: "scm.pull_request", title: "Page the dashboard query" },
	attemptedAt: new Date("2026-10-15"),
	postedAt: new Date("2026-10-15"),
	state: "REMOVAL_FAILED" as const,
};
const ready = {
	status: "ready" as const,
	rows: [comment],
	total: 1,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
};
const meta = preview.meta({
	component: WorkComments,
	parameters: {
		layout: "padded",
		router: { initialUrl: "/w/orbit/admin/practices/reviews/feedback" },
	},
	args: {
		onWeeksOpen: fn(),
		days: {
			status: "ready",
			buckets: [
				{ start: new Date("2026-10-14"), reviews: 6, results: 17, feedback: 4, breakdown: null },
			],
		},
		workspaceSlug: "orbit",
		summary: { status: "ready", report },
		comments: ready,
		search: {},
		onChange: fn(),
	},
});
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: /Comment removal failed on GitHub/u }),
		);
		await expect(args.onChange).toHaveBeenCalledWith(
			expect.objectContaining({ commentReason: "GITHUB/REMOVAL_FAILED", failedComments: true }),
		);
		await expect(canvas.getByRole("link", { name: "Open feedback" })).toHaveAttribute(
			"href",
			expect.stringContaining(comment.feedbackId),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Last two complete weeks" }));
		await userEvent.click(canvas.getByRole("button", { name: /14 October 2026/u }));
		await expect(args.onChange).toHaveBeenCalledWith(
			expect.objectContaining({ postedFrom: "2026-10-14", postedTo: "2026-10-14" }),
		);
		await expectNoPageOverflow();
	},
});
export const Narrow = meta.story({ ...Default.input, globals: { viewport: { value: "reflow" } } });
export const Empty = meta.story({
	args: {
		summary: {
			status: "ready",
			report: { ...report, postedByDay: [], openFailures: [], publicOutcomes: [] },
		},
		comments: { ...ready, rows: [], total: 0 },
	},
});
export const NoPostsOnDate = meta.story({
	args: {
		comments: { ...ready, rows: [], total: 0 },
		search: { postedFrom: "2026-10-13", postedTo: "2026-10-13" },
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("No comments on work match these filters")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear date" }));
		await expect(args.onChange).toHaveBeenCalledWith({
			postedFrom: undefined,
			postedTo: undefined,
		});
	},
});
export const NoCommentsToCheck = meta.story({
	args: { comments: { ...ready, rows: [], total: 0 }, search: { commentReason: "GITHUB/FAILED" } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("No comments to check on work")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear reason" }));
		await expect(args.onChange).toHaveBeenCalledWith({
			commentReason: undefined,
			failedComments: true,
		});
	},
});
export const Loading = meta.story({
	args: {
		days: { status: "loading" },
		summary: { status: "loading" },
		comments: { status: "loading" },
	},
});
const failure = { status: "error" as const, error: { status: 500 }, pending: false, onRetry: fn() };
export const Failed = meta.story({ args: { days: failure, summary: failure, comments: failure } });
