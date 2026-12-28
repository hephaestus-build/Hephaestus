import {
	createMemoryHistory,
	createRootRoute,
	createRoute,
	createRouter,
	RouterProvider,
} from "@tanstack/react-router";
import { render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import { SidebarProvider } from "@/components/ui/sidebar";
import { instanceEntries, workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { memberEntries } from "@/lib/commands/member-pages";
import type { NavigationEntry } from "@/lib/commands/navigation-entry";
import { ROUTER_SEARCH } from "@/lib/router-search";

import { NavEntries } from "./NavEntries";

vi.mock("@/hooks/use-mobile", () => ({ useIsMobile: () => false }));

type Destination = readonly [path: string, entry: string];

const PLAN = "6f1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e6f";

const WORKSPACE_DESTINATIONS: Destination[] = [
	["/w/acme/conversation?thread=11111111-1111-4111-8111-111111111111", "Ask Hephaestus"],
	["/w/acme/work", "Work"],
	["/w/acme/work?view=workspace", "Work"],
	["/w/acme/practices?view=yours&detail=observation", "Practices"],
	["/w/acme/people", "People"],
	["/w/acme/admin/members", "People"],
	// "teams" and "team-projects" share a prefix, so each must light up only its own entry.
	["/w/acme/admin/teams", "People"],
	["/w/acme/admin/team-projects", "Team projects"],
	["/w/acme/admin/practices", "Practices"],
	["/w/acme/admin/practices/releases", "Practices"],
	// These lie below Practice setup or differ from each other by one character.
	["/w/acme/admin/practices/review", "Reviews"],
	["/w/acme/admin/practices/reviews", "Reviews"],
	["/w/acme/admin/practices/reviews/overview", "Reviews"],
	["/w/acme/admin/practices/reviews/results", "Reviews"],
	["/w/acme/admin/practices/reviews/problems", "Reviews"],
	[`/w/acme/admin/practices/reviews/${PLAN}/report`, "Reviews"],
	["/w/acme/admin/practices/reviews/feedback", "Mentoring"],
	["/w/acme/admin/mentoring-plans", "Mentoring"],
	[`/w/acme/admin/mentoring-plans/${PLAN}`, "Mentoring"],
	["/w/acme/admin/integrations", "Integrations"],
	["/w/acme/admin/integrations/scm", "Integrations"],
	["/w/acme/admin/integrations/failed-events", "Integrations"],
	["/w/acme/admin/models", "AI models"],
	["/w/acme/admin/usage", "AI models"],
	["/w/acme/admin/settings", "Settings"],
	["/w/acme/admin/onboarding", "Settings"],
	["/w/acme/admin/audit", "Settings"],
];

const INSTANCE_DESTINATIONS: Destination[] = [
	["/admin", "Overview"],
	["/admin/workspaces", "Workspaces"],
	["/admin/github-installations", "Workspaces"],
	["/admin/failed-events", "Workspaces"],
	["/admin/users", "People"],
	["/admin/person-data", "People"],
	["/admin/catalog", "Practice catalog"],
	["/admin/models", "AI models"],
	["/admin/usage", "AI models"],
	["/admin/feedback", "Product feedback"],
	["/admin/settings", "Settings"],
	["/admin/login-providers", "Settings"],
	["/admin/audit", "Settings"],
	["/admin/provider-resource-cleanup", "Settings"],
	["/admin/research", "Research"],
];

const WORKSPACE_ENTRIES = [
	...memberEntries({
		workspaceSlug: "acme",
		practicesEnabled: true,
		showConversation: true,
		isAdmin: true,
	}),
	...workspaceAdminEntries({ workspaceSlug: "acme", isOwner: true }),
];

function renderEntries(entries: readonly NavigationEntry[], address: string) {
	const root = createRootRoute({
		component: () => (
			<SidebarProvider>
				<NavEntries label="Entries" entries={entries} />
			</SidebarProvider>
		),
	});
	const [path = address] = address.split("?");
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree: root.addChildren([
			createRoute({ getParentRoute: () => root, path, component: () => null }),
		]),
		history: createMemoryHistory({ initialEntries: [address] }),
	});
	render(<RouterProvider router={router} />);
}

describe("NavEntries", () => {
	it.each([
		...WORKSPACE_DESTINATIONS.map(([path, entry]) => ({ path, entry, entries: WORKSPACE_ENTRIES })),
		...INSTANCE_DESTINATIONS.map(([path, entry]) => ({ path, entry, entries: instanceEntries() })),
	])("marks only $entry as current on $path", async ({ path, entry, entries }) => {
		renderEntries(entries, path);
		await screen.findByRole("list", { name: "Entries" });
		await waitFor(() =>
			expect(
				screen.queryAllByRole("link", { current: "page" }).map((link) => link.textContent),
			).toStrictEqual([entry]),
		);
	});
});
