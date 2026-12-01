import type { Meta, StoryObj } from "@storybook/react";
import { expect, userEvent, waitFor } from "storybook/test";

import { Sidebar, SidebarFooter, SidebarProvider } from "@/components/ui/sidebar";

import { NavFooter } from "./NavFooter";

/**
 * The footer is where the member's own AI choice lives, one click from any page. In the collapsed
 * rail only the icons remain. No two footer entries may share a glyph, and Collapsed asserts it.
 */
const meta = {
	component: NavFooter,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
	decorators: [
		// A story decorator would render inside this one, nesting a second provider under an open
		// sidebar, so the switch to the foldable rail has to happen here.
		(Story, { parameters }) =>
			typeof parameters.sidebarCollapsed === "boolean" ? (
				<SidebarProvider defaultOpen={!parameters.sidebarCollapsed}>
					<Sidebar collapsible="icon">
						<SidebarFooter>
							<Story />
						</SidebarFooter>
					</Sidebar>
				</SidebarProvider>
			) : (
				<div className="w-64 rounded-lg border border-border bg-sidebar p-2">
					<SidebarProvider className="min-h-0">
						<Story />
					</SidebarProvider>
				</div>
			),
	],
} satisfies Meta<typeof NavFooter>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};

/** Each entry names the place it opens, never the person who may open it. */
export const InstanceAdmin: Story = {
	args: { isAppAdmin: true, workspaceSlug: "engineering" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Instance administration" })).toHaveAttribute(
			"href",
			"/admin?chromeWorkspace=engineering",
		);
		await expect(canvas.getAllByRole("link").map((link) => link.textContent)).toEqual([
			"Instance administration",
			"Your AI choice",
			"User settings",
		]);
	},
};

/** Reports that wait in the console lead an admin there from anywhere. Without any, the row is gone. */
export const ReportsWaiting: Story = {
	args: { isAppAdmin: true, waitingReports: 3, workspaceSlug: "engineering" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "3 reports waiting" })).toHaveAttribute(
			"href",
			"/admin/feedback?chromeWorkspace=engineering",
		);
	},
};

export const OneReportWaiting: Story = {
	args: { isAppAdmin: true, waitingReports: 1 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "1 report waiting" })).toBeVisible();
	},
};

export const WithWorkspace: Story = {
	args: { workspaceSlug: "engineering" },
	play: async ({ canvas }) => {
		// `returnTo` is whatever URL the global router decorator happens to sit on, so only the
		// path before it is a literal.
		await expect(canvas.getByRole("link", { name: "Your AI choice" })).toHaveAttribute(
			"href",
			expect.stringMatching(/^\/w\/engineering\/onboarding\?returnTo=/u),
		);
	},
};

export const Collapsed: Story = {
	args: { isAppAdmin: true, workspaceSlug: "engineering" },
	parameters: { layout: "fullscreen", sidebarCollapsed: true },
	play: async ({ canvas }) => {
		const aiChoice = canvas.getByRole("link", { name: "Your AI choice" });
		const instanceAdmin = canvas.getByRole("link", { name: "Instance administration" });
		// Lucide names each glyph on its svg; the rail shows nothing else, so the two must differ.
		await expect(aiChoice.querySelector("svg")).toHaveClass("lucide-sliders-horizontal");
		await expect(instanceAdmin.querySelector("svg")).toHaveClass("lucide-shield-check");
	},
};

/**
 * Folding the sidebar with ⌘B or Ctrl+B keeps focus on the entry that had it, and only the folded rail
 * describes an entry by its tooltip.
 */
export const FoldingKeepsFocus: Story = {
	args: { isAppAdmin: true, workspaceSlug: "engineering" },
	parameters: { layout: "fullscreen", sidebarCollapsed: false },
	play: async ({ canvas }) => {
		const aiChoice = canvas.getByRole("link", { name: "Your AI choice" });
		await expect(aiChoice).toHaveAccessibleDescription("");
		aiChoice.focus();
		await userEvent.keyboard("{Control>}b{/Control}");
		await waitFor(async () =>
			expect(aiChoice.closest("[data-state]")).toHaveAttribute("data-state", "collapsed"),
		);
		await expect(aiChoice).toHaveFocus();
		await expect(aiChoice).toHaveAccessibleDescription("Your AI choice");
	},
};
