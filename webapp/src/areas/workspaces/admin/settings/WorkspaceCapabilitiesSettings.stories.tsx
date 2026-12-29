import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { seminarCourse, studioCourse } from "#screenshot-story";

import { withStandardPage } from "@/stories/decorators";

import { WorkspaceCapabilitiesSettings } from "./WorkspaceCapabilitiesSettings";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: WorkspaceCapabilitiesSettings,
	decorators: [withStandardPage],
	args: { workspaceSlug: "ase", practicesEnabled: true, provider: "GITHUB" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("On")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "Settings: Reviews and feedback" }),
		).toHaveAttribute("href", "/w/ase/admin/practices/review");
		await expect(canvas.getByRole("link", { name: "AI models" })).toHaveAttribute(
			"href",
			"/w/ase/models?purpose=CONVERSATION",
		);
	},
});

/** Activity has no switch, so it names where each kind of subject is hidden and where it is shown again. */
export const WhereToShowPeopleAgain = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "People: Members" })).toHaveAttribute(
			"href",
			"/w/ase/admin/members",
		);
		await expect(canvas.getByRole("link", { name: "People: Team setup" })).toHaveAttribute(
			"href",
			"/w/ase/admin/teams",
		);
		await expect(canvas.getByRole("link", { name: "Work: Workspace" })).toHaveAttribute(
			"href",
			"/w/ase/work?view=workspace",
		);
		await expect(canvas.getByRole("link", { name: "Hidden people" })).toHaveAttribute(
			"href",
			"/w/ase/settings#hidden-people",
		);
	},
});

export const PracticeReviewsOff = meta.story({
	args: { practicesEnabled: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Off")).toBeVisible();
	},
});

export const StudioCourse = meta.story({
	args: { workspaceSlug: studioCourse.slug, provider: "FIGMA" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Work: Workspace" })).toHaveAttribute(
			"href",
			`/w/${studioCourse.slug}/work?view=workspace`,
		);
		await expect(canvas.queryByRole("link", { name: "People: Team setup" })).toBeNull();
		await expect(canvas.queryByText(/repositories/iu)).toBeNull();
	},
});

export const ThesisSeminar = meta.story({
	args: { workspaceSlug: seminarCourse.slug, provider: "OUTLINE" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Work: Workspace" })).toHaveAttribute(
			"href",
			`/w/${seminarCourse.slug}/work?view=workspace`,
		);
		await expect(canvas.queryByRole("link", { name: "People: Team setup" })).toBeNull();
		await expect(canvas.queryByText(/repositories/iu)).toBeNull();
	},
});
