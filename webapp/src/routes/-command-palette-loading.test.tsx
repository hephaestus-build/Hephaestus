import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const arrival = vi.hoisted(async () => {
	const { deferred: gate } = await import("@/test/async");
	return gate();
});

// The palette's code arrives only when the test says so, as on a slow network.
vi.mock("./-CommandPaletteContainer", async (importOriginal) => {
	const { promise } = await arrival;
	await promise;
	return importOriginal();
});

beforeAll(async () => loadRouteCode("/settings"), ROUTE_RENDER_WAIT.timeout);

const pressCtrlK = () =>
	act(() => {
		fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
	});

it("opens once its code arrives when a second press comes while it loads, and closes on a press after", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
	);
	renderRouteAtWithRouter("/settings");
	await screen.findByRole("button", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT);

	pressCtrlK();
	// A render passes between the presses, so the second press sees the palette as open.
	const rendered = deferred();
	requestAnimationFrame(() => rendered.resolve());
	await rendered.promise;
	pressCtrlK();
	expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull();

	const { resolve } = await arrival;
	resolve();
	await expect(
		screen.findByRole("dialog", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
	).resolves.not.toBeNull();

	pressCtrlK();
	await waitFor(() =>
		expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull(),
	);
});
