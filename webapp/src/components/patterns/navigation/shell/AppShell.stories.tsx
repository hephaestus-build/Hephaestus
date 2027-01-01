import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";
import { ORBIT, ShellExample } from "@/stories/shell-pages";
import { hoursBefore } from "@/stories/story-clock";
import { precedes } from "@/test/dom";

import { AppSidebar } from "@/components/patterns/navigation/sidebar/AppSidebar";
import { EnvironmentBadge } from "@/components/patterns/navigation/sidebar/EnvironmentBadge";
import { InstanceNavigation } from "@/components/patterns/navigation/sidebar/InstanceNavigation";
import { SidebarBrand } from "@/components/patterns/navigation/sidebar/SidebarBrand";
import { AccountMenu } from "./AccountMenu";
import { AppShell } from "./AppShell";
import { PhoneNavigationButton } from "./PhoneNavigationButton";
import { PublicFooter } from "./PublicFooter";
import { PublicHeader } from "./PublicHeader";

type Canvas = StoryContext["canvas"];

const LONG_NAME = "Software Engineering Education Research Group";

const COMMIT = "cb544ad6fa0c1d2e3f405162738495a6b7c8d9e0";

const STAGING = {
	environmentName: "Staging",
	build: {
		version: "0.74.0-rc.2",
		commit: COMMIT,
		startedAt: hoursBefore(2).toISOString(),
	},
};

async function openAccountMenu(canvas: Pick<Canvas, "getByRole">) {
	await userEvent.click(canvas.getByRole("button", { name: /^Ada Lovelace/u }));
	const menu = await screen.findByRole("menu");
	await expectSettledVisible(menu);
	return within(menu);
}

/** Help opens beside the menu, and on a phone in its place. */
async function openHelp(canvas: Pick<Canvas, "getByRole">) {
	const menu = await openAccountMenu(canvas);
	await userEvent.click(menu.getByRole("menuitem", { name: "Help" }));
	const guide = await screen.findByRole("menuitem", { name: /^User guide/u });
	await expectSettledVisible(guide);
	return within(guide.ownerDocument.body);
}

/** On a phone the sidebar is a sheet, which the menu button opens. */
async function openPhoneNavigation(canvas: Canvas) {
	await userEvent.click(canvas.getByRole("button", { name: /Toggle sidebar$/u }));
	const sheet = await screen.findByRole("dialog", { name: "Navigation" });
	await expectSettledVisible(sheet);
	return within(sheet);
}

const meta = preview.meta({
	component: ShellExample,
	subcomponents: {
		AppShell,
		AppSidebar,
		SidebarBrand,
		EnvironmentBadge,
		InstanceNavigation,
		AccountMenu,
		PhoneNavigationButton,
		PublicHeader,
		PublicFooter,
	},
	parameters: {
		layout: "fullscreen",
		docs: {
			...isolatedDocs,
			description: {
				component: [
					"The frame around each page: the sidebar and the page, with no header and no footer between them.",
					"**Use it** once, in the root route. A page never renders it.\n**Not for** the margins and the width of a page: the route gives `StandardPageSurface`, and the page starts with `PageLayout`.",
					"Without `sidebar`, the reader is not signed in and `header` is the public header. On a phone the sidebar is a sheet that the navigation button opens. `fullscreen` is for a page that scrolls inside itself, such as the conversation.",
					"Each example builds the whole app around the frame. The links work, so you can go from the workspace to instance administration and back.",
				].join("\n\n"),
			},
		},
		router: { initialUrl: "/w/orbit/work?view=yours" },
	},
	args: { reader: "member", workspaces: [ORBIT] },
	tags: ["page"],
});

