import {
	createMemoryHistory,
	createRootRoute,
	createRoute,
	createRouter,
	RouterProvider,
} from "@tanstack/react-router";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import { AppSidebar, type SidebarContext } from "@/components/layout/sidebar/AppSidebar";
import { SidebarProvider } from "@/components/ui/sidebar";
import { type Command, type CommandListInputs, commandList } from "@/lib/commands/command-list";
import { ROUTER_SEARCH } from "@/lib/router-search";

import { type DataPage, dataPages, memberSearchPage } from "./palette-pages";

const workspace = {
	id: 1,
	workspaceSlug: "acme",
	workspaceAddress: "https://hephaestus.build/w/acme",
	accountLogin: "acme",
	displayName: "Acme",
	createdAt: new Date("2026-01-01T00:00:00Z"),
	providerType: "GITHUB",
	status: "ACTIVE",
	publishesPublicActivity: false,
	onlyOwner: false,
	linkHosts: [] as string[],
} as const;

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

/** Each page that the sidebar links to, as "name path", with every section unfolded. */
async function sidebarPages(
	context: SidebarContext,
	role: Role,
	practicesEnabled: boolean,
	integrationKinds: readonly ("GITHUB" | "SLACK")[] = [],
): Promise<string[]> {
	const active = { ...workspace, practicesEnabled };
	const root = createRootRoute({
		component: () => (
			<SidebarProvider>
				<AppSidebar
					{...role}
					integrationKinds={integrationKinds}
					context={context}
					workspaces={[active]}
					activeWorkspace={active}
				/>
			</SidebarProvider>
		),
	});
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree: root.addChildren([
			createRoute({ getParentRoute: () => root, path: "$", component: () => null }),
		]),
		history: createMemoryHistory({ initialEntries: ["/w/acme/teams"] }),
	});
	render(<RouterProvider router={router} />);
	await screen.findAllByRole("link");
	for (const section of screen
		.queryAllByRole("list", { name: "Administration" })
		.flatMap((list) => within(list).queryAllByRole("button", { expanded: false }))) {
		fireEvent.click(section);
	}
	const pages = screen
		.getAllByRole<HTMLAnchorElement>("link")
		.filter((link) => !NOT_A_PAGE.has(link.textContent))
		.map((link) => `${link.textContent} ${link.pathname}`)
		.map((page) => OVERVIEWS[page] ?? page);
	cleanup();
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

/**
 * The palette offers the pages that the sidebar offers for the same role, under the same names. The
 * command list spells the names itself, because `src/lib` must not import the view layer; this test
 * keeps the two spellings one.
 */
describe("the palette and the sidebar", () => {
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
				returnTo: "/w/acme/teams",
			});
			expect(palettePages(commands).sort()).toStrictEqual([...sidebar].sort());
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
