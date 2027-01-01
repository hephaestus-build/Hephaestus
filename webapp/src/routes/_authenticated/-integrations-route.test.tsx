import { screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import { listConnectionsOptions } from "@/api/@tanstack/react-query.gen";
import type { ConnectionSyncStatus, IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { connectionsOf } from "@/test/connections";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/integrations", "/w/intro-course/admin/integrations"),
	ROUTE_RENDER_WAIT.timeout,
);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

const CONFLICT =
	"This is already connected to another workspace in Hephaestus. Disconnect it there first, or ask an instance admin.";

/** The page writes each sentence itself, so it shows none from the address. */
const ADDRESS_TEXT = "A sentence from the address.";

function failureRedirect(reason = "connected_elsewhere") {
	const query = new URLSearchParams({
		status: "error",
		reason,
		description: ADDRESS_TEXT,
		kind: "SLACK",
	});
	return `/integrations?${query}`;
}

const SLACK: Wire<IntegrationCatalogEntry> = {
	kind: "SLACK",
	reference: exampleWireReference({ provider: "SLACK", kind: "tool", id: "7", title: "Slack" }),
	displayName: "Slack",
	severalConnections: false,
	nextAction: "CONNECT",
	managedAtProvider: false,
	credentialsStored: false,
};

const CONNECTED_SLACK: Wire<IntegrationCatalogEntry> = {
	...SLACK,
	nextAction: "SYNC",
	credentialsStored: true,
	connectionId: 7,
	connectionState: "ACTIVE",
	connectionEtag: '"4"',
};

const CONNECTED_GITHUB: Wire<IntegrationCatalogEntry> = {
	...CONNECTED_SLACK,
	kind: "GITHUB",
	reference: exampleWireReference({ provider: "GITHUB", kind: "tool", id: "7", title: "GitHub" }),
	displayName: "GitHub",
	managedAtProvider: true,
	credentialsStored: false,
};

function mockIntegrationPage(entry = SLACK) {
	const listed = workspaceListItem("intro-course");
	const workspace = {
		...listed,
		kind: entry.kind === "SLACK" ? undefined : entry.kind,
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		updatedAt: listed.createdAt,
	} satisfies Workspace;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([listed])),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([entry])),
		http.get("*/workspaces/:workspaceSlug/connections", () =>
			HttpResponse.json(
				connectionsOf([entry], { included: { total: 0, errored: 0, pending: 0, stale: 0 } }),
			),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/token", () =>
			HttpResponse.json({ accepted: true, missingPermissions: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/repositories", () =>
			HttpResponse.json({ chosenInGitHub: true, repositories: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/sync", () =>
			HttpResponse.json({
				connectionId: 7,
				connectionState: "ACTIVE",
				kind: entry.kind,
				reference: entry.reference,
				health: "HEALTHY",
				resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
				backfillSupported: true,
				freshness: "NEVER",
			} satisfies Wire<ConnectionSyncStatus>),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 0 }),
		),
	);
}

