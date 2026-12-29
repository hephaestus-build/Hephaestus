import { screen, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings/privacy"), ROUTE_RENDER_WAIT.timeout);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

const declaration = /They say that they are not your employer/u;

describe("who runs this server on the settings page", () => {
	it("shows who runs the server, and the declaration only when the operator made it", async () => {
		server.use(
			http.get("*/operator", () =>
				HttpResponse.json({
					name: "Example University",
					statementUrl: "https://example.org/operator",
					notEmployer: true,
					supportResources: "Ask the counselling service at https://example.org/help",
				}),
			),
		);

		renderRouteAt("/settings/privacy");
		const region = await screen.findByRole("region", { name: "This server" }, ROUTE_RENDER_WAIT);
		await within(region).findByText(declaration, undefined, ROUTE_RENDER_WAIT);
		expect(within(region).getByRole("link", { name: /Read their statement/u })).toHaveProperty(
			"href",
			"https://example.org/operator",
		);
		expect(within(region).getByRole("link", { name: /example\.org\/help/u })).toHaveProperty(
			"href",
			"https://example.org/help",
		);
	});

	it("leaves the declaration out when the operator has not made it", async () => {
		server.use(
			http.get("*/operator", () =>
				HttpResponse.json({ name: "Example University", notEmployer: false }),
			),
		);

		renderRouteAt("/settings/privacy");
		const region = await screen.findByRole("region", { name: "This server" }, ROUTE_RENDER_WAIT);
		await within(region).findByText(/Example University/u, undefined, ROUTE_RENDER_WAIT);
		expect(within(region).queryByText(declaration)).toBeNull();
	});

	it("never shows a declaration that has no name", async () => {
		server.use(http.get("*/operator", () => HttpResponse.json({ notEmployer: true })));

		renderRouteAt("/settings/privacy");
		const region = await screen.findByRole("region", { name: "This server" }, ROUTE_RENDER_WAIT);
		await within(region).findByText(
			/No operator details are available/u,
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(within(region).queryByText(declaration)).toBeNull();
	});

	it("never shows the declaration when the statement cannot be read", async () => {
		server.use(
			http.get("*/operator", () =>
				HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
			),
		);

		renderRouteAt("/settings/privacy");
		const region = await screen.findByRole("region", { name: "This server" }, ROUTE_RENDER_WAIT);
		await within(region).findByText(
			/We could not find who runs this server/u,
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(within(region).queryByText(declaration)).toBeNull();
	});
});
