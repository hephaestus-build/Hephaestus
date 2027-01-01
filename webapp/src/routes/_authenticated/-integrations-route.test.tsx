import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import { listConnectionsOptions } from "@/api/@tanstack/react-query.gen";
import type { ConnectionSyncStatus, IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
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
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/token", () =>
			HttpResponse.json({ accepted: true, missingPermissions: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/channels", () =>
			HttpResponse.json({ channels: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/opt-outs", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/connections/7/last-change", () =>
			HttpResponse.json({}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/reviews", () =>
			HttpResponse.json({ enabled: false }),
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
	return workspace;
}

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

function storedPermission(writes: unknown[]) {
	return writes.at(-1) ?? { enabled: false };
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

	it("lets an Outline admin allow comments after the first collection is read", async () => {
		const workspace = mockIntegrationPage({
			...CONNECTED_SLACK,
			kind: "OUTLINE",
			reference: exampleWireReference({
				provider: "OUTLINE",
				kind: "tool",
				id: "7",
				title: "Outline",
			}),
			displayName: "Outline",
		});
		const writes: unknown[] = [];
		server.use(
			http.get("*/workspaces/intro-course", () =>
				HttpResponse.json({ ...workspace, practicesEnabled: writes.length > 0 }),
			),
			http.get("*/workspaces/intro-course/connections/7/collections", () =>
				HttpResponse.json({
					collections: [
						{
							nativeId: "design",
							collectionId: "21",
							name: "Design",
							state: "reading",
							can: ["pause", "end"],
							version: "1",
						},
					],
				}),
			),
			http.get("*/workspaces/intro-course/practices/reviews/connections/7/last-change", () =>
				HttpResponse.json({
					change: {
						itemId: 17,
						event: "updated",
						title: "Queue limits",
						seenAt: "2026-07-12T10:43:10Z",
					},
				}),
			),
			http.get("*/workspaces/intro-course/connections/7/reviews", () =>
				HttpResponse.json(storedPermission(writes)),
			),
			http.put("*/workspaces/intro-course/connections/7/reviews", async ({ request }) => {
				const body = await request.json();
				writes.push(body);
				return HttpResponse.json(body);
			}),
		);
		renderRouteAtWithRouter("/w/intro-course/admin/integrations?detail=connection:7");
		await screen.findByText("Queue limits", undefined, ROUTE_RENDER_WAIT);
		const user = userEvent.setup();
		await user.click(await screen.findByRole("button", { name: "Yes, allow comments" }));
		const toggle = await screen.findByRole("switch", {
			name: "May Hephaestus comment in these collections?",
		});
		await waitFor(() => expect(toggle.getAttribute("aria-checked")).toBe("true"));
		const description = screen.getByText(/resolve and reopen threads it started/u);
		expect(toggle.getAttribute("aria-describedby")?.split(" ")).toContain(description.id);
		expect(writes).toStrictEqual([{ enabled: true }]);
	});

	it("asks for fresh sign-in before changing permission and leaves the first choice open after a refusal", async () => {
		readyRepository();
		let writes = 0;
		server.use(
			http.put("*/workspaces/intro-course/connections/7/reviews", () => {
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
		renderRouteAtWithRouter(
			"/integrations?status=success&kind=GITHUB&workspaceSlug=intro-course&connectionId=7",
		);
		const user = userEvent.setup();
		const yes = { name: "Yes, allow comments" };
		await user.click(await screen.findByRole("button", yes, ROUTE_RENDER_WAIT));
		await screen.findByRole("dialog", { name: "Confirm access" });
		await user.keyboard("{Escape}");
		await screen.findByRole("button", yes);
		expect(writes).toBe(1);
	});

	it.each([
		{ allowed: true, name: "Yes, allow comments" },
		{ allowed: false, name: "No, keep feedback private" },
	])(
		"turns on Reviews once with permission $allowed, then lets the admin reverse it",
		async ({ allowed, name }) => {
			const workspace = readyRepository();
			const writes: unknown[] = [];
			const user = userEvent.setup();
			server.use(
				http.get("*/workspaces/intro-course", () =>
					HttpResponse.json({ ...workspace, practicesEnabled: writes.length > 0 }),
				),
				http.get("*/workspaces/intro-course/practices/reviews/connections/7/last-change", () =>
					HttpResponse.json({
						change: {
							itemId: 7,
							event: "opened",
							title: "Keep the editor draft",
							seenAt: "2026-07-12T10:43:10Z",
							reason: "NO_MATCHING_PRACTICE",
							explanation: {
								code: "review.change.noMatchingPractice",
								text: "No practice applies to this pull request.",
							},
						},
					}),
				),
				http.get("*/workspaces/intro-course/connections/7/reviews", () =>
					HttpResponse.json(storedPermission(writes)),
				),
				http.put("*/workspaces/intro-course/connections/7/reviews", async ({ request }) => {
					const body = await request.json();
					writes.push(body);
					return HttpResponse.json(body);
				}),
			);
			renderRouteAtWithRouter(
				"/integrations?status=success&kind=GITHUB&workspaceSlug=intro-course&connectionId=7",
			);
			await screen.findByText(
				"Hephaestus can read these repositories.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			await screen.findByText("Keep the editor draft");
			await screen.findByText("No practice applies to this pull request.");
			await user.click(
				await screen.findByRole("button", {
					name,
				}),
			);
			const question = { name: "May Hephaestus comment in these repositories?" };
			const toggle = await screen.findByRole("switch", question);
			await waitFor(() => expect(toggle.hasAttribute("aria-busy")).toBe(false));
			expect(toggle.getAttribute("aria-checked")).toBe(String(allowed));
			expect(writes).toStrictEqual([{ enabled: allowed }]);
			await user.click(toggle);
			await waitFor(() =>
				expect(screen.getByRole("switch", question).getAttribute("aria-checked")).toBe(
					String(!allowed),
				),
			);
			expect(writes).toStrictEqual([{ enabled: allowed }, { enabled: !allowed }]);
		},
	);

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
