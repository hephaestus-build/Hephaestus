import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { SidebarProvider } from "@/components/ui/sidebar";

import { AppSidebar } from "./AppSidebar";

const mockWorkspace = {
	displayName: "AET",
	accountLogin: "aet-org",
	workspaceSlug: "aet",
	workspaceAddress: "https://hephaestus.build/w/aet",
	id: 1,
	status: "ACTIVE",
	providerType: "GITHUB",
	createdAt: new Date("2025-01-15T00:00:00Z"),
	practicesEnabled: true,
	publishesPublicActivity: false,
	onlyOwner: false,
	linkHosts: [] as string[],
} as const;

const meta = preview.meta({
	component: AppSidebar,
	parameters: {
		layout: "fullscreen",
	},
	tags: ["autodocs"],
	args: {
		isAdmin: false,
		isAppAdmin: false,
		showConversation: true,
		integrationKinds: ["GITHUB", "SLACK", "OUTLINE"],
		context: "main",
		workspaces: [mockWorkspace],
		activeWorkspace: mockWorkspace,
	},
	decorators: [
		// One provider for each story: a second one would register the sidebar's shortcut twice.
		(Story, { parameters }) => (
			<SidebarProvider
				defaultOpen={parameters.sidebarCollapsed !== true}
				className="w-full max-w-[16rem]"
			>
				<Story />
			</SidebarProvider>
		),
	],
});

export const RegularUser = meta.story({
	args: {
		isAdmin: false,
		context: "main",
		activeWorkspace: mockWorkspace,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Administration")).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: /Ask Hephaestus/u })).toBeVisible();
		await expect(
			within(canvas.getByRole("list", { name: "You" }))
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toEqual(["Practice profile", "Activity", "Your Mentoring Plans", "Ask Hephaestus"]);
		await expect(
			within(canvas.getByRole("list", { name: "Workspace" }))
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toEqual(["Practices across the workspace", "Workspace activity", "Teams"]);
		// The only landmark a screen reader can jump to for the app's navigation.
		const navigation = canvas.getByRole("navigation", { name: "Primary" });
		await expect(within(navigation).getByRole("link", { name: "Activity" })).toBeVisible();
	},
});

/**
 * Collapsed to icons on a desktop, the workspace button shows only the avatar but still says which
 * workspace it is: the name and login stay readable to a screen reader, whether the avatar loads or not.
 */
export const Collapsed = meta.story({
	parameters: { sidebarCollapsed: true },
	play: async ({ canvas, canvasElement }) => {
		const workspace = canvas.getByRole("button", { name: "AET aet-org" });
		// Icon width proves the real sidebar collapsed, not a story that only names it so.
		await expect(workspace.getBoundingClientRect().width).toBeLessThanOrEqual(48);
		canvas.getByRole("list", { name: "You" });
		canvas.getByRole("list", { name: "Workspace" });
		await expect(canvas.getByRole("separator")).toBeVisible();
		canvas.getByRole("link", { name: "Activity" }).focus();
		await userEvent.tab();
		await waitFor(async () =>
			expect(
				within(canvasElement.ownerDocument.body).getByText("Your Mentoring Plans", {
					selector: '[data-slot="tooltip-content"]',
				}),
			).toBeVisible(),
		);
	},
});

/** Collapsed with no workspace, a member's button still says there is none, and stays unavailable. */
export const CollapsedNoWorkspace = meta.story({
	parameters: { sidebarCollapsed: true },
	args: {
		isAppAdmin: false,
		workspaces: [],
		activeWorkspace: undefined,
	},
	play: async ({ canvas }) => {
		const empty = canvas.getByRole("button", { name: "No workspace" });
		await expect(empty).toBeDisabled();
		await expect(empty.getBoundingClientRect().width).toBeLessThanOrEqual(48);
	},
});

/** Collapsed with no workspace, an instance admin's button still says that it creates one. */
export const CollapsedNoWorkspaceAppAdmin = meta.story({
	parameters: { sidebarCollapsed: true },
	args: {
		isAppAdmin: true,
		workspaces: [],
		activeWorkspace: undefined,
	},
	play: async ({ canvas }) => {
		const create = canvas.getByRole("button", { name: "Create workspace" });
		await expect(create).toBeEnabled();
		await expect(create.getBoundingClientRect().width).toBeLessThanOrEqual(48);
	},
});

export const WorkspaceAdminUser = meta.story({
	args: {
		isAdmin: true,
		isAppAdmin: false,
		context: "main",
		activeWorkspace: mockWorkspace,
	},
	play: async ({ canvas }) => {
		canvas.getByRole("list", { name: "Administration" });
		await expect(canvas.getByRole("link", { name: "Teams" })).toHaveAttribute(
			"href",
			"/w/aet/teams",
		);
		await expect(canvas.getByRole("link", { name: "Team setup" })).toHaveAttribute(
			"href",
			"/w/aet/admin/teams",
		);
		await expect(canvas.queryByText("Instance administration")).not.toBeInTheDocument();
	},
});

export const AdminUser = meta.story({
	args: {
		isAdmin: true,
		isAppAdmin: true,
		context: "main",
		activeWorkspace: mockWorkspace,
	},
	play: async ({ canvas }) => {
		canvas.getByText("Administration");
	},
});

export const AdminContext = meta.story({
	args: {
		isAppAdmin: true,
		context: "admin",
		activeWorkspace: mockWorkspace,
	},
	play: async ({ canvas, canvasElement }) => {
		canvas.getByText("Practice catalog");
		await expect(canvas.getByRole("link", { name: "Back to app" })).toHaveAttribute(
			"href",
			"/w/aet",
		);
		const content = canvasElement.querySelector<HTMLElement>('[data-slot="sidebar-content"]');
		if (!content) {
			throw new Error("sidebar content not found");
		}
		await expect(content.scrollWidth).toBeLessThanOrEqual(content.clientWidth);
	},
});

export const AdminContextNoWorkspace = meta.story({
	args: {
		isAppAdmin: true,
		context: "admin",
		workspaces: [],
		activeWorkspace: undefined,
	},
	play: async ({ canvas }) => {
		// The footer link takes the name of the console's own group, so the place has one name.
		await expect(canvas.getAllByText("Instance administration")).toHaveLength(2);
		await expect(canvas.getByRole("link", { name: "Back to app" })).toHaveAttribute("href", "/");
		await expect(canvas.queryByText(/no workspace/iu)).not.toBeInTheDocument();
	},
});

export const PracticeReviewsOff = meta.story({
	args: {
		activeWorkspace: { ...mockWorkspace, practicesEnabled: false },
		workspaces: [{ ...mockWorkspace, practicesEnabled: false }],
	},
});

export const NoWorkspace = meta.story({
	args: {
		workspaces: [],
		activeWorkspace: undefined,
	},
});

export const LoadingWorkspaces = meta.story({
	args: {
		workspaces: [],
		activeWorkspace: undefined,
		workspacesLoading: true,
	},
});

/** A non-member, or a workspace with no conversation model ready yet: the other entries stay. */
export const ConversationHidden = meta.story({
	args: {
		showConversation: false,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: /Ask Hephaestus/u })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Activity" })).toBeVisible();
	},
});

