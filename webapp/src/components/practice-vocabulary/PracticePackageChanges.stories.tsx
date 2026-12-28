import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { removedPackage } from "./practice-package-fixtures";
import { PracticePackageChanges } from "./PracticePackageChanges";

const meta = preview.meta({
	component: PracticePackageChanges,
	args: { changes: removedPackage },
	tags: ["autodocs"],
});

export const Removed = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Removed")).toBeVisible();
		await expect(canvas.getByText("prompts/check.md")).toBeVisible();
		await expect(canvas.queryByText("Added")).toBeNull();
	},
});

export const Updated = meta.story({
	args: {
		changes: {
			before: removedPackage.before,
			after: { ...removedPackage.before, version: 3 },
			added: ["lib/next.ts"],
			changed: ["workflow.ts"],
			removed: ["lib/previous.ts"],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Added")).toBeVisible();
		await expect(canvas.getByText("Changed")).toBeVisible();
		await expect(canvas.getByText("Removed")).toBeVisible();
	},
});
