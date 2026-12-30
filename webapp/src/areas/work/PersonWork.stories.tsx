import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { WORK_LOG, GITLAB_WORK_LOG } from "@/stories/activity-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
import { PersonWork } from "./PersonWork";

const items = WORK_LOG.slice(0, 3).map((row, i) => ({ ...row, itemId: `scoped-${i}` }));
const onRetry = fn();
const onLoadMore = fn();
const meta = preview.meta({
	component: PersonWork,
	args: {
		period: { kind: "preset", preset: "30d" },
		state: { status: "ready", items },
		itemLink: (id) => <a href={`#work-${id}`} />,
		placeLink: (key) => <a href={`#place-${key}`} />,
		personLink: (key) => <a href={`#person-${key}`} />,
	},
});
export const Normal = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText("Activity")).toBeVisible();
		const lists = canvas.getAllByRole("list");
		await expect(lists).toHaveLength(2);
		const [open] = lists;
		if (!open) {
			throw new Error("Missing open work");
		}
		await expect(within(open).getAllByRole("listitem")).toHaveLength(2);
		await expect(
			await canvas.findByRole("link", { name: /Show open work on the Activity page/u }),
		).toHaveAttribute("href", "#work-scoped-0");
		await expect(canvas.queryByRole("status")).toBeNull();
	},
});
export const Empty = meta.story({
	args: { state: { status: "ready", items: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity in this period")).toBeVisible();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: new Error("Unavailable"), onRetry, pending: false } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const TwoTools = meta.story({
	args: { state: { status: "ready", items: [...items, ...GITLAB_WORK_LOG.slice(0, 2)] } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Open")).toHaveLength(2);
		await expect(canvas.getAllByText("Activity")).toHaveLength(2);
	},
});
export const EarlierPeriod = meta.story({
	args: {
		period: { kind: "custom", from: daysBefore(12), to: daysBefore(6) },
		state: { status: "ready", items: items.slice(1, 2) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Activity")).toBeVisible();
		await expect(canvas.queryByText("Open")).toBeNull();
	},
});
export const Unavailable = meta.story({
	args: { state: { status: "ready", items: WORK_LOG.slice(-1) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Some work is unavailable.")).toBeVisible();
		await expect(canvas.queryByText("No activity in this period")).toBeNull();
	},
});
export const More = meta.story({
	args: { more: { hasMore: true, isLoadingMore: false, onLoadMore } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show more work" }));
		await expect(onLoadMore).toHaveBeenCalledOnce();
	},
});

export const RefreshFailed = meta.story({
	args: {
		more: {
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			refreshFailure: { error: new Error("Unavailable"), pending: false, onRetry },
		},
	},
});
export const MoreFailed = meta.story({
	args: {
		more: {
			hasMore: true,
			isLoadingMore: false,
			onLoadMore,
			loadMoreError: new Error("Unavailable"),
		},
	},
});
export const LoadingMore = meta.story({
	args: { more: { hasMore: true, isLoadingMore: true, onLoadMore } },
});

export const WithoutItemAddress = meta.story({
	args: { state: { status: "ready", items: WORK_LOG.slice(0, 1) } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/Show open work on the Activity page/u)).toBeVisible();
		await expect(canvas.getAllByRole("listitem")[0]?.querySelector('a[href^="#work-"]')).toBeNull();
	},
});
