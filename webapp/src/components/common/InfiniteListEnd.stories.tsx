import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Skeleton } from "@/components/ui/skeleton";
import { Stateful } from "@/stories/stateful";

import { InfiniteListEnd } from "./InfiniteListEnd";

const meta = preview.meta({
	component: InfiniteListEnd,
	tags: ["autodocs"],
	parameters: { layout: "padded" },
	args: {
		hasMore: true,
		isLoadingMore: false,
		onLoadMore: fn(),
		moreLabel: "View earlier reviews",
		failedLabel: "We could not load earlier reviews.",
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
		await expect(canvas.getByRole("button", { name: "View earlier reviews" })).toBeVisible();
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
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load earlier reviews.");
		await expect(args.onLoadMore).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onLoadMore).toHaveBeenCalledOnce();
	},
});

/**
 * A keyboard press that starts the load keeps focus on the button while the rows arrive, so the
 * reader does not go back to the top of the page.
 */
export const KeyboardRetryKeepsFocus = meta.story({
	args: { loadMoreError: new Error("offline") },
	render: (args) => (
		<Stateful initial={args}>
			{(state, setState) => (
				<InfiniteListEnd
					{...state}
					onLoadMore={() => {
						args.onLoadMore();
						setState({ ...state, loadMoreError: undefined, isLoadingMore: true });
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Retry" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onLoadMore).toHaveBeenCalledOnce();
	},
});
