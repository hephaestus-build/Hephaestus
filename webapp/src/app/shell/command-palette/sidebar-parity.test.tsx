import { createRootRoute, createRouter } from "@tanstack/react-router";
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import {
	type Command,
	type CommandListInputs,
	commandList,
} from "@/app/shell/commands/command-list";
import { AccountMenu } from "@/app/shell/layout/AccountMenu";
import { AppSidebar } from "@/app/shell/sidebar/AppSidebar";
import { InstanceNavigation } from "@/app/shell/sidebar/InstanceNavigation";
import { SidebarProvider } from "@/components/ui/sidebar";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { signedInPageIds } from "@/test/confirm-sweep-routes";
import { renderWithRouter } from "@/test/router-harness";

import { type DataPage, dataPages, memberSearchPage } from "./palette-pages";

const workspace = workspaceListItem("acme", { displayName: "Acme" });
const initialPath = "/w/acme/people";

type Role = Pick<CommandListInputs, "isAdmin" | "isOwner" | "isAppAdmin" | "showConversation">;

/** The sidebar's links that are no page of their own: the name leads home, and administration has a way back. */
const NOT_A_PAGE = new Set(["Hephaestus home", "Instance administration: back to app"]);

async function accountMenuPages(isAppAdmin: boolean) {
	const { unmount } = await renderWithRouter(
		<SidebarProvider>
			<AccountMenu
				workspaceSlug={workspace.workspaceSlug}
				name="Test developer"
				isAppAdmin={isAppAdmin}
				help={{ isAdmin: true, build: { version: "1.0.0" }, onShowKeyboardShortcuts: vi.fn() }}
				onSignOut={vi.fn()}
			/>
		</SidebarProvider>,
		initialPath,
	);
	await userEvent.click(screen.getByRole("button", { name: "Test developer" }));
	const menu = within(await screen.findByRole("menu"));
	const pages = menu
		.getAllByRole("menuitem")
		.filter((item) => item instanceof HTMLAnchorElement && item.target !== "_blank")
		.map((link) => link.textContent);
	unmount();
	return pages;
}

/** The names of the sidebar's entries. */
async function sidebarEntries(
	context: "main" | "admin",
	role: Role,
	practicesEnabled: boolean,
): Promise<string[]> {
	const active = { ...workspace, practicesEnabled };
	const { unmount } = await renderWithRouter(
		<SidebarProvider>
			<AppSidebar
				brand={{ home: { to: "/" }, search: { onOpen: vi.fn() } }}
				account={null}
				area={
					context === "admin" ? (
						<InstanceNavigation isOrganizationAdmin={false} workspaceSlug="acme" />
					) : undefined
				}
				isAdmin={role.isAdmin}
				isOwner={role.isOwner}
				showConversation={role.showConversation}
				workspaces={[active]}
				activeWorkspace={active}
			/>
		</SidebarProvider>,
		initialPath,
	);
	const names = screen
		.getAllByRole("link")
		.map((link) => link.getAttribute("aria-label") ?? link.textContent)
		.filter((name) => !NOT_A_PAGE.has(name));
	unmount();
	return names;
}

const pathRouter = createRouter({ ...ROUTER_SEARCH, routeTree: createRootRoute() });

type PageCommand = Extract<Command, { kind: "page" }>;

const isPage = (command: Command): command is PageCommand => command.kind === "page";

/** The path of the page that a data page opens; its search names the record. */
function pathOf(page: DataPage): string {
	return pathRouter.buildLocation(page.link).pathname;
}

const ROLES: [string, Role, boolean, ("main" | "admin")[]][] = [
	[
		"a member",
		{ isAdmin: false, isOwner: false, isAppAdmin: false, showConversation: true },
		true,
		["main"],
	],
	[
		"an admin",
		{ isAdmin: true, isOwner: false, isAppAdmin: false, showConversation: true },
		true,
		["main"],
	],
	[
		"an owner and instance admin",
		{ isAdmin: true, isOwner: true, isAppAdmin: true, showConversation: true },
		true,
		["main", "admin"],
	],
	[
		"a member with practices off",
		{ isAdmin: false, isOwner: false, isAppAdmin: false, showConversation: false },
		false,
		["main"],
	],
];

const SIDEBAR_GROUPS: readonly Command["group"][] = ["Workspace", "Admin"];

/** The setup pages open from Practices, and the first page of the server is its Overview. */
const ENTRY_OF: Partial<Record<string, string>> = {
	"Practice setup": "Practices",
	"Create practice": "Practices",
	"Instance administration": "Overview",
};

/** The names of the entries that the palette's pages of these groups belong to. */
function entriesIn(commands: Command[], groups: readonly Command["group"][]): string[] {
	return commands
		.filter(isPage)
		.filter((command) => groups.includes(command.group))
		.map(({ label }) => ENTRY_OF[label] ?? label.split(": ")[0] ?? label);
}

