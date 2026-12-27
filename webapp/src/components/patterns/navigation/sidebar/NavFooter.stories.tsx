import { expect, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { SidebarFooter } from "@/components/ui/sidebar";

import { NavFooter } from "./NavFooter";
import { withSidebarFrame } from "./sidebar-story-frame";

/** The links at the foot of the sidebar depend on workspace membership and instance access. */
const meta = preview.meta({
	component: NavFooter,
	parameters: { layout: "centered" },
	args: { isAppAdmin: false, waitingReports: 0 },
	decorators: [withSidebarFrame],
	render: (args) => (
		<SidebarFooter>
			<NavFooter {...args} />
		</SidebarFooter>
	),
});

export const Default = meta.story();

/** Each entry names the place it opens, never the person who may open it. */
export const InstanceAdmin = meta.story({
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
});

/** Reports that wait in the console lead an admin there from anywhere. Without any, the row is gone. */
export const ReportsWaiting = meta.story({
	args: { isAppAdmin: true, waitingReports: 3, workspaceSlug: "engineering" },
	play: async ({ canvas }) => {
		const links = canvas.getAllByRole("link");
		for (const [index, link] of links.entries()) {
			const previous = links[index - 1];
			if (previous) {
				await expect(link.getBoundingClientRect().top).toBeGreaterThanOrEqual(
					previous.getBoundingClientRect().bottom,
				);
			}
			await expect(link.scrollWidth).toBeLessThanOrEqual(link.clientWidth);
		}
		await expect(
			canvas.getByRole("link", { name: "Product feedback, 3 reports waiting" }),
		).toHaveAttribute("href", "/admin/feedback?chromeWorkspace=engineering");
	},
});

export const OneReportWaiting = meta.story({
	args: { isAppAdmin: true, waitingReports: 1 },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Product feedback, 1 report waiting" }),
		).toBeVisible();
	},
});

export const WithWorkspace = meta.story({
	args: { workspaceSlug: "engineering" },
	play: async ({ canvas }) => {
		// `returnTo` is whatever URL the global router decorator happens to sit on, so only the
		// path before it is a literal.
		await expect(canvas.getByRole("link", { name: "Your AI choice" })).toHaveAttribute(
			"href",
			expect.stringMatching(/^\/w\/engineering\/onboarding\?returnTo=/u),
		);
	},
});

export const Collapsed = meta.story({
	args: { isAppAdmin: true, workspaceSlug: "engineering" },
	parameters: { sidebarCollapsed: true },
	play: async ({ canvas }) => {
		const aiChoice = canvas.getByRole("link", { name: "Your AI choice" });
		const instanceAdmin = canvas.getByRole("link", { name: "Instance administration" });
		// Lucide names each glyph on its svg; the rail shows nothing else, so the two must differ.
		await expect(aiChoice.querySelector("svg")).toHaveClass("lucide-sliders-horizontal");
		await expect(instanceAdmin.querySelector("svg")).toHaveClass("lucide-shield-check");
	},
});

/**
 * Folding the sidebar with ⌘B or Ctrl+B keeps focus on the entry that had it, and only the folded rail
 * describes an entry by its tooltip.
 */
export const FoldingKeepsFocus = meta.story({
	args: { isAppAdmin: true, workspaceSlug: "engineering" },
	parameters: { sidebarCollapsed: false },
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
});
