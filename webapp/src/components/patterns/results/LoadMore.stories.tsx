import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { Stateful } from "@/stories/stateful";

import { LoadMore } from "./LoadMore";

const meta = preview.meta({
	component: LoadMore,
	parameters: { layout: "padded" },
	args: {
		hasMore: true,
		isLoadingMore: false,
		onLoadMore: fn(),
		items: "earlier reviews",
	},
	decorators: [
		(Story) => (
			<div className="flex max-w-xl flex-col gap-2.5">
				<Skeleton className="h-24 w-full" />
				<Story />
			</div>
		),
	],
});

/** More to load and the end in view: the next page is asked for once, with no press. */
export const LoadsMoreInView = meta.story({
	play: async ({ args, canvas }) => {
		await waitFor(async () => expect(args.onLoadMore).toHaveBeenCalledOnce());
		await expect(canvas.getByRole("button", { name: "Show earlier reviews" })).toBeVisible();
	},
});

/** Content follows the list, so the end waits for a press although it is in view. */
export const LoadsOnPress = meta.story({
	args: { loadOnPress: true },
	play: async ({ args, canvas }) => {
		await expect(args.onLoadMore).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Show earlier reviews" }));
		await expect(args.onLoadMore).toHaveBeenCalledOnce();
	},
});

/** The next page on its way: the press waits; the list above draws the placeholder rows. */
export const LoadingMore = meta.story({
	args: { isLoadingMore: true },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(args.onLoadMore).not.toHaveBeenCalled();
	},
});

/** Nothing left to load: the list ends with nothing after its last row. */
export const EndOfList = meta.story({
	args: { hasMore: false },
	play: async ({ args, canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(args.onLoadMore).not.toHaveBeenCalled();
	},
});

/**
 * The last page failed: the list says so, asks for nothing by itself, and the press asks again.
 */
export const Failed = meta.story({
	args: { loadMoreError: new Error("offline") },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load earlier reviews");
		await expect(args.onLoadMore).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onLoadMore).toHaveBeenCalledOnce();
	},
});

/**
 * The failure stays while its page is asked for again, and Retry keeps focus and ignores a second
 * press.
 */
export const KeyboardRetryKeepsFocus = meta.story({
	args: { loadMoreError: new Error("offline") },
	render: (args) => (
		<Stateful initial={args}>
			{(state, setState) => (
				<LoadMore
					{...state}
					onLoadMore={() => {
						args.onLoadMore();
						setState({ ...state, isLoadingMore: true });
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Retry" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onLoadMore).toHaveBeenCalledOnce();
	},
});

/**
 * A refresh keeps the rows visible but cannot start a second request for the next page. The next
 * page loads once the refresh ends.
 */
export const Refreshing = meta.story({
	args: { isRefreshing: true },
	render: (args) => (
		<Stateful initial={args}>
			{(state, setState) => (
				<>
					<LoadMore {...state} />
					<Button variant="ghost" onClick={() => setState({ ...state, isRefreshing: false })}>
						End the refresh
					</Button>
				</>
			)}
		</Stateful>
	),
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("button", { name: "Show earlier reviews" })).toBeDisabled();
		await expect(args.onLoadMore).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "End the refresh" }));
		await waitFor(async () => expect(args.onLoadMore).toHaveBeenCalledOnce());
	},
});

/** The last page removes the button, so focus stays at the end of the list. */
export const LastPageKeepsFocus = meta.story({
	args: { loadOnPress: true },
	render: (args) => (
		<Stateful initial={args}>
			{(state, setState) => (
				<LoadMore
					{...state}
					onLoadMore={() => setState({ ...state, hasMore: false, loadMoreError: undefined })}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, canvasElement }) => {
		await userEvent.click(canvas.getByRole("button"));
		await waitFor(async () => expect(canvasElement.querySelector("[data-list-end]")).toHaveFocus());
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});

/** The same after a page that failed first. */
export const RetriedLastPageKeepsFocus = meta.story({
	...LastPageKeepsFocus.input,
	args: { loadOnPress: true, loadMoreError: new Error("offline") },
});
