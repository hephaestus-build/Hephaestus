import { fireEvent, screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { holdReturnFragment } from "@/runtime/auth/return-fragment";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAtWithRouter } from "@/test/router-harness";

const TOKEN = "Zm9vYmFyYmF6cXV4cXV1eGNvcmdlZ3JhdWx0Z2FycGx";
const LINK = `/join/acme#${TOKEN}`;

const team = {
	teamId: "6f1c2a40-7d1e-4b6a-9a51-3c2d1e0f9a8b",
	name: "Team Lighthouse",
	disclosures: ["TEAM_HISTORY_IS_SHARED", "PERSONAL_CONVERSATIONS_STAY_PRIVATE"],
};

const notFound = () => HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 });

/** Serves the two join routes and records each body that reaches them. */
function serveJoin({
	preview = () => HttpResponse.json(team),
	join = () => HttpResponse.json({ ...team, joinedAt: "2026-12-03T10:00:00Z" }),
}: { preview?: () => Response; join?: () => Response } = {}) {
	const calls = { preview: [] as unknown[], join: [] as unknown[] };
	server.use(
		http.post("*/workspaces/acme/team-projects/join-preview", async ({ request }) => {
			calls.preview.push(await request.json());
			return preview();
		}),
		http.post("*/workspaces/acme/team-projects/joins", async ({ request }) => {
			calls.join.push(await request.json());
			return join();
		}),
	);
	return calls;
}

beforeAll(async () => loadRouteCode("/join/acme", "/login"), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	// Someone who opens a join link need not be a member of the workspace yet.
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

describe("team project join page", () => {
	it("shows the preview and joins nothing before the person acts", async () => {
		const calls = serveJoin();
		renderRouteAtWithRouter(LINK);

		await screen.findByText("Team Lighthouse", {}, ROUTE_RENDER_WAIT);
		expect(calls.preview).toStrictEqual([{ token: TOKEN }]);
		expect(calls.join).toStrictEqual([]);
	});

	it("joins once when the person selects Join, then links to the workspace", async () => {
		const calls = serveJoin();
		renderRouteAtWithRouter(LINK);

		fireEvent.click(await screen.findByRole("button", { name: "Join" }, ROUTE_RENDER_WAIT));

		const open = await screen.findByRole("link", { name: "Open the workspace" });
		expect(open.getAttribute("href")).toBe("/w/acme");
		expect(calls.join).toStrictEqual([{ token: TOKEN }]);
		expect(calls.preview).toHaveLength(1);
	});

	it("says only that the link does not work when the server refuses it", async () => {
		serveJoin({ preview: notFound });
		renderRouteAtWithRouter(LINK);

		await screen.findByText("This link does not work", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Team Lighthouse")).toBeNull();
	});

	it("says the same when the link stops working between the preview and the join", async () => {
		serveJoin({ join: notFound });
		renderRouteAtWithRouter(LINK);

		fireEvent.click(await screen.findByRole("button", { name: "Join" }, ROUTE_RENDER_WAIT));

		await screen.findByText("This link does not work");
		expect(screen.queryByRole("button", { name: "Join" })).toBeNull();
	});

	it("asks the server nothing for a link without its token", async () => {
		const calls = serveJoin();
		renderRouteAtWithRouter("/join/acme");

		await screen.findByText("This link does not work", {}, ROUTE_RENDER_WAIT);
		expect(calls.preview).toStrictEqual([]);
	});
});

describe("team project join link while signed out", () => {
	it("sends the person to sign in with the whole link as the return address", async () => {
		server.use(unauthenticatedUser);
		const { router } = renderRouteAtWithRouter(LINK);

		await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/login");
		expect(router.state.location.search).toMatchObject({ returnTo: LINK });
	});

	it("opens the preview of the same link after sign-in returns to its path", async () => {
		// Sign-in sent the server the path and kept the token in this tab.
		expect(holdReturnFragment(LINK)).toBe("/join/acme");
		const calls = serveJoin();
		const { router } = renderRouteAtWithRouter("/join/acme");

		await screen.findByText("Team Lighthouse", {}, ROUTE_RENDER_WAIT);
		expect(router.state.location.hash).toBe(TOKEN);
		expect(calls.preview).toStrictEqual([{ token: TOKEN }]);
	});
});
