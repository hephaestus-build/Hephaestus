import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { CatalogEntryBadges } from "./CatalogEntryBadges";

const meta = preview.meta({
	component: CatalogEntryBadges,
	parameters: { layout: "centered" },
	args: { entry: { offered: true, state: "CHANGED_HERE" } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Changed here")).toBeVisible();
		await expect(canvas.queryByText("Excluded")).toBeNull();
	},
});

/** Hephaestus brought it, and workspaces can take it: the usual case has no badge. */
export const NothingToSay = meta.story({
	args: { entry: { offered: true, state: "RELEASED" } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement).toHaveTextContent("");
	},
});

export const Waiting = meta.story({
	args: { entry: { offered: true, state: "RELEASE_WAITING" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New text to compare")).toBeVisible();
	},
});

export const Own = meta.story({
	args: { entry: { offered: true, state: "OWN" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Written here")).toBeVisible();
	},
});

export const ExcludedAndNoLongerReleased = meta.story({
	args: { entry: { offered: false, state: "NO_LONGER_RELEASED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Excluded")).toBeVisible();
		await expect(canvas.getByText("No longer from Hephaestus")).toBeVisible();
	},
});
