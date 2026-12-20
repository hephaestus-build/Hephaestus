import { onlineManager } from "@tanstack/react-query";
import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { SyncLivenessProvider } from "@/areas/connections/hooks/use-sync-liveness";

import { WorkspaceSyncFreshnessBanner } from "./WorkspaceSyncFreshnessBanner";

/**
 * The section-wide freshness note.
 *
 * Cached progress can remain on screen after the connection drops. This note makes its age clear
 * even before another read fails. The SSE banner cannot identify an offline browser because
 * `EventSource` re-enters CONNECTING rather than CLOSED on a network drop.
 *
 * Offline strictly outranks live-push-lost (a dead network makes the polling fallback moot), so it
 * replaces the note rather than stacking a second bar.
 *
 * Online state is read from `onlineManager` rather than `navigator.onLine` so the banner and the data
 * can never disagree — it's the same signal that decides whether queries retry.
 */
const meta = preview.meta({
	component: WorkspaceSyncFreshnessBanner,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	// `onlineManager` is a module-level singleton, so a story that fakes offline must put it back or
	// it leaks into every story that runs after it.
	beforeEach: () => {
		const wasOnline = onlineManager.isOnline();
		return () => onlineManager.setOnline(wasOnline);
	},
});

/** Everything healthy — stream up, network up. The banner says nothing, which is the point. */
export const Healthy = meta.story({
	beforeEach: () => {
		onlineManager.setOnline(true);
	},
	play: async ({ canvas }) => {
		// The live region is there, empty, so a later message in it is announced.
		await expect(canvas.getByRole("status")).toBeEmptyDOMElement();
	},
});

/**
 * The connection drops while the page is open. The message arrives in the region that was already
 * mounted, so a screen reader announces it (ARIA22).
 */
export const GoesOffline = meta.story({
	beforeEach: () => {
		onlineManager.setOnline(true);
	},
	play: async ({ canvas }) => {
		const region = canvas.getByRole("status");
		await expect(region).toBeEmptyDOMElement();
		onlineManager.setOnline(false);
		await waitFor(async () => expect(region).toHaveTextContent(/you’re offline/iu));
		await expect(canvas.getByRole("status")).toBe(region);
	},
});

/**
 * The SSE stream is down but HTTP still works, so polling takes over. The data is still arriving,
 * just later than it should — stated plainly, not as an alarm.
 */
export const LivePushUnavailable = meta.story({
	beforeEach: () => {
		onlineManager.setOnline(true);
	},
	decorators: [
		(Story) => (
			<SyncLivenessProvider livePushUnavailable>
				<Story />
			</SyncLivenessProvider>
		),
	],
	play: async ({ canvas }) => {
		canvas.getByText(/live updates are unavailable/iu);
		canvas.getByText(/refreshes on a timer/iu);
	},
});

/**
 * The browser went offline. The note identifies cached progress as stale before another read fails.
 */
export const Offline = meta.story({
	beforeEach: () => {
		onlineManager.setOnline(false);
	},
	play: async ({ canvas }) => {
		canvas.getByText(/you’re offline/iu);
		canvas.getByText(/snapshot/iu);
		// Announced politely: the reader shouldn't be interrupted, but must not be left guessing.
		await expect(canvas.getByRole("status")).toHaveTextContent(/you’re offline/iu);
	},
});

/**
 * Offline *and* the stream is down — the common case, since losing the network kills the SSE too.
 * Only the offline note shows: telling someone with no network that push is unavailable is noise.
 */
export const OfflineOutranksLivePush = meta.story({
	beforeEach: () => {
		onlineManager.setOnline(false);
	},
	decorators: [
		(Story) => (
			<SyncLivenessProvider livePushUnavailable>
				<Story />
			</SyncLivenessProvider>
		),
	],
	play: async ({ canvas }) => {
		canvas.getByText(/you’re offline/iu);
		await expect(canvas.queryByText(/live updates are unavailable/iu)).not.toBeInTheDocument();
	},
});
