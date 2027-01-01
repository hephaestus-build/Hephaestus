import { Link } from "@tanstack/react-router";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { SettingsRowLink } from "./SettingsRowLink";

const meta = preview.meta({
	component: SettingsRowLink,
	parameters: { layout: "padded" },
	args: {
		link: <Link to="/w/$workspaceSlug/admin/models" params={{ workspaceSlug: "ase" }} />,
		children: "AI models",
	},
});

/** The chevron is decoration, so the name of the link is the name of the page. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "AI models" })).toHaveAttribute(
			"href",
			"/w/ase/admin/models",
		);
	},
});
