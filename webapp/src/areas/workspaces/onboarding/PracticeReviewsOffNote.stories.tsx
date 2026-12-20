import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PracticeReviewsOffNote } from "./PracticeReviewsOffNote";

const meta = preview.meta({
	component: PracticeReviewsOffNote,
	tags: ["autodocs"],
	args: {
		workspaceName: "Acme",
		settingsLink: <a href="/w/acme/admin/settings" />,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Practice reviews are off in Acme/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Workspace settings" })).toHaveAttribute(
			"href",
			"/w/acme/admin/settings",
		);
	},
});

export const LongWorkspaceName = meta.story({
	args: { workspaceName: "The Applied Education Technologies Research Group of the Department" },
	globals: { viewport: { value: "reflow" } },
});