export const Member = meta.story({
	play: async ({ canvas }) => {
		const navigation = within(canvas.getByRole("navigation", { name: "Primary" }));
		await expect(navigation.getByRole("link", { name: "Work" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.queryByRole("contentinfo")).toBeNull();
		// Mentoring belongs to the workspace, so it stands below the workspace's name, before the other entries.
		const workspace = navigation.getByRole("button", { name: "Orbit Labs" });
		const entries = within(navigation.getByRole("list", { name: "Workspace" })).getAllByRole(
			"link",
		);
		await expect(entries.map((entry) => entry.textContent)).toStrictEqual([
			"Mentoring",
			"Work",
			"Practices",
			"People",
		]);
		await expect(precedes(workspace, navigation.getByRole("link", { name: "Mentoring" }))).toBe(
			true,
		);
	},
});

export const WorkspaceAdmin = meta.story({
	args: { reader: "admin", conversationUnread: true },
	play: async ({ canvas }) => {
		const admin = within(canvas.getByRole("list", { name: "Admin" })).getAllByRole("link");
		await expect(admin.map((entry) => entry.textContent)).toStrictEqual([
			"Overview",
			"Reviews",
			"Runs",
			"Workflows",
			"Integrations",
			"AI models",
			"Settings",
		]);
		await expect(canvas.getByRole("link", { name: "Mentoring, new answer" })).toBeVisible();
	},
});

/** The dot on the person's row says that something waits in the menu. */
export const InstanceAdminWithWaitingReports = meta.story({
	args: { reader: "admin", isAppAdmin: true, waitingReports: 3 },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Ada Lovelace 3 reports waiting" }),
		).toBeVisible();
	},
});

export const SeveralWorkspacesLongName = meta.story({
	args: {
		workspaces: [
			{ ...ORBIT, displayName: LONG_NAME },
			{
				...ORBIT,
				id: 2,
				workspaceSlug: "tidal",
				displayName: "Tidal Works",
				accountLogin: "tidal",
			},
			{
				...ORBIT,
				id: 3,
				workspaceSlug: "north",
				displayName: "North Star",
				accountLogin: "north-star",
				status: "SUSPENDED",
			},
		],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: LONG_NAME }));
		const menu = await screen.findByRole("menu");
		await expectSettledVisible(menu);
		await userEvent.click(within(menu).getByRole("menuitem", { name: /Tidal Works/u }));
		await waitFor(async () =>
			expect(canvas.getByRole("link", { name: "Mentoring" })).toHaveAttribute(
				"href",
				"/w/tidal/conversation",
			),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Tidal Works" }));
		await expectSettledVisible(await screen.findByRole("menu"));
	},
});

export const NoWorkspace = meta.story({
	args: { workspaces: [] },
	parameters: { router: { initialUrl: "/" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No workspace" })).toBeVisible();
		// Each conversation belongs to a workspace.
		await expect(canvas.queryByRole("link", { name: "Mentoring" })).toBeNull();
	},
});

export const WorkspacesLoading = meta.story({
	args: { workspaces: [], workspacesLoading: true },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading workspaces")).toHaveAttribute("class", "sr-only");
	},
});

/** An instance admin in a workspace that they are not a member of. */
export const AdministrationOfAnotherWorkspace = meta.story({
	args: {
		isAppAdmin: true,
		administrationWorkspace: {
			displayName: "Tidal Works",
			providerType: "GITHUB",
			workspaceSlug: "tidal",
		},
	},
	parameters: { router: { initialUrl: "/w/tidal/admin/members" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Tidal Works administration: back to instance workspaces" }),
		).toBeVisible();
	},
});

export const AdministrationNotLoaded = meta.story({
	args: {
		isAppAdmin: true,
		administrationWorkspace: {
			displayName: "Tidal Works",
			providerType: "GITHUB",
			workspaceSlug: "tidal",
		},
		administrationWorkspaceError: { error: { status: 503 }, onRetry: fn(), pending: false },
	},
	parameters: { router: { initialUrl: "/w/tidal/admin/members" } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.administrationWorkspaceError?.onRetry).toHaveBeenCalledOnce();
	},
});

