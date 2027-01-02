import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/about"), ROUTE_RENDER_WAIT.timeout);

// The palette fails the moment it renders, as code that a deploy replaced does.
vi.mock("@/app/shell/CommandPaletteContainer", () => ({
	default: () => {
		throw new Error("The palette's code did not load");
	},
}));

const pressCtrlK = () =>
	act(() => {
		fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
	});

it("offers a page load again on each later press after the palette failed to load", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
	);
	renderRouteAtWithRouter("/about");
	await screen.findByRole("button", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT);

	pressCtrlK();
	await screen.findByText("We could not open the search.", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getAllByRole("button", { name: "Reload page" })).toHaveLength(1);

	pressCtrlK();
	await waitFor(() =>
		expect(screen.getAllByRole("button", { name: "Reload page" })).toHaveLength(2),
	);
	expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull();
});
