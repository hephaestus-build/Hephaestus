import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ExtensionTooOldNotice } from "./ExtensionTooOldNotice";

const meta = preview.meta({
	component: ExtensionTooOldNotice,
	args: {
		status: "extension-too-old",
		instanceHost: "hephaestus.example",
		extensionVersion: "1.9.0",
		oldestExtension: "1.10.0",
		installation: "unpacked",
	},
});

export const Unpacked = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Replace the contents of the same folder/u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Managed = meta.story({
	args: { installation: "managed" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Ask your organization/u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const UnknownInstallation = meta.story({
	args: { installation: "unknown" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/If you loaded the package yourself/u)).toBeVisible();
		await expect(canvas.getByText(/If your organization manages/u)).toBeVisible();
	},
});
