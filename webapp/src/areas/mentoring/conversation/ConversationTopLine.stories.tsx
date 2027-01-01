import { Link } from "@tanstack/react-router";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PageBack } from "@/components/patterns/details/PageBack";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ConversationMenu } from "./ConversationMenu";
import { ConversationTopLine } from "./ConversationTopLine";

const meta = preview.meta({
	component: ConversationTopLine,
	parameters: { layout: "fullscreen" },
	args: {
		back: <PageBack parent={{ path: "/w/acme", name: "workspace home" }} />,
		workspaceName: "Orbit Labs",
		activityLink: <Link to="/w/$workspaceSlug/activity" params={{ workspaceSlug: "acme" }} />,
		menu: <ConversationMenu status="idle" onDelete={fn()} />,
	},
});

/** "Activity" reads like the way back at the other end of the line. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const { fontSize, fontWeight } = getComputedStyle(canvas.getByRole("link", { name: /Back/u }));
		await expect(canvas.getByRole("link", { name: "Activity" })).toHaveStyle({
			fontSize,
			fontWeight,
		});
	},
});

/** A long name gives way to the menu, which stays in reach. */
export const LongNameOnPhone = meta.story({
	args: { workspaceName: "Research and Development of the Orbital Launch Platform" },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Conversation options" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
