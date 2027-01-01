import { screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { currentUser } from "@/mocks/fixtures/auth";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { consentOutstanding, unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { apiPathOf } from "@/test/api-path";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode("/w/acme/work?view=yours", "/w/acme/practices?view=yours", "/login", "/consent"),
	ROUTE_RENDER_WAIT.timeout,
);

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

function memberOf(...workspaces: ReturnType<typeof workspaceListItem>[]) {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json(workspaces)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
	);
}

describe("the address of a workspace", () => {
	it("sends a signed-out person to sign in, reading nothing of the workspace, and back to this address", async () => {
		const paths: string[] = [];
		const record = ({ request }: { request: Request }) => {
			paths.push(apiPathOf(request.url));
		};
		server.use(unauthenticatedUser);
		server.events.on("request:start", record);
		const { router } = renderRouteAtWithRouter("/w/acme?range=1y");

		await waitFor(() => expect(router.state.location.pathname).toBe("/login"), ROUTE_RENDER_WAIT);
		server.events.removeListener("request:start", record);
		expect(router.state.location.search.returnTo).toBe("/w/acme?range=1y");
		expect(paths.filter((path) => path.includes("acme"))).toStrictEqual([]);
		expect(router.state.matches.at(-1)?.meta).toContainEqual({
			name: "robots",
			content: "noindex",
		});
	});

	it.each([
		{ practicesEnabled: true, page: "/w/acme/practices" },
		{ practicesEnabled: false, page: "/w/acme/work" },
	])(
		"opens a member's own view of $page and keeps the search",
		async ({ practicesEnabled, page }) => {
			memberOf(workspaceListItem("acme", { practicesEnabled }));
			const { router } = renderRouteAtWithRouter("/w/acme?range=1y&view=workspace");

			await waitFor(() => expect(router.state.location.pathname).toBe(page), ROUTE_RENDER_WAIT);
			expect(router.state.location.search).toMatchObject({ view: "yours", range: "1y" });
		},
	);

	it("opens Work when the workspace list cannot be read", async () => {
		server.use(http.get("*/workspaces", () => HttpResponse.json({ status: 503 }, { status: 503 })));
		const { router } = renderRouteAtWithRouter("/w/acme");

		await waitFor(
			() => expect(router.state.location.pathname).toBe("/w/acme/work"),
			ROUTE_RENDER_WAIT,
		);
	});

	it("opens the reader's own workspace when they have no part in this one, and says so", async () => {
		memberOf(workspaceListItem("other"));
		const { router } = renderRouteAtWithRouter("/w/acme");

		await screen.findByText("You cannot open the workspace “acme”.", {}, ROUTE_RENDER_WAIT);
		await waitFor(
			() => expect(router.state.location.pathname).toBe("/w/other/work"),
			ROUTE_RENDER_WAIT,
		);
	});

	it("shows the error page, not the sign-in page, when the server cannot answer the identity", async () => {
		server.use(http.get("*/user", () => new HttpResponse(null, { status: 503 })));
		const { router } = renderRouteAtWithRouter("/w/acme");

		await waitFor(
			() => expect(router.state.matches.some((match) => match.status === "error")).toBe(true),
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe("/w/acme");
	});

	it("asks for a pending consent first", async () => {
		server.use(...consentOutstanding);
		const { router } = renderRouteAtWithRouter("/w/acme");

		await waitFor(() => expect(router.state.location.pathname).toBe("/consent"), ROUTE_RENDER_WAIT);
	});
});

it("opens only the privacy settings when the organization is suspended", async () => {
	const workspaces: string[] = [];
	server.use(
		http.get("*/user", () => HttpResponse.json({ ...currentUser, organizationSuspended: true })),
		http.get("*/user/person-data-deliveries", () => HttpResponse.json([])),
		http.get("*/workspaces", ({ request }) => {
			workspaces.push(request.url);
			return HttpResponse.json([]);
		}),
	);
	renderRouteAtWithRouter("/w/acme/admin/settings");
	await screen.findByRole("heading", { name: "This organization is suspended" }, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("button", { name: "Export data" })).toBeTruthy();
	expect(screen.getByRole("button", { name: "Delete account" })).toBeTruthy();
	expect(workspaces).toHaveLength(0);
});