/** Folded, the mark and every icon stay where they are in the open sidebar. */
export const Collapsed = meta.story({
	args: {
		reader: "admin",
		isAppAdmin: true,
		waitingReports: 3,
		conversationUnread: true,
		startsFolded: true,
	},
	play: async ({ canvas }) => {
		const place = () => canvas.getByRole("link", { name: "Work" }).querySelector("svg");
		const folded = place()?.getBoundingClientRect();
		await userEvent.click(canvas.getByRole("button", { name: "Toggle sidebar" }));
		await waitFor(async () => {
			const open = place()?.getBoundingClientRect();
			await expect([open?.x, open?.y]).toEqual([folded?.x, folded?.y]);
		});
		const toggle = canvas.getByRole("button", { name: "Toggle sidebar" });
		await userEvent.click(toggle);
		toggle.blur();
		await userEvent.unhover(toggle);
	},
});

/** The menu opens from the folded sidebar and still names each workspace. */
export const CollapsedWithWorkspacesOpen = meta.story({
	args: { startsFolded: true, reader: "admin" },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: ORBIT.displayName }));
		const menu = await screen.findByRole("menu");
		await expectSettledVisible(menu);
		// A name for screen readers only is one pixel wide.
		await expect(
			within(menu).getByText(ORBIT.displayName).getBoundingClientRect().width,
		).toBeGreaterThan(40);
	},
});

