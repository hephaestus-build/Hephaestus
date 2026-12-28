import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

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
		docs: isolatedDocs,
	},
	args: {
		isAdmin: false,
		onAddWorkspace: fn(),
		isAppAdmin: false,
		showConversation: true,
		integrationKinds: ["GITHUB", "SLACK", "OUTLINE"],
		context: "main",
		workspaces: [mockWorkspace],
		activeWorkspace: mockWorkspace,
	},
	decorators: [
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
		).toEqual(["Practice profile", "My reviews", "Your activity", "Ask Hephaestus"]);
		await expect(
			within(canvas.getByRole("list", { name: "Workspace" }))
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toEqual(["Workspace activity", "Workspace practices", "Teams"]);
		// The only landmark a screen reader can jump to for the app's navigation.
		const navigation = canvas.getByRole("navigation", { name: "Primary" });
		await expect(within(navigation).getByRole("link", { name: "Your activity" })).toBeVisible();
	},
});

/**
 * Collapsed to icons on a desktop, the workspace button shows only the avatar but still says which
 * workspace it is: the name and login stay readable to a screen reader, whether the avatar loads or not.
 */
export const Collapsed = meta.story({
	args: { conversationUnread: true },
	parameters: { sidebarCollapsed: true },
	play: async ({ canvas, canvasElement }) => {
		const workspace = canvas.getByRole("button", { name: "AET aet-org" });
		// Icon width proves the real sidebar collapsed, not a story that only names it so.
		await expect(workspace.getBoundingClientRect().width).toBeLessThanOrEqual(48);
		const conversation = canvas.getByRole("link", { name: "Ask Hephaestus, new answer" });
		await expect(conversation.querySelector("span[aria-hidden]")).toBeVisible();
		canvas.getByRole("list", { name: "You" });
		canvas.getByRole("list", { name: "Workspace" });
		await expect(canvas.getByRole("separator")).toBeVisible();
		canvas.getByRole("link", { name: "Your activity" }).focus();
		await userEvent.tab();
		await waitFor(async () =>
			expect(
				within(canvasElement.ownerDocument.body).getByText("Ask Hephaestus, new answer", {
					selector: '[data-slot="tooltip-content"]',
				}),
			).toBeVisible(),
		);
	},
});

/** The collapsed sidebar shows the empty state once and adds no unavailable button. */
export const CollapsedNoWorkspace = meta.story({
	parameters: { sidebarCollapsed: true },
	args: {
		isAppAdmin: false,
		workspaces: [],
		activeWorkspace: undefined,
	},
	play: async ({ canvas }) => {
		const empty = canvas.getByRole("status");
		await expect(empty).toHaveTextContent("No workspace");
		await expect(empty.getBoundingClientRect().width).toBeLessThanOrEqual(48);
	},
});

/** Collapsed with no workspace, an instance admin's button still says that it creates one. */
export const CollapsedNoWorkspaceAppAdmin = meta.story({
	parameters: { sidebarCollapsed: true },
	args: {
		isAppAdmin: true,
		workspaceCreation: "allowed",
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
		waitingReports: 3,
		activeWorkspace: mockWorkspace,
	},
	play: async ({ canvas, canvasElement }) => {
		canvas.getByText("Practice catalog");
		await expect(
			canvas.getByRole("link", { name: /Product feedback 3 reports waiting/u }),
		).toBeVisible();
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
		await expect(canvas.getByText("Instance administration")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Overview" })).toHaveAttribute("href", "/admin");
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
		await expect(canvas.getByRole("link", { name: "Your activity" })).toBeVisible();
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
		await expect(canvas.queryByRole("link", { name: "Your activity" })).not.toBeInTheDocument();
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
			canvas.queryByRole("link", { name: "Workspace practices" }),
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
