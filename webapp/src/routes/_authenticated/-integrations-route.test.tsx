import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { workspaceConnections } from "@/modules/context/connections/connection-cache";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type {
	ConnectionConversations,
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	UpdateConversationsRequest,
	Workspace,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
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
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/check", () =>
			HttpResponse.json({ accepted: true, missingPermissions: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/channels", () =>
			HttpResponse.json({ channels: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/opt-outs", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/connections/7/last-change", () =>
			HttpResponse.json({}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/conversations", () =>
			HttpResponse.json({ sharedConversations: { enabled: false } }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/repositories", () =>
			HttpResponse.json({ chosenInGitHub: true, repositories: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/members", () =>
			HttpResponse.json({ enabled: false, setsRoles: false, onlyThroughThis: 0 }),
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
	return workspace;
}

const CONNECTED_URL =
	"/integrations?status=success&kind=GITHUB&workspaceSlug=intro-course&connectionId=7";

function readyRepository() {
	const workspace = mockIntegrationPage(CONNECTED_GITHUB);
	server.use(
		http.get("*/workspaces/intro-course/connections/7/repositories", () =>
			HttpResponse.json({
				chosenInGitHub: true,
				repositories: [{ name: "team/editor", nativeId: "49", acting: true, state: "reading" }],
			}),
		),
	);
	return workspace;
}

/** The stored switches of connection 7, which a change answers and the next read repeats. */
function serveConversations(stored: ConnectionConversations) {
	const writes: unknown[] = [];
	let current = stored;
	const url = "*/workspaces/intro-course/connections/7/conversations";
	server.use(
		http.get(url, () => HttpResponse.json(current)),
		http.patch<PathParams, UpdateConversationsRequest>(url, async ({ request }) => {
			const body = await request.json();
			writes.push(body);
			current = {
				sharedConversations: current.sharedConversations && {
					...current.sharedConversations,
					enabled: body.sharedConversations ?? current.sharedConversations.enabled,
				},
				privateConversations: current.privateConversations && {
					...current.privateConversations,
					enabled: body.privateConversations ?? current.privateConversations.enabled,
				},
			};
			return HttpResponse.json(current);
		}),
	);
	return writes;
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

	it("turns Reviews on for the workspace from the page of a connection", async () => {
		const workspace = readyRepository();
		const writes: unknown[] = [];
		server.use(
			http.get("*/workspaces/intro-course", () =>
				HttpResponse.json({ ...workspace, practicesEnabled: writes.length > 0 }),
			),
			http.patch("*/workspaces/intro-course/features", async ({ request }) => {
				writes.push(await request.json());
				return HttpResponse.json({ ...workspace, practicesEnabled: true });
			}),
		);
		renderRouteAtWithRouter(CONNECTED_URL);
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("button", { name: "Turn on Reviews" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() =>
			expect(screen.queryByText("Reviews are off in this workspace.")).toBeNull(),
		);
		expect(writes).toStrictEqual([{ practicesEnabled: true }]);
	});

	it("changes only the switch that the admin uses, and shows what the server stored", async () => {
		mockIntegrationPage(CONNECTED_SLACK);
		const writes = serveConversations({
			sharedConversations: { enabled: false },
			privateConversations: { enabled: true, offAbove: "WORKSPACE" },
		});
		renderRouteAtWithRouter("/w/intro-course/admin/integrations?detail=connection:7");
		const user = userEvent.setup();
		const shared = await screen.findByRole(
			"switch",
			{ name: "Shared conversations" },
			ROUTE_RENDER_WAIT,
		);
		expect(shared.getAttribute("aria-checked")).toBe("false");
		screen.getByText("Off for the workspace");

		await user.click(shared);
		await waitFor(() => expect(shared.getAttribute("aria-checked")).toBe("true"));
		await waitFor(() => expect(shared.getAttribute("aria-busy")).not.toBe("true"));
		await user.click(screen.getByRole("switch", { name: "Private conversations" }));

		await waitFor(() =>
			expect(writes).toStrictEqual([
				{ sharedConversations: true },
				{ privateConversations: false },
			]),
		);
	});

	it("asks for fresh sign-in before it changes a conversation switch, and keeps the stored value", async () => {
		readyRepository();
		let writes = 0;
		server.use(
			http.patch("*/workspaces/intro-course/connections/7/conversations", () => {
				writes += 1;
				return HttpResponse.json(
					{
						status: 403,
						title: "Confirm access",
						type: problemType("step-up-required"),
						maxAgeSeconds: 300,
					},
					{ status: 403 },
				);
			}),
		);
		renderRouteAtWithRouter(CONNECTED_URL);
		const user = userEvent.setup();
		const shared = { name: "Shared conversations" };
		await user.click(await screen.findByRole("switch", shared, ROUTE_RENDER_WAIT));
		await screen.findByRole("dialog", { name: "Confirm access" });
		await user.keyboard("{Escape}");
		const toggle = await screen.findByRole("switch", shared);
		expect(toggle.getAttribute("aria-checked")).toBe("false");
		expect(writes).toBe(1);
	});

	it("lets people from a connection join only after the admin confirms, and keeps the saved choice when the server refuses", async () => {
		readyRepository();
		const writes: unknown[] = [];
		const url = "*/workspaces/intro-course/connections/7/members";
		const off = { enabled: false, setsRoles: false, listed: 42, joining: 12, onlyThroughThis: 0 };
		const on = { ...off, enabled: true };
		let stored = off;
		const refusal = {
			status: 409,
			title: "Conflict",
			detail: "Another request changes one of the members.",
		};
		server.use(
			http.get(url, () => HttpResponse.json(stored)),
			http.patch(
				url,
				async ({ request }) => {
					writes.push(await request.json());
					stored = on;
					return HttpResponse.json(on);
				},
				{ once: true },
			),
			http.patch(url, async ({ request }) => {
				writes.push(await request.json());
				return HttpResponse.json(refusal, { status: 409 });
			}),
		);
		renderRouteAtWithRouter(CONNECTED_URL);
		const user = userEvent.setup();
		const join = { name: "People from GitHub can join" };
		await user.click(await screen.findByRole("switch", join, ROUTE_RENDER_WAIT));
		expect(writes).toStrictEqual([]);
		await user.click(await screen.findByRole("button", { name: "Let people join" }));
		await waitFor(() =>
			expect(screen.getByRole("switch", join).getAttribute("aria-checked")).toBe("true"),
		);

		await user.click(screen.getByRole("switch", join));
		await user.click(await screen.findByRole("button", { name: "Stop joining" }));

		await screen.findByText("Another request changes one of the members.");
		expect(screen.getByRole("switch", join).getAttribute("aria-checked")).toBe("true");
		expect(writes).toStrictEqual([{ enabled: true }, { enabled: false }]);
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
		await queryClient.query(workspaceConnections("intro-course"));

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
