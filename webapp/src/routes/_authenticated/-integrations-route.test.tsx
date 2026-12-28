import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { getIntegrationCatalogOptions } from "@/api/@tanstack/react-query.gen";
import type { ConnectionSyncStatus, IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			"/integrations",
			"/w/intro-course/integrations",
			"/w/intro-course/integrations/slack",
			"/w/intro-course/integrations/github",
		),
	ROUTE_RENDER_WAIT.timeout,
);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(...new ConversationFake("intro-course").handlers());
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
	displayName: "Slack",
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
	displayName: "GitHub",
	managedAtProvider: true,
	credentialsStored: false,
};

function mockIntegrationPage(entry = SLACK) {
	const listed = workspaceListItem("intro-course");
	const workspace = {
		...listed,
		kind: entry.kind === "SLACK" ? undefined : entry.kind,
		publicActivityEnabled: false,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		teamMentorEnabled: false,
		updatedAt: listed.createdAt,
	} satisfies Workspace;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([listed])),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([entry])),
		http.get("*/workspaces/:workspaceSlug/notices", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/repositories", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/slack/channels", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/slack/channels/candidates", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/slack/scopes", () =>
			HttpResponse.json({ missingScopes: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/sync", () =>
			HttpResponse.json({
				connectionId: 7,
				connectionState: "ACTIVE",
				kind: entry.kind,
				health: "HEALTHY",
				resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
				backfillSupported: true,
				freshness: "NEVER",
			} satisfies ConnectionSyncStatus),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/sync/resources", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 0 }),
		),
	);
}

it("keeps the latest closed notice visible when the catalog fails", async () => {
	mockIntegrationPage();
	server.use(
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () =>
			HttpResponse.json(null, { status: 503 }),
		),
		http.get("*/workspaces/:workspaceSlug/notices", () =>
			HttpResponse.json([
				{
					tool: "SLACK",
					cause: "CREDENTIAL_REFUSED",
					action: "RECONNECT",
					openedAt: "2026-12-26T14:00:00Z",
					closedAt: "2026-12-27T14:00:00Z",
				},
			]),
		),
	);
	renderRouteAtWithRouter("/w/intro-course/integrations#connection-notices");
	await expect(
		screen.findByText("Slack refused access", undefined, ROUTE_RENDER_WAIT),
	).resolves.not.toBeNull();
	expect(screen.getByText(/Opened.*Closed/u)).not.toBeNull();
});

it("counts integrations with a failed event and keeps the filter in the address", async () => {
	mockIntegrationPage(CONNECTED_GITHUB);
	server.use(
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () =>
			HttpResponse.json([CONNECTED_GITHUB, SLACK]),
		),
		http.get("*/workspaces/:workspaceSlug/failed-events", ({ request }) => {
			const provider = new URL(request.url).searchParams.get("provider");
			const logs = new Map([
				["SLACK", []],
				["null", []],
				[
					"GITHUB",
					[
						{
							id: 31,
							provider: "GITHUB",
							errorClass: "java.lang.IllegalStateException",
							receivedAt: "2026-12-20T14:00:00Z",
							failedAt: "2026-12-20T14:00:00Z",
						},
					],
				],
			]);
			return HttpResponse.json({ content: logs.get(String(provider)) });
		}),
	);
	const { router } = renderRouteAtWithRouter("/w/intro-course/integrations");
	const filter = await screen.findByRole("button", { name: "Needs an admin · 1" });
	expect(screen.getByRole("link", { name: "Connect Slack" })).not.toBeNull();
	await userEvent.click(filter);
	await waitFor(() => {
		expect(router.state.location.search).toMatchObject({ attention: true });
		expect(screen.queryByRole("link", { name: "Connect Slack" })).toBeNull();
	});
});

it("offers an exit from an empty filter and omits the filter once cleared", async () => {
	mockIntegrationPage(CONNECTED_GITHUB);
	const { router } = renderRouteAtWithRouter("/w/intro-course/integrations?attention=true");
	const filter = await screen.findByRole("button", { name: "Needs an admin · 0" });
	await screen.findByText("No integrations need an admin.");
	await userEvent.click(filter);
	await waitFor(() => {
		expect(router.state.location.search).not.toHaveProperty("attention");
		expect(screen.queryByRole("button", { name: /Needs an admin/iu })).toBeNull();
	});
});

describe("integration connection outcome", () => {
	afterEach(() => {
		window.sessionStorage.clear();
		vi.restoreAllMocks();
	});

	it("announces no connection for a success link when Slack is not connected", async () => {
		mockIntegrationPage();
		const announced = vi.spyOn(toast, "success");

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=SLACK&workspaceSlug=intro-course",
		);

		await screen.findByRole("button", { name: "Connect Slack workspace" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("status"));
		expect(announced).not.toHaveBeenCalled();
	});

	it("announces the connection that the workspace stores", async () => {
		mockIntegrationPage(CONNECTED_SLACK);

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=SLACK&workspaceSlug=intro-course",
		);

		await screen.findByText("Slack connected", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("status"));
	});

	it("returns a GitHub admin to the GitHub page of their workspace", async () => {
		mockIntegrationPage(CONNECTED_GITHUB);

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=GITHUB&workspaceSlug=intro-course",
		);

		await screen.findByText("GitHub connected", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(router.state.location.href).toBe("/w/intro-course/integrations/github"),
		);
	});

	it("announces the connection when the menu has read the connections before the page opens", async () => {
		mockIntegrationPage(CONNECTED_SLACK);
		const queryClient = testQueryClient({ staleTime: 60_000 });
		await queryClient.query(
			getIntegrationCatalogOptions({ path: { workspaceSlug: "intro-course" } }),
		);

		const { router } = renderRouteAtWithRouter(
			"/integrations?status=success&kind=SLACK&workspaceSlug=intro-course",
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
		screen.getByText("We could not connect Slack");
		expect(screen.queryByText(ADDRESS_TEXT)).toBeNull();
		expect(router.state.location.pathname).toBe("/w/intro-course/integrations/slack");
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

		await router.navigate({
			to: "/w/$workspaceSlug/integrations",
			params: { workspaceSlug: "intro-course" },
		});

		await screen.findByText("Not connected", undefined, ROUTE_RENDER_WAIT);
		screen.getByRole("link", { name: "Connect Slack" });
	});

	it("shows its own sentence for a reason code, not the text of the address", async () => {
		renderRouteAtWithRouter(failureRedirect());

		await screen.findByRole(
			"heading",
			{ name: "We could not connect the integration" },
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
		expect(link.getAttribute("href")).toBe("/w/intro-course/integrations");
	});

	it("goes back to the app when the account has no workspace", async () => {
		server.use(http.get("*/workspaces", () => HttpResponse.json([])));

		renderRouteAtWithRouter(failureRedirect());

		const link = await screen.findByRole("link", { name: "Back to app" }, ROUTE_RENDER_WAIT);
		expect(link.getAttribute("href")).toBe("/");
	});
});
