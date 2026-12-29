import { onlineManager } from "@tanstack/react-query";
import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceSyncFreshnessBanner } from "./WorkspaceSyncFreshnessBanner";

/** The banner uses the same online state as the queries. */
const meta = preview.meta({
	component: WorkspaceSyncFreshnessBanner,
	parameters: { layout: "fullscreen" },
	// `onlineManager` is a module-level singleton, so a story that fakes offline must put it back or
	// it leaks into every story that runs after it.
	beforeEach: () => {
		const wasOnline = onlineManager.isOnline();
		return () => onlineManager.setOnline(wasOnline);
	},
});

/** The live region is empty while the browser is online. */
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
 * The browser went offline. The note identifies cached progress as stale before another read fails.
 */
export const Offline = meta.story({
	beforeEach: () => {
		onlineManager.setOnline(false);
	},
	play: async ({ canvas }) => {
		canvas.getByText(/you’re offline/iu);
		canvas.getByText(/Sync status will update when you reconnect/iu);
		// Announced politely: the reader shouldn't be interrupted, but must not be left guessing.
		await expect(canvas.getByRole("status")).toHaveTextContent(/you’re offline/iu);
	},
});
