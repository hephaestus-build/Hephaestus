import { Link } from "@tanstack/react-router";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { NavContextHeader } from "./NavContextHeader";
import { withSidebarFrame } from "./sidebar-story-frame";

const meta = preview.meta({
	component: NavContextHeader,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		title: "Ask Hephaestus",
		backLink: <Link to="/" />,
	},
	decorators: [withSidebarFrame],
});

export const Default = meta.story();

export const LongTitle = meta.story({
	args: { title: "A context whose name is far too long to fit in the sidebar" },
	play: async ({ canvas }) => {
		const button = canvas.getByRole("link");
		await expect(button.scrollWidth).toBeLessThanOrEqual(button.clientWidth);
	},
});