/** A press on the edge opens the folded sidebar, and folds the open one. */
export const EdgeOfTheSidebar = meta.story({
	args: { startsFolded: true },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Open the sidebar" }));
		await expect(canvas.getByRole("link", { name: "Hephaestus home" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Fold the sidebar" }));
		await expect(canvas.queryByRole("link", { name: "Hephaestus home" })).toBeNull();
	},
});

/** With the pointer or the keyboard on it, the mark becomes the button that opens the sidebar. */
export const CollapsedWithFocusOnTheMark = meta.story({
	args: { startsFolded: true },
	play: async ({ canvas }) => {
		await userEvent.tab();
		const toggle = canvas.getByRole("button", { name: "Toggle sidebar" });
		await expect(toggle).toHaveFocus();
		await expectSettledVisible(
			await screen.findByText(/^Toggle sidebar/u, { selector: '[data-slot="tooltip-content"]' }),
		);
	},
});

export const AccountMenuOpen = meta.story({
	args: { reader: "admin", isAppAdmin: true, waitingReports: 3 },
	play: async ({ canvas }) => {
		const menu = await openAccountMenu(canvas);
		await expect(
			menu.getByRole("menuitem", { name: "Instance administration 3 reports waiting" }),
		).toBeVisible();
		await expect(menu.getByRole("menuitem", { name: /^Send feedback/u })).toBeVisible();
		await expect(menu.queryByRole("menuitem", { name: "Imprint" })).toBeNull();
	},
});

export const HelpOpen = meta.story({
	args: { reader: "admin", getStarted: { done: 2, total: 4 } },
	play: async ({ canvas }) => {
		const menu = await openHelp(canvas);
		await expect(menu.getByRole("menuitem", { name: "Get started 2 of 4" })).toBeVisible();
		await expect(menu.getByRole("menuitem", { name: "Privacy" })).toHaveAttribute(
			"href",
			"/privacy",
		);
		await expect(menu.getByRole("menuitem", { name: "Imprint" })).toHaveAttribute(
			"href",
			"/imprint",
		);
		await expect(menu.getByRole("menuitem", { name: "About Hephaestus 0.74.0" })).toHaveAttribute(
			"href",
			"/about",
		);
	},
});

/** The first steps stay in the sidebar until they are done or put away. Help still has them. */
export const NewMember = meta.story({
	args: { getStarted: { done: 2, total: 4, next: "Choose how AI works for you" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("progressbar", { name: "Steps done" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Get started" })).toHaveAttribute(
			"href",
			"/w/orbit/onboarding#get-started",
		);
	},
});

export const NewMemberPutsTheStepsAway = meta.story({
	...NewMember.input,
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Hide Get started" }));
		await expect(canvas.queryByRole("progressbar", { name: "Steps done" })).toBeNull();
		const menu = await openHelp(canvas);
		await expect(menu.getByRole("menuitem", { name: "Get started 2 of 4" })).toBeVisible();
	},
});

async function openEnvironment(canvas: Canvas, name: string) {
	await userEvent.hover(canvas.getByRole("button", { name: `${name}, what runs here` }));
	const details = await screen.findByRole("dialog", { name: `What runs on ${name}` });
	await expectSettledVisible(details);
	return within(details);
}

/** A server that is not production says so beside the name of the app, on every page. */
export const Staging = meta.story({
	args: STAGING,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Staging, what runs here" })).toBeVisible();
	},
});

/** Hover, or a press on a touch screen, shows what runs there, since when, and leads to its source. */
export const StagingDetails = meta.story({
	args: STAGING,
	play: async ({ canvas }) => {
		const details = await openEnvironment(canvas, "Staging");
		await expect(
			details.getByRole("link", { name: /^0\.74\.0-rc\.2 Release notes/u }),
		).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/releases/tag/v0.74.0-rc.2",
		);
		await expect(details.getByRole("link", { name: /^cb544ad Changes/u })).toHaveAttribute(
			"href",
			`https://github.com/hephaestus-build/Hephaestus/commit/${COMMIT}`,
		);
		await expect(details.getByText(/^Started/u)).toBeVisible();
	},
});

/** An instance admin goes on to the releases that ran on the server before. */
export const StagingDetailsForAnInstanceAdmin = meta.story({
	args: { ...STAGING, reader: "admin", isAppAdmin: true },
	play: async ({ canvas }) => {
		const details = await openEnvironment(canvas, "Staging");
		await expect(details.getByRole("link", { name: /^Started .* Releases$/u })).toHaveAttribute(
			"href",
			"/admin",
		);
	},
});

/** A developer's own server names the branch of its checkout, to tell several worktrees apart. */
export const LocalDetails = meta.story({
	args: {
		environmentName: "Local",
		build: { version: "Development build", branch: "feat/app-shell", commit: COMMIT },
	},
	play: async ({ canvas }) => {
		const details = await openEnvironment(canvas, "Local");
		await expect(
			details.getByRole("link", { name: /^feat\/app-shell Pull request/u }),
		).toBeVisible();
		await expect(details.queryByRole("link", { name: /cb544ad/u })).toBeNull();
	},
});

/** An operator chooses the name, which can be longer than the room beside the name of the app. */
export const LongEnvironmentName = meta.story({
	args: { ...STAGING, environmentName: "Acceptance-test-of-the-winter-term" },
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("button", { name: /what runs here$/u });
		const search = canvas.getByRole("button", { name: "Search pages and actions" });
		await expect(badge.getBoundingClientRect().right).toBeLessThanOrEqual(
			search.getBoundingClientRect().left,
		);
		await openEnvironment(canvas, "Acceptance-test-of-the-winter-term");
	},
});

/** A build between two releases has no number, so its commit stands in its place. */
export const HelpBetweenReleases = meta.story({
	args: { ...STAGING, build: { version: COMMIT, commit: COMMIT } },
	play: async ({ canvas }) => {
		const menu = await openHelp(canvas);
		await expect(menu.getByRole("menuitem", { name: "About Hephaestus cb544ad" })).toBeVisible();
	},
});

export const OrganizationAdministration = meta.story({
	args: { reader: "member", isOrganizationAdmin: true },
	parameters: { router: { initialUrl: "/admin/users" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "People" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.getByRole("link", { name: "Settings" })).toHaveAttribute(
			"href",
			expect.stringContaining("/admin/login-providers"),
		);
		await expect(canvas.queryByRole("link", { name: "Overview" })).not.toBeInTheDocument();
		const menu = await openAccountMenu(canvas);
		await expect(menu.getByRole("menuitem", { name: "Organization administration" })).toBeVisible();
		await expect(
			menu.queryByRole("menuitem", { name: "Instance administration" }),
		).not.toBeInTheDocument();
	},
});
export const InstanceAdministration = meta.story({
	args: { reader: "admin", isAppAdmin: true, waitingReports: 3 },
	parameters: { router: { initialUrl: "/admin/feedback" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Product feedback, 3 reports waiting" }),
		).toHaveAttribute("aria-current", "page");
	},
});

