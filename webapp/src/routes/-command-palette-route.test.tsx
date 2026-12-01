import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/settings", "/w/acme/workspace-activity"),
	ROUTE_RENDER_WAIT.timeout,
);

/** Cmd or Ctrl and K opens the palette on any page; a command goes through the router. */
describe("command palette", () => {
	beforeEach(() => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			// The destination's own data is not under test here.
			http.get("*/workspaces/:workspaceSlug/activity/people", () =>
				HttpResponse.json(null, { status: 503 }),
			),
		);
	});

	it("opens on Ctrl+K, offers a member no administration, and goes to the chosen page", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		let taken = false;
		await act(async () => {
			taken = !fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
		});
		expect(taken).toBe(true);
		const field = await screen.findByRole(
			"combobox",
			{ name: "Search pages and actions" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("option", { name: "Members" })).toBeNull();

		await user.type(field, "workspace activity");
		await user.keyboard("{Enter}");

		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/workspace-activity"));
		expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull();
	});

	it("opens from the search button in the header", async () => {
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.click(
			await screen.findByRole("button", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
		);

		await expect(
			screen.findByRole("dialog", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
		).resolves.not.toBeNull();
	});
});
