import {
	createMemoryHistory,
	createRootRoute,
	createRoute,
	createRouter,
	RouterProvider,
} from "@tanstack/react-router";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { WorkspaceListItem } from "@/api/types.gen";

import { AccountMenu } from "@/components/patterns/navigation/shell/AccountMenu";
import { PhoneNavigationButton } from "@/components/patterns/navigation/shell/PhoneNavigationButton";
import { SidebarProvider } from "@/components/ui/sidebar";
import { ROUTER_SEARCH } from "@/lib/router-search";

import { AppSidebar } from "./AppSidebar";

vi.mock("@/hooks/use-mobile", () => ({ useIsMobile: () => true }));

const workspace = {
	id: 1,
	workspaceSlug: "acme",
	workspaceAddress: "https://hephaestus.build/w/acme",
	accountLogin: "acme",
	displayName: "Acme",
	createdAt: new Date("2026-01-01T00:00:00Z"),
	sites: [],
	workSources: [],
	activitySources: [],
	status: "ACTIVE",
	practicesEnabled: false,
	publishesPublicActivity: false,
	onlyOwner: false,
	linkHosts: [] as string[],
} satisfies WorkspaceListItem;

function renderMobileSidebar(onOpenSearch = vi.fn()) {
	const rootRoute = createRootRoute({
		component: () => (
			<SidebarProvider>
				<PhoneNavigationButton />
				<AppSidebar
					brand={{ home: { to: "/" }, search: { onOpen: onOpenSearch } }}
					account={
						<AccountMenu
							name="Test developer"
							help={{
								isAdmin: false,
								build: { version: "1.0.0" },
								onShowKeyboardShortcuts: vi.fn(),
							}}
							onSendFeedback={vi.fn()}
							onSignOut={vi.fn()}
						/>
					}
					isAdmin={false}
					showConversation
					workspaces={[workspace]}
					activeWorkspace={workspace}
				/>
			</SidebarProvider>
		),
	});
	const workRoute = createRoute({
		getParentRoute: () => rootRoute,
		path: "w/$workspaceSlug/work",
		component: () => null,
	});
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree: rootRoute.addChildren([workRoute]),
		history: createMemoryHistory({ initialEntries: ["/w/acme/work"] }),
	});

	render(<RouterProvider router={router} />);
}

describe("AppSidebar on mobile", () => {
	it("names the list and returns focus to the opener after Escape", async () => {
		renderMobileSidebar();
		const opener = await screen.findByRole("button", { name: "Toggle sidebar" });
		opener.focus();
		fireEvent.click(opener);
		const dialog = await screen.findByRole("dialog", { name: "Navigation" });
		expect(within(dialog).getByRole("list", { name: "Workspace" })).not.toBeNull();
		fireEvent.keyDown(dialog, { key: "Escape" });
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await waitFor(() => expect(document.activeElement).toBe(opener));
	});
	it("closes when the current destination is selected", async () => {
		renderMobileSidebar();
		fireEvent.click(await screen.findByRole("button", { name: "Toggle sidebar" }));

		const work = await screen.findByRole("link", { name: "Work" });
		fireEvent.click(work);

		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	});

	it("closes when search opens, so the page that search finds is not behind it", async () => {
		const onOpenSearch = vi.fn();
		renderMobileSidebar(onOpenSearch);
		fireEvent.click(await screen.findByRole("button", { name: "Toggle sidebar" }));
		fireEvent.click(await screen.findByRole("button", { name: "Search pages and actions" }));

		expect(onOpenSearch).toHaveBeenCalledOnce();
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	});
});