/** Without the organization role, the audit log is a page of the instance: its entry stays current there. */
export const InstanceAuditLog = meta.story({
	args: { reader: "admin", isAppAdmin: true },
	parameters: { router: { initialUrl: "/admin/audit" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Settings" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.getByRole("link", { name: "Overview" })).toBeVisible();
	},
});

export const PhoneClosed = meta.story({
	args: {
		reader: "admin",
		isAppAdmin: true,
		waitingReports: 3,
	},
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const button = canvas
			.getByRole("button", { name: "3 reports waiting, Toggle sidebar" })
			.getBoundingClientRect();
		const title = canvas.getByRole("heading", { level: 1 }).getBoundingClientRect();
		// The button stands on the line of the title, before it.
		await expect(title.left).toBeGreaterThanOrEqual(button.right);
		await expect(
			Math.abs(title.top + title.height / 2 - (button.top + button.height / 2)),
		).toBeLessThanOrEqual(4);
		await expectNoPageOverflow();
	},
});

export const PhoneOpen = meta.story({
	args: {
		reader: "admin",
		isAppAdmin: true,
		waitingReports: 3,
		getStarted: { done: 2, total: 4, next: "Choose how AI works for you" },
	},
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const sheet = await openPhoneNavigation(canvas);
		await expect(sheet.getByRole("link", { name: "Work" })).toBeVisible();
		await expect(sheet.getByRole("button", { name: "Search pages and actions" })).toBeVisible();
	},
});

export const PhoneAccountMenuOpen = meta.story({
	args: { reader: "admin", isAppAdmin: true, waitingReports: 3, ...STAGING },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const menu = await openAccountMenu(await openPhoneNavigation(canvas));
		await expectWithinViewport(menu.getByRole("menuitem", { name: "Sign out" }));
	},
});

/** A touch screen has no hover: a press opens the same details. */
export const PhoneStagingDetails = meta.story({
	args: { ...STAGING, reader: "admin", isAppAdmin: true },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const navigation = await openPhoneNavigation(canvas);
		await userEvent.click(navigation.getByRole("button", { name: "Staging, what runs here" }));
		const details = await screen.findByRole("dialog", { name: "What runs on Staging" });
		await expectSettledVisible(details);
		await expectWithinViewport(details);
	},
});

export const PhoneOpenWithHelp = meta.story({
	args: { reader: "admin", isAppAdmin: true, waitingReports: 3 },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const menu = await openHelp(await openPhoneNavigation(canvas));
		await expectWithinViewport(menu.getByRole("menuitem", { name: "Accessibility" }));
		await userEvent.click(menu.getByRole("menuitem", { name: "Help, back to the menu" }));
		const help = menu.getByRole("menuitem", { name: "Help" });
		await expect(help).toHaveFocus();
		await userEvent.click(help);
	},
});

export const SignedOut = meta.story({
	args: { reader: "signed-out" },
	parameters: { router: { initialUrl: "/" } },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("contentinfo")).getByRole("link", { name: "Imprint" }),
		).toHaveAttribute("href", "/imprint");
	},
});

/** **Sign in** opens the window over the page. Enter continues with the first provider. */
export const SignIn = meta.story({
	args: { reader: "signed-out" },
	parameters: { router: { initialUrl: "/" } },
	play: async ({ canvas }) => {
		await userEvent.click(
			within(canvas.getByRole("banner")).getByRole("button", { name: "Sign in" }),
		);
		const dialog = await screen.findByRole("dialog", { name: "Sign in to Hephaestus" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByRole("button", { name: "Continue with GitHub" }),
		).toHaveFocus();
	},
});

export const SignedOutPhone = meta.story({
	args: { reader: "signed-out" },
	parameters: { router: { initialUrl: "/" } },
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});
