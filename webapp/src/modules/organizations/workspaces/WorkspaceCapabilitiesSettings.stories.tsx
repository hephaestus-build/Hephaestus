import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { WorkspaceCapabilitiesSettings } from "./WorkspaceCapabilitiesSettings";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: WorkspaceCapabilitiesSettings,
	decorators: [withStandardPage],
	args: { workspaceSlug: "ase", practicesEnabled: true },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("On")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Review settings" })).toHaveAttribute(
			"href",
			"/w/ase/admin/practices/review",
		);
		await expect(canvas.getByRole("link", { name: "AI models" })).toHaveAttribute(
			"href",
			"/w/ase/admin/models",
		);
	},
});

/** Activity has no switch, so it names where each kind of subject is hidden and where it is shown again. */
export const WhereToShowPeopleAgain = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "People: Manage" })).toHaveAttribute(
			"href",
			"/w/ase/admin/members",
		);
		await expect(canvas.getByRole("link", { name: "People" })).toHaveAttribute(
			"href",
			"/w/ase/people",
		);
		await expect(canvas.getByRole("link", { name: "Hidden people" })).toHaveAttribute(
			"href",
			"/w/ase/admin/settings#hidden-people",
		);
	},
});

export const PracticeReviewsOff = meta.story({
	args: { practicesEnabled: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Off")).toBeVisible();
	},
});

/** On a phone, each sentence keeps the width of the row and its link stands below it. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const sentence = canvas.getByText(/^Set up a conversation model/u);
		await expect(
			canvas.getByRole("link", { name: "AI models" }).getBoundingClientRect().top,
		).toBeGreaterThanOrEqual(sentence.getBoundingClientRect().bottom);
	},
});
