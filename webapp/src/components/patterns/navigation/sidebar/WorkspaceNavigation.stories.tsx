import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withSidebarFrame } from "./sidebar-story-frame";
import { WorkspaceNavigation } from "./WorkspaceNavigation";

const meta = preview.meta({
	component: WorkspaceNavigation,
	parameters: { layout: "centered" },
	args: {
		workspaceSlug: "aet",
		practicesEnabled: true,
		showConversation: true,
		conversationUnread: false,
	},
	decorators: [withSidebarFrame],
});

/** Your activity shows work that needs you. Workspace activity covers everyone in the workspace or a selected team. */
export const Default = meta.story({
	parameters: { router: { initialUrl: "/w/aet/activity" } },
	play: async ({ canvas }) => {
		const personal = within(canvas.getByRole("list", { name: "You" }));
		const workspace = within(canvas.getByRole("list", { name: "Workspace" }));
		await expect(personal.getByRole("link", { name: "Your activity" })).toHaveAttribute(
			"href",
			"/w/aet/activity",
		);
		await expect(workspace.getByRole("link", { name: "Workspace activity" })).toHaveAttribute(
			"href",
			"/w/aet/workspace-activity",
		);
		await expect(workspace.getByRole("link", { name: "Teams" })).toHaveAttribute(
			"href",
			"/w/aet/teams",
		);
		for (const link of canvas.getAllByRole("link")) {
			const label = link.querySelector("span");
			if (label) {
				await expect(label.scrollWidth).toBeLessThanOrEqual(label.clientWidth);
			}
		}
	},
});

export const Unread = meta.story({
	args: { conversationUnread: true },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "Ask Hephaestus, new answer" });
		await expect(link).toHaveAttribute("href", "/w/aet/conversation");
		await expect(link).toHaveAttribute(
			"data-agent-confirm",
			"Opens your conversation with Hephaestus and marks its answers read.",
		);
		await expect(link.querySelector("span[aria-hidden]")).toBeVisible();
	},
});

export const PracticesOff = meta.story({
	args: { practicesEnabled: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: /practice/iu })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Your activity" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Workspace activity" })).toBeVisible();
	},
});

export const ConversationUnavailable = meta.story({
	args: { showConversation: false, conversationUnread: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: /Ask Hephaestus/u })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Practice profile" })).toBeVisible();
	},
});