describe("the palette, the sidebar and the account menu", () => {
	it.each(ROLES)(
		"offer the same entries under the same names for %s",
		async (_, role, practicesEnabled, contexts) => {
			const commands = commandList({
				...role,
				workspaces: [workspace],
				activeWorkspace: { workspaceSlug: "acme", practicesEnabled },
			});
			expect(new Set(await sidebarEntries("main", role, practicesEnabled))).toStrictEqual(
				new Set(entriesIn(commands, SIDEBAR_GROUPS)),
			);
			for (const context of contexts.filter((each) => each === "admin")) {
				expect(new Set(await sidebarEntries(context, role, practicesEnabled))).toStrictEqual(
					new Set(entriesIn(commands, ["Instance administration"])),
				);
			}
			const offered = new Set(commands.filter(isPage).map(({ label }) => label));
			for (const page of await accountMenuPages(role.isAppAdmin)) {
				expect(offered).toContain(page);
			}
		},
	);
});

/** The signed-in pages that no entry leads to, each with what opens it. */
const OPENED_ELSEWHERE = new Set([
	// A posted link, an invitation, or a program that asks for access.
	// Figma returns here after the member authorizes access.
	"/figma/access",
	"/integrations",
	"/join/$workspaceSlug/confirm",
	"/mcp/authorize",
	"/pair",
	"/verify-passkey",
	"/w/$workspaceSlug/feedback/$itemId",
	// The review history of a piece of work.
	"/w/$workspaceSlug/reviews/$reviewId",
	// The workspace switcher. The address of a workspace opens Practices or Work.
	"/w/$workspaceSlug",
	"/workspaces/new",
	// The steps after a workspace is created.
	"/w/$workspaceSlug/admin/setup",
	// An earlier address, which leads to Work.
	"/w/$workspaceSlug/activity",
	// The setup of a new member opens by itself on the first visit.
	"/w/$workspaceSlug/onboarding",
	// It opens the settings.
	"/w/$workspaceSlug/admin",
	// The settings on their own, from a link. The entry opens them over the page.
	"/settings",
	"/settings/$section",
	// Not in the navigation yet. An admin opens these by their address until the new Learning replaces the practice pages.
	"/w/$workspaceSlug/admin/learning",
	"/w/$workspaceSlug/admin/learning/catalog",
	"/w/$workspaceSlug/admin/learning/releases",
	"/w/$workspaceSlug/admin/learning/entries/$key",
]);

/** The addresses of the pages that no command opens, nor a page above them. */
function unreachedPages(commands: Command[]): string[] {
	const pages = commands
		.filter(isPage)
		.flatMap(({ link }) => (link.to === undefined ? [] : [link.to]));
	return (
		signedInPageIds()
			// A route id also names the layouts around the page, and marks a page outside its parent with "_".
			.map((id) => id.replace("/_authenticated", "").replaceAll("_/", "/").replace(/\/$/u, ""))
			.filter((path) => !OPENED_ELSEWHERE.has(path))
			.filter((path) => !pages.some((page) => path === page || path.startsWith(`${page}/`)))
	);
}

it("reaches every signed-in page from an entry, the account menu, or a named place", () => {
	const commands = commandList({
		isAdmin: true,
		isOwner: true,
		isAppAdmin: true,
		showConversation: true,
		workspaces: [workspace],
		activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	});
	expect(unreachedPages(commands)).toStrictEqual([]);
});

/** Every kind of record that the palette can name, with the destinations the route supplies. */
const DATA = {
	practices: [
		{
			name: "Clear pull request descriptions",
			level: { kind: "practice", id: "clear-descriptions" },
		},
	],
	practiceSettings: [
		{
			name: "Clear descriptions",
			level: { kind: "practice-edit", id: "clear-descriptions" },
		},
	],
} as const;

/**
 * The pages that workspace data names open only pages that the same role has. A
 * member gets none of the administration's, whatever data reaches the palette.
 */
describe("the palette's pages from data", () => {
	it.each(ROLES)("open only the pages that the person has for %s", (_, role, practicesEnabled) => {
		const offered = new Set(
			commandList({
				...role,
				workspaces: [workspace],
				activeWorkspace: { workspaceSlug: "acme", practicesEnabled },
			})
				.filter(isPage)
				.map(({ link }) => pathRouter.buildLocation(link).pathname),
		);
		const named = dataPages({
			...DATA,
			workspaceSlug: "acme",
			isAdmin: role.isAdmin,
			practicesEnabled,
		});
		for (const page of named) {
			expect(
				[...offered].some((path) => pathOf(page).startsWith(path)),
				page.id,
			).toBe(true);
		}
		expect(named.some((page) => page.group === "Practices")).toBe(practicesEnabled);
		expect(named.some((page) => page.group !== "Practices")).toBe(role.isAdmin);
		// The container offers the members search to an admin only; the list decides it the same way.
		expect(offered.has(pathOf(memberSearchPage("acme", "ada")))).toBe(role.isAdmin);
	});

	it("give a member no administration page even with an admin's data", () => {
		const named = dataPages({
			...DATA,
			workspaceSlug: "acme",
			isAdmin: false,
			practicesEnabled: true,
		});
		expect(named.map((page) => page.group)).toStrictEqual(["Practices"]);
	});
});