describe("integration connection outcome", () => {
	afterEach(() => {
		window.sessionStorage.clear();
		vi.restoreAllMocks();
	});

	it("announces no connection for a success link when Slack is not connected", async () => {
		mockIntegrationPage();
		const announced = vi.spyOn(toast, "success");

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=SLACK&workspaceSlug=intro-course&connectionId=7",
		);

		await screen.findByRole("link", { name: "Connect Slack" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("status"));
		expect(announced).not.toHaveBeenCalled();
	});

	it("announces the connection that the workspace stores", async () => {
		mockIntegrationPage(CONNECTED_SLACK);

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=SLACK&workspaceSlug=intro-course&connectionId=7",
		);

		await screen.findByText("Slack connected", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("status"));
	});

	it("returns a GitHub admin to the integrations of their workspace", async () => {
		mockIntegrationPage(CONNECTED_GITHUB);

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=GITHUB&workspaceSlug=intro-course&connectionId=7",
		);

		await screen.findByText("GitHub connected", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(router.state.location.href).toBe(
				"/w/intro-course/admin/integrations?detail=connection:7",
			),
		);
	});

	it.each([
		"",
		"&connectionId=0",
		"&connectionId=7.5",
		"&connectionId=9007199254740992",
		"&connectionId=8",
	])("does not claim that a different GitHub connection completed setup (%s)", async (suffix) => {
		mockIntegrationPage(CONNECTED_GITHUB);
		const announced = vi.spyOn(toast, "success");
		const { router } = renderRouteAtWithRouter(
			`/integrations?status=success&kind=GITHUB&workspaceSlug=intro-course${suffix}`,
		);
		await waitFor(() =>
			expect(router.state.location.pathname).toBe("/w/intro-course/admin/integrations"),
		);
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("status"));
		expect(announced).not.toHaveBeenCalled();
		expect(router.state.location.search.detail).not.toBe("connection:7");
	});
	it("announces the connection when the menu has read the connections before the page opens", async () => {
		mockIntegrationPage(CONNECTED_SLACK);
		const queryClient = testQueryClient({ staleTime: 60_000 });
		await queryClient.query(listConnectionsOptions({ path: { workspaceSlug: "intro-course" } }));

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=SLACK&workspaceSlug=intro-course&connectionId=7",
			queryClient,
		);

		await screen.findByText("Slack connected", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("status"));
	});

	it("claims no connection on the page that knows no workspace", async () => {
		const announced = vi.spyOn(toast, "success");

		renderRouteAtWithRouter("/integrations?status=success");

		await screen.findByRole(
			"heading",
			{ name: "Open your integrations to see whether it is connected" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByText("Integration connected")).toBeNull();
		expect(announced).not.toHaveBeenCalled();
	});

	it("tells a Slack admin in their workspace why the Slack workspace could not be connected", async () => {
		mockIntegrationPage();

		const { router } = renderRouteAtWithRouter(`${failureRedirect()}&workspaceSlug=intro-course`);

		await screen.findByText(CONFLICT, undefined, ROUTE_RENDER_WAIT);
		screen.getByText("Couldn’t connect Slack");
		expect(screen.queryByText(ADDRESS_TEXT)).toBeNull();
		expect(router.state.location.pathname).toBe("/w/intro-course/admin/integrations");
		expect(router.state.location.search.detail).toBe("add:SLACK");
	});

	it("says that the admin cancelled, and the integrations show the tool as not connected", async () => {
		mockIntegrationPage();

		const { router } = renderRouteAtWithRouter(
			`${failureRedirect("access_denied")}&workspaceSlug=intro-course`,
		);

		await screen.findByText(
			"You cancelled the connection. Start it again to connect.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await screen.findByRole("button", { name: "Connect Slack workspace" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.search.detail).toBe("add:SLACK");
		screen.getByRole("link", { name: "Connect Slack", hidden: true });
	});

	it("shows its own sentence for a reason code, not the text of the address", async () => {
		renderRouteAtWithRouter(failureRedirect());

		await screen.findByRole(
			"heading",
			{ name: "Couldn’t connect the integration" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.getAllByText(CONFLICT).length).toBeGreaterThan(0);
		expect(screen.queryByText("connected_elsewhere")).toBeNull();
		expect(screen.queryByText(ADDRESS_TEXT)).toBeNull();
	});

	it.each(["not_a_reason", "constructor"])(
		"repeats nothing of an unknown reason code: %s",
		async (reason) => {
			renderRouteAtWithRouter(failureRedirect(reason));

			const texts = await screen.findAllByText(
				"The connection did not finish. Start it again.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			expect(texts.length).toBeGreaterThan(0);
			expect(screen.queryByText(reason)).toBeNull();
			expect(screen.queryByText(ADDRESS_TEXT)).toBeNull();
		},
	);

	it("opens the integrations of the workspace the app shows when the provider sent none back", async () => {
		mockIntegrationPage();

		renderRouteAtWithRouter(failureRedirect());

		const link = await screen.findByRole("link", { name: "Open integrations" }, ROUTE_RENDER_WAIT);
		expect(link.getAttribute("href")).toBe("/w/intro-course/admin/integrations");
	});

	it("goes back to the app when the account has no workspace", async () => {
		server.use(http.get("*/workspaces", () => HttpResponse.json([])));

		renderRouteAtWithRouter(failureRedirect());

		const link = await screen.findByRole("link", { name: "Back to app" }, ROUTE_RENDER_WAIT);
		expect(link.getAttribute("href")).toBe("/");
	});
});
