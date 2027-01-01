import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { EntryVersionList } from "./EntryVersionList";
import { entryVersions } from "./learning-fixtures";

const meta = preview.meta({
	component: EntryVersionList,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", versions: entryVersions },
		pendingNumber: null,
		disabled: false,
		onUse: fn(),
	},
});

/** The version in use offers no action. Each earlier one can be used again. */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(3);
		await expect(rows[0]).toHaveTextContent(/Version 3.*In use.*Published .* by Ada Lovelace/u);
		await expect(rows[1]).toHaveTextContent(/Version 2.*From the catalog, /u);
		await expect(canvas.queryByRole("button", { name: "Use this version 3" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Use this version 2" }));
		await expect(args.onUse).toHaveBeenCalledWith(entryVersions[1]);
	},
});

/** An admin reads an earlier text before bringing it back. */
export const ReadAnEarlierText = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Text of version 1" }));
		await expect(await canvas.findByText("Keep commits small")).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 3, name: "How to do it" })).toBeVisible();
	},
});

/** While one version is on its way, no other can start. */
export const Using = meta.story({
	args: { pendingNumber: 2 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Use this version 2" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Use this version 1" })).toBeDisabled();
	},
});

/** An entry that was never published has no version, so the section does not show. */
export const NeverPublished = meta.story({
	args: { state: { status: "ready", versions: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Versions" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading versions" })).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the versions");
	},
});
