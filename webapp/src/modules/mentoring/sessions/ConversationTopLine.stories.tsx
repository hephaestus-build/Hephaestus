import { Link } from "@tanstack/react-router";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageSectionContext } from "@/components/patterns/page/page-section";
import { asTabOf, MENTORING } from "@/stories/entry-tabs";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ConversationMenu } from "./ConversationMenu";
import { ConversationTopLine } from "./ConversationTopLine";

const meta = preview.meta({
	component: ConversationTopLine,
	parameters: { layout: "fullscreen", router: { initialUrl: "/w/acme/conversation" } },
	decorators: [asTabOf(MENTORING)],
	args: {
		activityLink: <Link to="/w/$workspaceSlug/activity" params={{ workspaceSlug: "acme" }} />,
		menu: <ConversationMenu status="idle" onDelete={fn()} />,
	},
});

/** The conversation is the first tab of Mentoring. No Back leads away from a page of the sidebar. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Mentoring" })).toBeVisible();
		const tabs = within(canvas.getByRole("navigation", { name: "Mentoring" }));
		await expect(tabs.getByRole("link", { name: "Conversation" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(tabs.getAllByRole("link").map((tab) => tab.textContent)).toStrictEqual([
			"Conversation",
			"Feedback",
			"Goals",
			"Programs",
		]);
		await expect(canvas.queryByRole("link", { name: /Back/u })).toBeNull();
		await expect(canvas.getByRole("link", { name: "Activity" })).toBeVisible();
	},
});

/** The title, the two actions and the four tabs fit a phone. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Conversation options" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Programs" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** Opened by its address where the navigation does not offer it: the title and the actions alone. */
export const WithoutTabs = meta.story({
	decorators: [
		(Story) => (
			<PageSectionContext value={undefined}>
				<Story />
			</PageSectionContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Mentoring" })).toBeVisible();
		await expect(canvas.queryByRole("navigation", { name: "Mentoring" })).toBeNull();
		await expect(canvas.getByRole("link", { name: "Activity" })).toBeVisible();
	},
});
