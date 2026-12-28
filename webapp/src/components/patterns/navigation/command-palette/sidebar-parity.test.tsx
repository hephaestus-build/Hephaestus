import { createRootRoute, createRouter } from "@tanstack/react-router";
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import Header from "@/components/patterns/navigation/Header";
import {
	AppSidebar,
	type SidebarContext,
} from "@/components/patterns/navigation/sidebar/AppSidebar";
import { SidebarProvider } from "@/components/ui/sidebar";
import { type Command, type CommandListInputs, commandList } from "@/lib/commands/command-list";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { signedInPageIds } from "@/test/confirm-sweep-routes";
import { renderWithRouter } from "@/test/router-harness";

import { type DataPage, dataPages, memberSearchPage } from "./palette-pages";

const workspace = workspaceListItem("acme", { displayName: "Acme" });
const initialPath = "/w/acme/people";

type Role = Pick<CommandListInputs, "isAdmin" | "isOwner" | "isAppAdmin" | "showConversation">;

/** The sidebar's links that are no page of their own: the way back from instance administration. */
const NOT_A_PAGE = new Set(["Back to app"]);

async function accountMenuPages(isAppAdmin: boolean) {
	const { unmount } = await renderWithRouter(
		<Header
			version="1.0.0"
			environmentName="test"
			isProduction
			session="signed-in"
			sessionRetryPending={false}
			workspaceSlug={workspace.workspaceSlug}
			name="Test developer"
			isAppAdmin={isAppAdmin}
			onLogin={vi.fn()}
			onLogout={vi.fn()}
			onRetrySession={vi.fn()}
		/>,
		initialPath,
	);
	await userEvent.click(screen.getByRole("button", { name: /^Account,/u }));
	const menu = within(await screen.findByRole("menu"));
	const pages = menu
		.getAllByRole("menuitem")
		.filter((item) => item instanceof HTMLAnchorElement)
		.map((link) => link.textContent);
	unmount();
	return pages;
}

/** The names of the sidebar's entries. */
async function sidebarEntries(
	context: SidebarContext,
	role: Role,
	practicesEnabled: boolean,
): Promise<string[]> {
	const active = { ...workspace, practicesEnabled };
	const { unmount } = await renderWithRouter(
		<SidebarProvider>
			<AppSidebar
				isAdmin={role.isAdmin}
				isOwner={role.isOwner}
				showConversation={role.showConversation}
				context={context}
				workspaces={[active]}
				activeWorkspace={active}
			/>
		</SidebarProvider>,
		initialPath,
	);
	const names = screen
		.getAllByRole("link")
		.map((link) => link.textContent)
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

const ROLES: [string, Role, boolean, SidebarContext[]][] = [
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

/** The two setup pages open from Practices, and the first page of the server is its Overview. */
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

/** The account's pages in Search. Your AI choice opens from Your settings and the conversation instead. */
function accountEntries(commands: Command[], isAppAdmin: boolean): string[] {
	return [
		...entriesIn(commands, ["Your account"]).filter((name) => name !== "Your AI choice"),
		...(isAppAdmin ? ["Instance administration"] : []),
	];
}

describe("the palette, the sidebar and the account menu", () => {
	it.each(ROLES)(
		"offer the same entries under the same names for %s",
		async (_, role, practicesEnabled, contexts) => {
			const commands = commandList({
				...role,
				workspaces: [workspace],
				activeWorkspace: { workspaceSlug: "acme", practicesEnabled, providerType: "GITHUB" },
				returnTo: initialPath,
			});
			expect(new Set(await sidebarEntries("main", role, practicesEnabled))).toStrictEqual(
				new Set(entriesIn(commands, SIDEBAR_GROUPS)),
			);
			for (const context of contexts.filter((each) => each === "admin")) {
				expect(new Set(await sidebarEntries(context, role, practicesEnabled))).toStrictEqual(
					new Set(entriesIn(commands, ["Instance administration"])),
				);
			}
			await expect(accountMenuPages(role.isAppAdmin)).resolves.toStrictEqual(
				accountEntries(commands, role.isAppAdmin),
			);
		},
	);
});

/** The signed-in pages that no entry leads to, each with what opens it. */
const OPENED_ELSEWHERE = new Set([
	// A posted link, an invitation, or a program that asks for access.
	"/integrations",
	"/join/$workspaceSlug/confirm",
	"/mcp/authorize",
	"/pair",
	"/verify-passkey",
	"/w/$workspaceSlug/feedback/$itemId",
	// Team cards and links open a team's page from People and Work.
	"/w/$workspaceSlug/teams/$teamId",
	// The workspace switcher.
	"/workspaces/new",
	"/workspaces/new/github",
	"/workspaces/new/gitlab",
	// Get started, Your settings, and the conversation.
	"/w/$workspaceSlug/example",
	"/w/$workspaceSlug/onboarding",
	// The team's own invitation, or a bookmark.
	"/w/$workspaceSlug/admin/team-projects",
	"/w/$workspaceSlug/team-projects/$teamProjectId",
	"/w/$workspaceSlug/team-projects/$teamProjectId/reviews",
	"/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId",
	"/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/coverage",
	"/w/$workspaceSlug/team-projects/$teamProjectId/versions/$versionId",
	// It opens the settings.
	"/w/$workspaceSlug/admin",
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
		activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true, providerType: "GITHUB" },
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
	repositories: ["acme/api"],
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
				activeWorkspace: { workspaceSlug: "acme", practicesEnabled, providerType: "GITHUB" },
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
		// The directory is open to all members. The admin search opens it with the requested text.
		expect(offered.has(pathOf(memberSearchPage("acme", "ada")))).toBe(true);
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
