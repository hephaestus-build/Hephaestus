import {
	createMemoryHistory,
	createRootRoute,
	createRoute,
	createRouter,
	RouterProvider,
} from "@tanstack/react-router";
import { render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import {
	organizationEntries,
	instanceEntries,
	workspaceAdminEntries,
} from "@/app/shell/commands/admin-pages";
import { memberEntries } from "@/app/shell/commands/member-pages";
import { SidebarProvider } from "@/components/ui/sidebar";
import type { NavigationEntry } from "@/domain/navigation/navigation-entry";
import { ROUTER_SEARCH } from "@/lib/router-search";
import {
	OPENS_CONVERSATION,
	OPENS_FEEDBACK,
	OPENS_PRACTICE_PROFILE,
} from "@/modules/platform/navigation/shared/open-confirmation";

import { type EntryMark, NavEntries } from "./NavEntries";

vi.mock("@/lib/hooks/use-mobile", () => ({ useIsMobile: () => false }));

type Destination = readonly [path: string, entry: string];

const PLAN = "6f1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e6f";

const WORKSPACE_DESTINATIONS: Destination[] = [
	["/w/acme/conversation?thread=11111111-1111-4111-8111-111111111111", "Mentoring"],
	["/w/acme/feedback", "Mentoring"],
	["/w/acme/plans/programs", "Mentoring"],
	["/our-work?chromeWorkspace=acme", "Mentoring"],
	["/w/acme/work", "Work"],
	["/w/acme/work?view=workspace", "Work"],
	["/w/acme/practices?view=yours&detail=check", "Practices"],
	["/w/acme/learning/activities/split-your-next-change", "Learning"],
	["/w/acme/admin/learning/resources", "Learning"],
	["/w/acme/admin/learning/catalog", "Learning"],
	["/w/acme/people", "People"],
	["/w/acme/admin/members", "People"],
	["/w/acme/admin/practices", "Practices"],
	// These lie below Practice setup or differ from each other by one character.
	["/w/acme/admin/practices/review", "Reviews"],
	["/w/acme/admin/practices/reviews", "Reviews"],
	["/w/acme/admin/practices/reviews/overview", "Overview"],
	["/w/acme/admin/practices/reviews/checks", "Reviews"],
	["/w/acme/admin/practices/reviews/problems", "Reviews"],
	[`/w/acme/admin/practices/reviews/${PLAN}/report`, "Reviews"],
	["/w/acme/admin/practices/reviews/feedback", "Reviews"],
	["/w/acme/admin/plans/programs", "Mentoring"],
	[`/w/acme/admin/plans/programs/${PLAN}`, "Mentoring"],
	["/w/acme/admin/integrations", "Integrations"],
	["/w/acme/admin/integrations/failed-events", "Integrations"],
	["/w/acme/admin/models", "AI models"],
	["/w/acme/admin/usage", "AI models"],
	["/w/acme/admin/settings", "Settings"],
	["/w/acme/admin/onboarding", "Settings"],
	["/w/acme/admin/audit", "Settings"],
];

const INSTANCE_DESTINATIONS: Destination[] = [
	["/admin", "Overview"],
	["/admin/learning-catalog", "Learning catalog"],
	["/admin/learning-catalog/testing", "Learning catalog"],
	["/admin/models", "AI models"],
	["/admin/usage", "AI models"],
	["/admin/settings", "Settings"],
	["/admin/provider-resource-cleanup", "Settings"],
];

const ORGANIZATION_DESTINATIONS: Destination[] = [
	["/admin/workspaces", "Workspaces"],
	["/admin/users", "People"],
	["/admin/person-data", "People"],
	["/admin/login-providers", "Settings"],
	["/admin/ai-budget", "Settings"],
	["/admin/audit", "Settings"],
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

function renderEntries(entries: readonly NavigationEntry[], address: string, mark?: EntryMark) {
	const root = createRootRoute({
		component: () => (
			<SidebarProvider>
				<NavEntries label="Entries" entries={entries} mark={mark} />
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
		...ORGANIZATION_DESTINATIONS.map(([path, entry]) => ({
			path,
			entry,
			entries: organizationEntries(),
		})),
		...INSTANCE_DESTINATIONS.map(([path, entry]) => ({
			path,
			entry,
			entries: instanceEntries({ isOrganizationAdmin: true }),
		})),
	])("marks only $entry as current on $path", async ({ path, entry, entries }) => {
		renderEntries(entries, path);
		await screen.findByRole("list", { name: "Entries" });
		await waitFor(() =>
			expect(
				screen.queryAllByRole("link", { current: "page" }).map((link) => link.textContent),
			).toStrictEqual([entry]),
		);
	});

	it.each([
		{ practicesEnabled: true, opens: "/w/acme/feedback", asks: OPENS_FEEDBACK },
		{ practicesEnabled: false, opens: "/w/acme/conversation", asks: OPENS_CONVERSATION },
	])(
		"opens Mentoring on $opens for a member who chose No AI (practices reviewed: $practicesEnabled)",
		async ({ practicesEnabled, opens, asks }) => {
			renderEntries(
				memberEntries({
					workspaceSlug: "acme",
					practicesEnabled,
					showConversation: true,
					choseNoAi: true,
					isAdmin: false,
				}),
				"/w/acme/conversation",
				// An answer from before the choice can still be unread.
				{ id: "ask-hephaestus", label: "new answer" },
			);
			// The conversation stays a page of Mentoring: Mentoring is current on it and shows its mark.
			const mentoring = await screen.findByRole("link", {
				name: "Mentoring, new answer",
				current: "page",
			});
			expect(mentoring.getAttribute("href")).toBe(opens);
			// A load of either page records a read, so a browser assistant asks first (ADR 0170).
			expect(mentoring.dataset.agentConfirm).toBe(asks);
		},
	);

	it("marks Practices, whose load records that the person has seen the feedback", async () => {
		renderEntries(WORKSPACE_ENTRIES, "/w/acme/work");
		const practices = await screen.findByRole("link", { name: "Practices" });
		expect(practices.dataset.agentConfirm).toBe(OPENS_PRACTICE_PROFILE);
		expect(screen.getByRole("link", { name: "Work" }).dataset.agentConfirm).toBeUndefined();
	});
});
