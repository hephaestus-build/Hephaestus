import type { ReactElement } from "react";
import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { SidebarProvider } from "@/components/ui/sidebar";

import { NavAdmin } from "./NavAdmin";
import { withSidebarFrame } from "./sidebar-story-frame";

const meta = preview.meta({
	component: NavAdmin,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
	args: {
		workspaceSlug: "aet",
		integrationKinds: ["GITHUB", "SLACK", "OUTLINE"],
	},
	decorators: [withSidebarFrame],
});

export const Default = meta.story();

export const GitLabWorkspace = meta.story({
	args: {
		scmProviderType: "GITLAB",
		integrationKinds: ["GITLAB", "SLACK", "OUTLINE"],
	},
});

/** Every entry an owner sees, in order; Member onboarding is the owner's only addition. */
const OWNER_ENTRIES = [
	"Practices",
	"Members",
	"Team setup",
	"Team projects",
	"Member onboarding",
	"Integrations",
	"AI models",
	"AI usage",
	"Audit log",
	"Workspace settings",
];

/**
 * Practices comes first, because its reviews are the visit that recurs. The people entries follow
 * it, and Workspace settings, the occasional visit, comes last.
 */
export const OwnerNavigation = meta.story({
	args: { isOwner: true },
	play: async ({ canvas }) => {
		// Both sections are folded, so the list holds only the top-level entries.
		const entries = within(canvas.getByRole("list", { name: "Administration" })).getAllByRole(
			"listitem",
		);
		await expect(entries.map((entry) => entry.textContent)).toStrictEqual(OWNER_ENTRIES);
		await expect(canvas.getByRole("link", { name: "Member onboarding" })).toHaveAttribute(
			"href",
			"/w/aet/admin/onboarding",
		);
		await expect(canvas.getByRole("link", { name: "Workspace settings" })).toHaveAttribute(
			"href",
			"/w/aet/admin/settings",
		);
	},
});

export const ExpandedNavigation = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Practices" }));
		await userEvent.click(canvas.getByRole("button", { name: "Integrations" }));

		const practices = within(canvas.getByRole("list", { name: "Practices" }));
		await expect(practices.getAllByRole("link").map((link) => link.textContent)).toStrictEqual([
			"Practice reviews",
			"Practice setup",
			"Review settings",
			"Scans",
		]);
		await expect(canvas.getByRole("link", { name: "Scans" })).toHaveAttribute(
			"href",
			"/w/aet/admin/practices/scans",
		);
		canvas.getByRole("link", { name: "Overview" });
		canvas.getByRole("link", { name: "GitHub" });
	},
});

export const OptionalIntegrationsUnavailable = meta.story({
	args: {
		integrationKinds: ["GITHUB"],
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Integrations" }));

		canvas.getByRole("link", { name: "Overview" });
		canvas.getByRole("link", { name: "GitHub" });
		await expect(canvas.queryByRole("link", { name: "Slack" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("link", { name: "Outline" })).not.toBeInTheDocument();
	},
});

/** The sidebar folded to icons: the section is a link to its landing page. */
const foldedSidebar = [
	(Story: () => ReactElement) => (
		<SidebarProvider defaultOpen={false} className="min-h-0">
			<Story />
		</SidebarProvider>
	),
];

export const FoldedToIcons = meta.story({
	decorators: foldedSidebar,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Practices" })).toHaveAttribute(
			"href",
			"/w/aet/admin/practices/reviews/overview",
		);
	},
});

/** Folded to icons, the entries keep their order, and each tooltip says the entry's name. */
export const OwnerNavigationFolded = meta.story({
	args: { isOwner: true },
	decorators: foldedSidebar,
	play: async ({ canvas, canvasElement, userEvent }) => {
		await expect(canvas.getAllByRole("link").map((link) => link.textContent)).toStrictEqual(
			OWNER_ENTRIES,
		);
		canvas.getByRole("link", { name: "Audit log" }).focus();
		await userEvent.tab();
		await waitFor(async () =>
			expect(
				within(canvasElement.ownerDocument.body).getByText("Workspace settings", {
					selector: '[data-slot="tooltip-content"]',
				}),
			).toBeVisible(),
		);
	},
});

/** On a page inside a section, its entry is the one current page. */
export const CurrentPageInSection = meta.story({
	parameters: { router: { initialUrl: "/w/aet/admin/practices/scans" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Scans" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.getAllByRole("link", { current: "page" })).toHaveLength(1);
	},
});

/** Closing the section hides the current entry, so the section itself becomes the current page. */
export const CurrentPageInClosedSection = meta.story({
	parameters: { router: { initialUrl: "/w/aet/admin/practices/scans" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Practices" }));

		await waitFor(async () =>
			expect(canvas.queryByRole("link", { name: "Scans" })).not.toBeInTheDocument(),
		);
		await expect(canvas.getByRole("button", { name: "Practices" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.queryAllByRole("link", { current: "page" })).toHaveLength(0);
	},
});

/** Folded to icons, the section's link is the current page on every page inside it. */
export const CurrentPageInSectionFolded = meta.story({
	parameters: { router: { initialUrl: "/w/aet/admin/practices/scans" } },
	decorators: foldedSidebar,
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link", { current: "page" })).toStrictEqual([
			canvas.getByRole("link", { name: "Practices" }),
		]);
	},
});
