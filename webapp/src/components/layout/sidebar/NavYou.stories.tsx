import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { NavYou } from "./NavYou";
import { withSidebarFrame } from "./sidebar-story-frame";

const meta = preview.meta({
	component: NavYou,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { workspaceSlug: "aet", practicesEnabled: true, showConversation: true },
	decorators: [withSidebarFrame],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "You" })).toBeVisible();
		const mark = canvas.getByRole("link", { name: "Ask Hephaestus" }).querySelector("svg");
		await expect(mark).toHaveAttribute("aria-hidden", "true");
	},
});
export const PracticesOff = meta.story({
	args: { practicesEnabled: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: "Practice profile" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Activity" })).toBeVisible();
	},
});
export const ConversationHidden = meta.story({
	args: { showConversation: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: "Ask Hephaestus" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Practice profile" })).toBeVisible();
	},
});