export const InstanceWorkspaceAdministration = meta.story({
	args: {
		isAppAdmin: true,
		isAdmin: true,
		showConversation: false,
		activeWorkspace: undefined,
		administrationWorkspaceSlug: "tutors",
		administrationWorkspace: {
			displayName: "Tutors",
			providerType: "GITLAB",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Tutors administration")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Workspace settings" })).toHaveAttribute(
			"href",
			"/w/tutors/admin/settings",
		);
		await expect(canvas.queryByRole("link", { name: "Activity" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("list", { name: "You" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("list", { name: "Workspace" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Team setup" })).toHaveAttribute(
			"href",
			"/w/tutors/admin/teams",
		);
		await expect(canvas.queryByText("AET")).not.toBeInTheDocument();
	},
});

export const InstanceAdministrationLoading = meta.story({
	args: {
		isAppAdmin: true,
		showConversation: false,
		activeWorkspace: undefined,
		administrationWorkspaceSlug: "tutors",
		workspacesLoading: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Workspace administration")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /: back to instance workspaces$/u }),
		).toBeVisible();
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
		await expect(canvas.queryByText("AET")).not.toBeInTheDocument();
	},
});

/** The details did not load for a reason a second read can fix, so the sidebar offers one. */
export const InstanceAdministrationUnavailable = meta.story({
	args: {
		isAppAdmin: true,
		showConversation: false,
		activeWorkspace: undefined,
		administrationWorkspaceSlug: "tutors",
		administrationWorkspaceError: { pending: false, error: { status: 503 }, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		// The page announces the failure; the sidebar says why its links are missing, without an alert.
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
		await expect(canvas.getByText("We could not load the workspace details")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(
			canvas.getByRole("link", { name: /: back to instance workspaces$/u }),
		).toBeVisible();
		await expect(canvas.queryByText("AET")).not.toBeInTheDocument();
		await expect(canvas.queryByText("No workspace")).not.toBeInTheDocument();
	},
});

export const InstanceAdministrationRetryPending = meta.story({
	args: {
		...InstanceAdministrationUnavailable.input.args,
		administrationWorkspaceError: { error: { status: 503 }, onRetry: fn(), pending: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A refused read says so and offers no retry, which would be refused again. */
export const InstanceAdministrationRefused = meta.story({
	args: {
		...InstanceAdministrationUnavailable.input.args,
		administrationWorkspaceError: { pending: false, error: { status: 403 }, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You do not have access to the workspace details")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
	},
});

/** Shared pages stay available when the workspace does not run practice reviews. */
export const PracticesOff = meta.story({
	args: { activeWorkspace: { ...mockWorkspace, practicesEnabled: false } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: "Practice profile" })).not.toBeInTheDocument();
		await expect(
			canvas.queryByRole("link", { name: "Practices across the workspace" }),
		).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Workspace activity" })).toBeVisible();
	},
});

/**
 * An admin keeps the Practices section when practices are off: Review settings is where they are
 * turned on, Practice setup is where the workspace adopts practices first, and past reviews stay
 * readable.
 */
export const PracticesOffAdmin = meta.story({
	args: { isAdmin: true, activeWorkspace: { ...mockWorkspace, practicesEnabled: false } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: "Practice profile" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Practices" }));
		await expect(canvas.getByRole("link", { name: "Review settings" })).toHaveAttribute(
			"href",
			"/w/aet/admin/practices/review",
		);
	},
});

export const CollapsedWorkspaceAdmin = meta.story({
	args: WorkspaceAdminUser.input.args,
	parameters: { sidebarCollapsed: true },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("separator")).toHaveLength(2);
		for (const separator of canvas.getAllByRole("separator")) {
			await expect(separator).toBeVisible();
		}
		await expect(canvas.getByRole("link", { name: "Team setup" })).toHaveAttribute(
			"href",
			"/w/aet/admin/teams",
		);
	},
});
