import { QueryClientProvider } from "@tanstack/react-query";
import {
	createMemoryHistory,
	createRootRoute,
	createRoute,
	createRouter,
	Outlet,
	RouterProvider,
	useLocation,
} from "@tanstack/react-router";
import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { testQueryClient } from "@/test/router-harness";

import { listWorkspacesOptions } from "@/api/@tanstack/react-query.gen";
import { AccountMenu } from "@/components/patterns/navigation/shell/AccountMenu";
import { AppSidebar } from "@/components/patterns/navigation/sidebar/AppSidebar";
import { AreaNavigation } from "@/components/patterns/navigation/sidebar/AreaNavigation";
import { instanceGroups } from "@/components/patterns/navigation/sidebar/instance-area";
import { SidebarProvider } from "@/components/ui/sidebar";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { Route as rootDefinition } from "@/routes/__root";
import { Route as adminDefinition } from "@/routes/_authenticated/admin";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";

vi.mock("@/runtime/auth/AuthContext", () => ({
	useAuth: () => ({ isAuthenticated: true, isLoading: false }),
}));
vi.mock("@/hooks/use-mobile", () => ({ useIsMobile: () => false }));

function Chrome() {
	const active = useActiveWorkspaceSlug();
	const { pathname } = useLocation();
	return (
		<SidebarProvider>
			<AppSidebar
				brand={{ home: { to: "/" }, search: { onOpen: vi.fn() } }}
				account={
					<AccountMenu
						name="Test developer"
						isAppAdmin
						workspaceSlug={active.chromeWorkspaceSlug}
						help={{ isAdmin: true, onShowKeyboardShortcuts: vi.fn() }}
						running={{ build: { version: "1.0.0" } }}
						onSendFeedback={vi.fn()}
						onSignOut={vi.fn()}
					/>
				}
				area={
					pathname.startsWith("/admin") ? (
						<AreaNavigation
							filterLabel="Filter instance administration"
							groups={instanceGroups(active.chromeWorkspaceSlug, 0, () => undefined)}
						/>
					) : undefined
				}
				isAdmin={false}
				showConversation
				workspaces={active.workspaces}
				activeWorkspace={active.chromeWorkspace}
			/>
			<output aria-label="Workspaces">
				{[active.workspaceSlug, active.chromeWorkspaceSlug, active.providerType]
					.map(String)
					.join("|")}
			</output>
			<Outlet />
		</SidebarProvider>
	);
}

function renderNavigation(initialEntry = "/w/beta/conversation") {
	const queryClient = testQueryClient({ staleTime: QUERY_STALE_TIME_MS });
	queryClient.setQueryData(listWorkspacesOptions().queryKey, [
		workspaceListItem("alpha"),
		workspaceListItem("beta", { providerType: "GITLAB" }),
	]);
	const root = createRootRoute({
		component: Chrome,
		validateSearch: rootDefinition.options.validateSearch,
	});
	const workspace = createRoute({
		getParentRoute: () => root,
		path: "w/$workspaceSlug/conversation",
		component: () => null,
	});
	const workspaceHome = createRoute({
		getParentRoute: () => root,
		path: "w/$workspaceSlug",
		component: () => <h1>Workspace home</h1>,
	});
	const admin = createRoute({
		getParentRoute: () => root,
		path: "admin",
		component: Outlet,
		search: adminDefinition.options.search,
	});
	const adminIndex = createRoute({
		getParentRoute: () => admin,
		path: "/",
		component: () => <h1>Instance administration page</h1>,
	});
	const adminSettings = createRoute({
		getParentRoute: () => admin,
		path: "settings",
		component: () => <h1>Instance settings page</h1>,
	});
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree: root.addChildren([
			workspace,
			workspaceHome,
			admin.addChildren([adminIndex, adminSettings]),
		]),
		history: createMemoryHistory({ initialEntries: [initialEntry] }),
	});
	const view = render(
		<QueryClientProvider client={queryClient}>
			<RouterProvider router={router} />
		</QueryClientProvider>,
	);
	return { router, ...view };
}

async function openInstanceAdministration(user: ReturnType<typeof userEvent.setup>) {
	await user.click(screen.getByRole("button", { name: "Test developer" }));
	await user.click(await screen.findByRole("menuitem", { name: "Instance administration" }));
	await screen.findByRole("heading", { name: "Instance administration page" });
}

const adminContext = async () =>
	waitFor(() =>
		expect(screen.getByRole("status", { name: "Workspaces" }).textContent).toBe(
			"undefined|beta|GITLAB",
		),
	);

describe("workspace context on global routes", () => {
	it("preserves the selected workspace through admin subnavigation, history and a URL reload", async () => {
		const user = userEvent.setup();
		const view = renderNavigation();
		await screen.findByText("beta|beta|GITLAB");
		await openInstanceAdministration(user);
		await user.click(screen.getByRole("link", { name: "Settings" }));
		await screen.findByRole("heading", { name: "Instance settings page" });
		expect(view.router.state.location.search).toMatchObject({ chromeWorkspace: "beta" });
		await act(async () => {
			view.router.history.back();
		});
		await screen.findByRole("heading", { name: "Instance administration page" });
		await act(async () => {
			view.router.history.forward();
		});
		await screen.findByRole("heading", { name: "Instance settings page" });
		const { href } = view.router.state.location;
		view.unmount();
		renderNavigation(href);
		await adminContext();
		expect(screen.getByRole("link", { name: "Back to app" }).getAttribute("href")).toBe("/w/beta");
	});

	it("returns from actual instance administration to the selected workspace", async () => {
		const user = userEvent.setup();
		const { router } = renderNavigation();
		await screen.findByText("beta|beta|GITLAB");
		await openInstanceAdministration(user);
		const back = screen.getByRole("link", { name: "Back to app" });
		expect(back.getAttribute("href")).toBe("/w/beta");
		await user.click(back);
		await screen.findByRole("heading", { name: "Workspace home" });
		expect(router.state.location.pathname).toBe("/w/beta");
		await screen.findByText("beta|beta|GITLAB");
	});

	it("keeps the normal app fallback when global context names no eligible membership", async () => {
		renderNavigation("/admin?chromeWorkspace=missing");
		await screen.findByRole("heading", { name: "Instance administration page" });
		expect(screen.getByRole("link", { name: "Back to app" }).getAttribute("href")).toBe("/");
	});
});
