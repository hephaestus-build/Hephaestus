import { cleanup, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, describe, expect, it } from "vitest";

import { setPublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAt,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/usage"), ROUTE_RENDER_WAIT.timeout);

// The footer flag lives as long as the document; each test starts from a page that the server wrote with it off.
afterEach(() => {
	setPublicUsagePublished(false);
});

const usage = { figures: { workspaces: 40, reviewedPeople: 1234, reviewedWork: 18_412 } };

describe("Hephaestus in numbers", () => {
	it("shows the current totals to a signed-out reader", async () => {
		server.use(
			unauthenticatedUser,
			http.get("*/public/usage", () => HttpResponse.json(usage)),
		);
		renderRouteAt("/usage");

		await screen.findByText("18,412", undefined, ROUTE_RENDER_WAIT);
	});

	it("shows no total when the server sends none", async () => {
		server.use(
			unauthenticatedUser,
			http.get("*/public/usage", () => HttpResponse.json({})),
		);
		renderRouteAt("/usage");

		await screen.findByText(/Not enough activity yet/u, undefined, ROUTE_RENDER_WAIT);
	});

	it("says the server does not publish its figures while the page is off", async () => {
		server.use(unauthenticatedUser);
		renderRouteAt("/usage");

		await screen.findByText(
			"This server does not publish its figures.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
	});

	it("drops the figures of an earlier visit when the page is off now", async () => {
		const queryClient = testQueryClient();
		server.use(
			unauthenticatedUser,
			http.get("*/public/usage", () => HttpResponse.json(usage)),
		);
		renderRouteAt("/usage", queryClient);
		await screen.findByText("18,412", undefined, ROUTE_RENDER_WAIT);
		cleanup();

		server.use(
			http.get("*/public/usage", () =>
				HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
			),
		);
		await queryClient.invalidateQueries();
		renderRouteAt("/usage", queryClient);
		await screen.findByText(
			"This server does not publish its figures.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByText("18,412")).toBeNull();
	});

	it("drops the footer link when this visit finds the page off, and shows it when the figures load", async () => {
		// The page loaded while the server published its figures.
		setPublicUsagePublished(true);
		server.use(
			unauthenticatedUser,
			http.get("*/public/usage", () =>
				HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
			),
		);
		renderRouteAt("/usage");
		await screen.findByText(
			"This server does not publish its figures.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() =>
			expect(screen.queryByRole("link", { name: "Hephaestus in numbers" })).toBeNull(),
		);
		cleanup();

		server.use(http.get("*/public/usage", () => HttpResponse.json(usage)));
		renderRouteAt("/usage");
		await screen.findByRole("link", { name: "Hephaestus in numbers" }, ROUTE_RENDER_WAIT);
	});
});
