import { EllipsisIcon } from "lucide-react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { manyFeedback, reviewFeedback } from "@/mocks/fixtures/review-records";
import { expectPlaceholderRows } from "@/stories/loading-more";
import { loadedList } from "@/stories/paged-list";

import { FeedbackResults } from "./FeedbackResults";

const loadMoreFeedback = fn();

/** What stands under the filters of the Feedback list, from the first load to the last page. */
const meta = preview.meta({
	component: FeedbackResults,
	parameters: { layout: "padded", chromatic: { viewports: [1440] } },
	args: {
		feedback: loadedList(reviewFeedback),
		rowActions: (_feedback, name) => (
			<Button variant="quiet" size="icon-sm" aria-label={`Actions for ${name}`}>
				<EllipsisIcon />
			</Button>
		),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link", { name: /^Open feedback /u })).toHaveLength(
			reviewFeedback.length,
		);
	},
});

/**
 * More feedback than the first page: the next page is asked for when
 * the end of the list scrolls into view.
 */
export const LoadsMoreAtTheEnd = meta.story({
	args: { feedback: loadedList(manyFeedback(60), { hasMore: true, onLoadMore: loadMoreFeedback }) },
	play: async ({ canvas }) => {
		const more = canvas.getByRole("button", { name: "Show more feedback" });
		more.scrollIntoView();
		await waitFor(async () => expect(loadMoreFeedback).toHaveBeenCalled());
	},
});

/**
 * The filters changed and the list for them is on its way. The earlier rows stay, marked stale, so
 * the row that gave the command keeps the focus.
 */
export const ReadingAgain = meta.story({
	args: { feedback: loadedList(reviewFeedback, { isStale: true }) },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Feedback" });
		await expect(table.closest('[aria-busy="true"]')).toHaveAttribute("data-stale", "true");
		await expect(within(table).getAllByRole("row").length).toBeGreaterThan(1);
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { feedback: loadedList(reviewFeedback, { hasMore: true, isLoadingMore: true }) },
	play: async ({ canvas, canvasElement }) => {
		await expectPlaceholderRows(canvasElement, canvas.getByRole("table", { name: "Feedback" }));
	},
});

/**
 * The error arrives as a prop, so nothing here depends on a request failing at the right moment. A
 * status-less error is the one that reads "check your connection" — see `QueryErrorAlert`.
 */
export const LoadFailed = meta.story({
	args: { feedback: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await canvas.findByText("We could not load feedback");
	},
});

export const Loading = meta.story({
	args: { feedback: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("table", { name: "Feedback" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** The full list is empty before the reader applies a filter. */
export const NoFeedbackYet = meta.story({
	args: { feedback: loadedList([]) },
	play: async ({ canvas }) => {
		await canvas.findByText("No feedback listed");
	},
});

const retryRefresh = fn();
export const RefreshFailed = meta.story({
	args: {
		feedback: loadedList(reviewFeedback, {
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: retryRefresh },
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("We could not refresh feedback");
		await expect(canvas.getByRole("table").querySelectorAll("tbody tr").length).toBeGreaterThan(0);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryRefresh).toHaveBeenCalledOnce();
	},
});
