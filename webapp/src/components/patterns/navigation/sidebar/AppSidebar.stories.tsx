import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { SidebarProvider, SidebarTrigger } from "@/components/ui/sidebar";

import { AppSidebar } from "./AppSidebar";

const mockWorkspace = {
	displayName: "Orbit Labs",
	accountLogin: "orbit-labs",
	workspaceSlug: "orbit",
	workspaceAddress: "https://hephaestus.example/w/orbit",
	id: 1,
	status: "ACTIVE",
	providerType: "GITHUB",
	createdAt: new Date("2025-01-15T00:00:00Z"),
	practicesEnabled: true,
	publishesPublicActivity: false,
	onlyOwner: false,
	linkHosts: [] as string[],
} as const;

type Scope = StoryContext["canvas"];

const MEMBER_ENTRIES = ["Ask Hephaestus", "Work", "Practices", "People"];
const ADMIN_ENTRIES = ["Overview", "Reviews", "Mentoring", "Integrations", "AI models", "Settings"];
const SERVER_ENTRIES = [
	"Overview",
	"Workspaces",
	"People",
	"Practice catalog",
	"AI models",
	"Product feedback",
	"Settings",
	"Research",
];

const onPhone = {
	globals: { viewport: { value: "phone390" } },
	parameters: { sidebarTrigger: true },
} as const;

/** The names of the entries in one list, in their order. */
function entriesOf(canvas: Scope, list: string) {
	return within(canvas.getByRole("list", { name: list }))
		.getAllByRole("link")
		.map((link) => link.textContent);
}

/** On a phone the sidebar is a sheet, which the person opens. */
async function openSheet(canvas: Scope, canvasElement: HTMLElement) {
	await userEvent.click(canvas.getByRole("button", { name: "Toggle sidebar" }));
	return within(
		await within(canvasElement.ownerDocument.body).findByRole("dialog", { name: "Navigation" }),
	);
}

const meta = preview.meta({
	component: AppSidebar,
	parameters: {
		layout: "fullscreen",
		docs: isolatedDocs,
	},
	args: {
		isAdmin: false,
		onAddWorkspace: fn(),
		showConversation: true,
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
				{parameters.sidebarTrigger === true && <SidebarTrigger />}
			</SidebarProvider>
		),
	],
});

export const Member = meta.story({
	play: async ({ canvas }) => {
		// The only landmark a screen reader can jump to for the app's navigation.
		canvas.getByRole("navigation", { name: "Primary" });
		await expect(entriesOf(canvas, "Workspace")).toEqual(MEMBER_ENTRIES);
		await expect(canvas.queryByText("Admin")).not.toBeInTheDocument();
	},
});

export const HomeWithNewFeedback = meta.story({
	args: { homeUnread: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Home, new feedback or plans" })).toHaveAttribute(
			"href",
			"/home?chromeWorkspace=orbit",
		);
	},
});

/** Folded to icons, an entry keeps its name for a screen reader and in its tooltip. */
export const MemberNarrow = meta.story({
	args: { conversationUnread: true },
	parameters: { sidebarCollapsed: true },
	play: async ({ canvas, canvasElement }) => {
		const workspace = canvas.getByRole("button", { name: "Orbit Labs orbit-labs" });
		await expect(workspace.getBoundingClientRect().width).toBeLessThanOrEqual(48);
		const conversation = canvas.getByRole("link", { name: "Ask Hephaestus, new answer" });
		await expect(conversation.querySelector("span[aria-hidden]")).toBeVisible();
		conversation.focus();
		await userEvent.tab({ shift: true });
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

export const MemberOnPhone = meta.story({
	...onPhone,
	play: async ({ canvas, canvasElement }) => {
		const sheet = await openSheet(canvas, canvasElement);
		await expect(entriesOf(sheet, "Workspace")).toEqual(MEMBER_ENTRIES);
	},
});

/** What an admin runs follows under its own heading. Practices and People open more tabs for them. */
export const WorkspaceAdmin = meta.story({
	args: { isAdmin: true },
	play: async ({ canvas }) => {
		await expect(entriesOf(canvas, "Workspace")).toEqual(MEMBER_ENTRIES);
		await expect(entriesOf(canvas, "Admin")).toEqual(ADMIN_ENTRIES);
	},
});

export const OverviewNeedsAttention = meta.story({
	args: { isAdmin: true, overviewNeedsAttention: true },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("link", { name: "Overview, needs an admin" }),
		).toHaveAttribute("href", "/w/orbit/overview");
	},
});

export const WorkspaceAdminNarrow = meta.story({
	args: { isAdmin: true },
	parameters: { sidebarCollapsed: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("separator")).toBeVisible();
		await expect(entriesOf(canvas, "Admin")).toEqual(ADMIN_ENTRIES);
	},
});

export const WorkspaceAdminOnPhone = meta.story({
	...onPhone,
	args: { isAdmin: true },
	play: async ({ canvas, canvasElement }) => {
		const sheet = await openSheet(canvas, canvasElement);
		await expect(entriesOf(sheet, "Admin")).toEqual(ADMIN_ENTRIES);
	},
});

/** An owner has the entries of an admin. Member onboarding is one more tab of Settings. */
export const WorkspaceOwner = meta.story({
	args: { isAdmin: true, isOwner: true },
	play: async ({ canvas }) => {
		await expect(entriesOf(canvas, "Admin")).toEqual(ADMIN_ENTRIES);
	},
});

