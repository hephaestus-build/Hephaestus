import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { FailedEvent } from "@/api/types.gen";
import { hoursBefore, minutesAfter } from "@/stories/story-clock";

import { FailedEvents } from "./FailedEvents";

const failed: FailedEvent = {
	id: 4821,
	provider: "GITHUB",
	errorClass: "tools.jackson.databind.exc.MismatchedInputException",
	receivedAt: hoursBefore(30),
	failedAt: hoursBefore(30),
};

const failedAgain: FailedEvent = {
	id: 4907,
	provider: "SLACK",
	errorClass: "java.lang.IllegalStateException",
	receivedAt: hoursBefore(26),
	failedAt: hoursBefore(2),
	replayedAt: hoursBefore(3),
	replayedBy: 7,
};

/** The answer to a replay: the old failure, with the time of the replay after it. */
const replayed: FailedEvent = {
	id: 4915,
	provider: "GITLAB",
	errorClass: "de.tum.cit.aet.hephaestus.connections.inbox.HandlerTimeoutException",
	receivedAt: hoursBefore(20),
	failedAt: hoursBefore(19),
	replayedAt: hoursBefore(1),
	replayedBy: 7,
};

const paging = { hasMore: false, isLoadingMore: false, onLoadMore: fn() };

const meta = preview.meta({
	component: FailedEvents,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", events: [failed, failedAgain, replayed], ...paging },
		replaying: new Set<number>(),
		onReplay: fn(),
	},
});

/**
 * A replay is only a request to handle the event again. The row never says that the event
 * succeeded, because the server does not report a success.
 */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Replay event 4821" }));
		await expect(args.onReplay).toHaveBeenCalledWith(failed);

		const again = within(canvas.getByRole("row", { name: /Slack event 4907/u }));
		await expect(again.getByText("Failed again")).toBeVisible();
		await expect(again.getByText("IllegalStateException")).toBeVisible();
		await expect(again.getByRole("button", { name: "Replay event 4907" })).toBeEnabled();

		const waiting = within(canvas.getByRole("row", { name: /GitLab event 4915/u }));
		await expect(waiting.getByText("Replayed", { exact: true })).toBeVisible();
		await expect(waiting.getByText("Timed out")).toBeVisible();
		await expect(waiting.queryByRole("button", { name: /Replay event/u })).toBeNull();
	},
});

/** A rate limit holds the replay back, so the row says when Hephaestus tries again. */
export const WaitsForProvider = meta.story({
	args: {
		state: {
			status: "ready",
			events: [
				{ ...replayed, earliestRetryAt: minutesAfter(120) },
				{ ...replayed, id: 4916, earliestRetryAt: hoursBefore(1) },
			],
			...paging,
		},
	},
	play: async ({ canvas }) => {
		const waiting = within(canvas.getByRole("row", { name: /event 4915/u }));
		await expect(waiting.getByText(/GitLab limits requests/u)).toHaveTextContent(
			/Hephaestus tries again in about 2 hours/u,
		);
		// The limit of the other event is over.
		const running = within(canvas.getByRole("row", { name: /event 4916/u }));
		await expect(running.queryByText(/limits requests/u)).toBeNull();
	},
});

/** Only the event whose request has no answer yet waits. */
export const Replaying = meta.story({
	args: { replaying: new Set([4821]) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Replaying… event 4821" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Replay event 4907" }));
		await expect(args.onReplay).toHaveBeenCalledWith(failedAgain);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Empty = meta.story({
	args: { state: { status: "ready", events: [], ...paging } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No failed events" })).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load failed events")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** The role changed while the page was open. Nothing stays on the page, and there is no Retry. */
export const NoAccess = meta.story({
	args: { state: { status: "error", error: { status: 403 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You do not have access to failed events")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** A failed refresh keeps the events last read, under the failure. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			events: [failed],
			...paging,
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Failed events may be out of date")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Replay event 4821" })).toBeEnabled();
	},
});

const PROVIDERS = ["GITHUB", "GITLAB", "SLACK", "OUTLINE", "FORGEJO"];

/** One broken parser can fail every event of its kind. The last tool is one that this build does not know. */
export const ManyEvents = meta.story({
	args: {
		state: {
			status: "ready",
			events: Array.from({ length: 50 }, (_, index) => ({
				...failed,
				id: 5000 + index,
				provider: PROVIDERS[index % PROVIDERS.length] ?? "GITHUB",
				receivedAt: hoursBefore(100 - index),
				failedAt: hoursBefore(100 - index),
			})),
			hasMore: true,
			isLoadingMore: false,
			loadMoreError: { status: 503 },
			onLoadMore: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button", { name: /^Replay event/u })).toHaveLength(50);
		await expect(canvas.getByRole("row", { name: /Another provider event 5004/u })).toBeVisible();
		await expect(canvas.getByText("We could not load more failed events")).toBeVisible();
	},
});

export const LoadingMore = meta.story({
	args: {
		state: {
			status: "ready",
			events: [failed, failedAgain],
			hasMore: true,
			isLoadingMore: true,
			onLoadMore: fn(),
		},
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const Dark = meta.story({ globals: { theme: "dark" } });
