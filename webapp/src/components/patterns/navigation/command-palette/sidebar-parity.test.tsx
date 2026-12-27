import { createRootRoute, createRouter } from "@tanstack/react-router";
import { fireEvent, screen, within } from "@testing-library/react";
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
import { renderWithRouter } from "@/test/router-harness";

import { type DataPage, dataPages, memberSearchPage } from "./palette-pages";

const workspace = workspaceListItem("acme", { displayName: "Acme" });
const initialPath = "/w/acme/teams";

type Role = Pick<CommandListInputs, "isAdmin" | "isOwner" | "isAppAdmin" | "showConversation">;

/** The sidebar's links that are no page of their own: the way back from instance administration. */
const NOT_A_PAGE = new Set(["Back to app"]);

/**
 * A section's first entry is "Overview" in the sidebar, where the section heading names it. The
 * palette lists it without the heading, so it takes the section's name.
 */
const OVERVIEWS: Record<string, string> = {
	"Overview /admin": "Instance administration /admin",
	"Overview /w/acme/admin/integrations": "Integrations /w/acme/admin/integrations",
};

function pageOf(link: HTMLAnchorElement) {
	return `${link.textContent} ${link.pathname}`;
}

async function accountMenuPages() {
	const { unmount } = await renderWithRouter(
		<Header
			version="1.0.0"
			environmentName="test"
			isProduction
			session="signed-in"
			sessionRetryPending={false}
			workspaceSlug={workspace.workspaceSlug}
			name="Test developer"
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
		.map(pageOf);
	unmount();
	return pages;
}

/** Each page that the sidebar links to, as "name path", with every section unfolded. */
async function sidebarPages(
	context: SidebarContext,
	role: Role,
	practicesEnabled: boolean,
	integrationKinds: readonly ("GITHUB" | "SLACK")[] = [],
): Promise<string[]> {
	const active = { ...workspace, practicesEnabled };
	const { unmount } = await renderWithRouter(
		<SidebarProvider>
			<AppSidebar
				{...role}
				integrationKinds={integrationKinds}
				context={context}
				workspaces={[active]}
				activeWorkspace={active}
			/>
		</SidebarProvider>,
		initialPath,
	);
	for (const section of screen
		.queryAllByRole("list", { name: "Administration" })
		.flatMap((list) => within(list).queryAllByRole("button", { expanded: false }))) {
		fireEvent.click(section);
	}
	const pages = screen
		.getAllByRole<HTMLAnchorElement>("link")
		.filter((link) => !NOT_A_PAGE.has(link.textContent))
		.map(pageOf)
		.map((page) => OVERVIEWS[page] ?? page);
	unmount();
	return pages;
}

const pathRouter = createRouter({ ...ROUTER_SEARCH, routeTree: createRootRoute() });

type PageCommand = Extract<Command, { kind: "page" }>;

const isPage = (command: Command): command is PageCommand => command.kind === "page";

/** Whether a page command opens a form over its page, by its `detail` search, such as Create practice. */
function opensAForm({ link }: PageCommand): boolean {
	return typeof link.search === "object" && "detail" in link.search;
}

/** Each page that the palette offers, as "name path". A form over a page is no page of its own. */
function palettePages(commands: Command[]): string[] {
	return commands
		.filter(isPage)
		.filter((command) => !opensAForm(command))
		.map((command) => `${command.label} ${pathRouter.buildLocation(command.link).pathname}`);
}

/** The path of each page that a palette form opens over. */
function formPaths(commands: Command[]): string[] {
	return commands
		.filter(isPage)
		.filter(opensAForm)
		.map((command) => pathRouter.buildLocation(command.link).pathname);
}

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

describe("the palette and the links in the sidebar and account menu", () => {
	it.each(ROLES)(
		"offer the same pages under the same names for %s",
		async (_, role, practicesEnabled, contexts) => {
			const sidebar = new Set<string>();
			for (const context of contexts) {
				for (const page of await sidebarPages(context, role, practicesEnabled)) {
					sidebar.add(page);
				}
			}
			const commands = commandList({
				...role,
				workspaces: [workspace],
				activeWorkspace: { workspaceSlug: "acme", practicesEnabled },
				returnTo: initialPath,
			});
			const navigation = new Set([...sidebar, ...(await accountMenuPages())]);
			expect(palettePages(commands).sort()).toStrictEqual([...navigation].sort());
			// A form, such as Create practice, opens over a page that the sidebar lists.
			const sidebarPaths = [...sidebar].map((page) => page.slice(page.lastIndexOf(" ") + 1));
			expect(sidebarPaths).toStrictEqual(expect.arrayContaining(formPaths(commands)));
		},
	);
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
 * The pages that workspace data names open only pages that the sidebar offers for the same role. A
 * member gets none of the administration's, whatever data reaches the palette.
 */
describe("the palette's pages from data and the sidebar", () => {
	it.each(ROLES)(
		"open only the sidebar's pages for %s",
		async (_, role, practicesEnabled, contexts) => {
			const sidebar = new Set<string>();
			for (const context of contexts) {
				for (const page of await sidebarPages(context, role, practicesEnabled, ["GITHUB"])) {
					sidebar.add(page.slice(page.lastIndexOf(" ") + 1));
				}
			}
			const named = dataPages({
				...DATA,
				workspaceSlug: "acme",
				isAdmin: role.isAdmin,
				practicesEnabled,
			});
			for (const page of named) {
				expect(sidebar, page.id).toContain(pathOf(page));
			}
			expect(named.some((page) => page.group === "Practices")).toBe(practicesEnabled);
			expect(named.some((page) => page.group !== "Practices")).toBe(role.isAdmin);
			// The container offers the members search to an admin only; the sidebar decides it the same way.
			expect(sidebar.has(pathOf(memberSearchPage("acme", "ada")))).toBe(role.isAdmin);
		},
	);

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
