import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceCatalogUpdatesLink } from "./WorkspaceCatalogUpdatesLink";

const meta = preview.meta({
	component: WorkspaceCatalogUpdatesLink,
	tags: ["autodocs"],
	args: { workspaceSlug: "acme", count: 2 },
});

export const UpdatesWaiting = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Catalog updates (2)" })).toHaveAttribute(
			"href",
			"/w/acme/admin/practices/releases",
		);
	},
});

export const NoneWaiting = meta.story({
	args: { count: 0 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Catalog updates (0)" })).toBeVisible();
	},
});

// While the inbox loads, or when it could not load, the button names the page and guesses no count.
export const CountUnknown = meta.story({
	args: { count: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Catalog updates" })).toBeVisible();
	},
});
