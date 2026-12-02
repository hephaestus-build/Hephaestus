import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoOverflowingElement } from "@/stories/reflow";

import { WorkspacePracticeEditedInNote } from "./WorkspacePracticeEditedInNote";

const meta = preview.meta({
	component: WorkspacePracticeEditedInNote,
	tags: ["autodocs"],
	args: {
		workspaceSlug: "acme",
		repositoryName: "acme/practices",
		sourceCommit: "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39",
		onEditInHephaestus: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Edited in acme/practices")).toBeVisible();
		// The short commit id, not the full one the version carries.
		await expect(canvas.getByText("4f2a9c1")).toBeVisible();
		await expect(canvas.queryByText(/4f2a9c1e/u)).toBeNull();
	},
});

/** The note only asks; `WorkspaceEditInHephaestusDialog` confirms. */
export const AsksToEditInHephaestus = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit in Hephaestus" }));
		await expect(args.onEditInHephaestus).toHaveBeenCalledOnce();
	},
});

/** The note links to the setting on Practice setup, where the repository can change or be unset. */
export const LinksToTheSetting = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "practice repository setting" })).toHaveAttribute(
			"href",
			"/w/acme/admin/practices#practice-repository",
		);
	},
});

/** The workspace has no practice repository any more, or its name is still loading. */
export const RepositoryNameUnknown = meta.story({
	args: { repositoryName: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Edited in the practice repository")).toBeVisible();
	},
});

/** A version from before the practice moved to the repository was not read at a commit. */
export const NoSourceCommit = meta.story({
	args: { sourceCommit: null },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Edited in acme/practices")).toBeVisible();
		await expect(canvas.queryByText(/read at commit/u)).toBeNull();
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