export const Server = meta.story({
	args: { context: "admin", waitingReports: 3 },
	play: async ({ canvas, canvasElement }) => {
		await expect(entriesOf(canvas, "Instance administration")).toEqual(SERVER_ENTRIES);
		await expect(
			canvas.getByRole("link", { name: /Product feedback, 3 reports waiting/u }),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to app" })).toHaveAttribute(
			"href",
			"/w/orbit",
		);
		const content = canvasElement.querySelector<HTMLElement>('[data-slot="sidebar-content"]');
		if (!content) {
			throw new Error("sidebar content not found");
		}
		await expect(content.scrollWidth).toBeLessThanOrEqual(content.clientWidth);
	},
});

export const ServerOnPhone = meta.story({
	...onPhone,
	args: { context: "admin", waitingReports: 3 },
	play: async ({ canvas, canvasElement }) => {
		const sheet = await openSheet(canvas, canvasElement);
		await expect(entriesOf(sheet, "Instance administration")).toEqual(SERVER_ENTRIES);
	},
});

export const ServerWithoutWorkspace = meta.story({
	args: { context: "admin", workspaces: [], activeWorkspace: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Overview" })).toHaveAttribute("href", "/admin");
		await expect(canvas.getByRole("link", { name: "Back to app" })).toHaveAttribute("href", "/");
		await expect(canvas.queryByText(/no workspace/iu)).not.toBeInTheDocument();
	},
});

/** An instance admin in a workspace that they are not a member of: only what an admin runs. */
export const InstanceAdminInWorkspace = meta.story({
	args: {
		showConversation: false,
		activeWorkspace: undefined,
		administrationWorkspaceSlug: "tidal",
		administrationWorkspace: { displayName: "Tidal Works", providerType: "GITLAB" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Tidal Works administration")).toBeVisible();
		await expect(entriesOf(canvas, "Workspace")).toEqual(["Practices", "People"]);
		await expect(entriesOf(canvas, "Admin")).toEqual(ADMIN_ENTRIES);
		await expect(canvas.getByRole("link", { name: "People" })).toHaveAttribute(
			"href",
			"/w/tidal/admin/members",
		);
		await expect(canvas.queryByText("Orbit Labs")).not.toBeInTheDocument();
	},
});

export const InstanceAdminInWorkspaceNarrow = meta.story({
	args: InstanceAdminInWorkspace.input.args,
	parameters: { sidebarCollapsed: true },
});

export const InstanceAdminInWorkspaceOnPhone = meta.story({
	...onPhone,
	args: InstanceAdminInWorkspace.input.args,
	play: async ({ canvas, canvasElement }) => {
		const sheet = await openSheet(canvas, canvasElement);
		await expect(entriesOf(sheet, "Admin")).toEqual(ADMIN_ENTRIES);
	},
});

/** The person has no conversation, or the workspace has no model for it yet. The other entries stay. */
export const ConversationHidden = meta.story({
	args: { showConversation: false },
	play: async ({ canvas }) => {
		await expect(entriesOf(canvas, "Workspace")).toEqual(["Work", "Practices", "People"]);
	},
});

/** Work and People stay when the workspace does not use practices. */
export const PracticesOff = meta.story({
	args: { activeWorkspace: { ...mockWorkspace, practicesEnabled: false } },
	play: async ({ canvas }) => {
		await expect(entriesOf(canvas, "Workspace")).toEqual(["Ask Hephaestus", "Work", "People"]);
	},
});

/** An admin sets practices up before they turn them on, so the entry stays and opens the setup. */
export const PracticesOffAdmin = meta.story({
	args: { isAdmin: true, activeWorkspace: { ...mockWorkspace, practicesEnabled: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Practices" })).toHaveAttribute(
			"href",
			"/w/orbit/admin/practices",
		);
	},
});

/** The collapsed sidebar shows the empty state once and adds no unavailable button. */
export const CollapsedNoWorkspace = meta.story({
	parameters: { sidebarCollapsed: true },
	args: {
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

export const NoWorkspace = meta.story({
	args: {
		workspaces: [],
		activeWorkspace: undefined,
	},
});

export const WorkspaceEmptyStateOnPage = meta.story({
	parameters: { sidebarCollapsed: true },
	args: {
		workspaces: [],
		activeWorkspace: undefined,
		workspaceCreation: "allowed",
		showWorkspaceEmptyState: false,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Home" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Create workspace" })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "No workspace" })).toBeNull();
	},
});

export const LoadingWorkspaces = meta.story({
	args: {
		workspaces: [],
		activeWorkspace: undefined,
		workspacesLoading: true,
	},
});

export const InstanceAdministrationLoading = meta.story({
	args: {
		showConversation: false,
		activeWorkspace: undefined,
		administrationWorkspaceSlug: "tidal",
		workspacesLoading: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Workspace administration")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /: back to instance workspaces$/u }),
		).toBeVisible();
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Orbit Labs")).not.toBeInTheDocument();
	},
});

/** The details did not load for a reason a second read can fix, so the sidebar offers one. */
export const InstanceAdministrationUnavailable = meta.story({
	args: {
		showConversation: false,
		activeWorkspace: undefined,
		administrationWorkspaceSlug: "tidal",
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
		await expect(canvas.queryByText("Orbit Labs")).not.toBeInTheDocument();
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
