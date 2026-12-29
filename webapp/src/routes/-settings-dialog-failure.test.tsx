import { screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/about"), ROUTE_RENDER_WAIT.timeout);

// The settings fail the moment they render, as code that a deploy replaced does.
vi.mock("./-settings/SettingsContainer", () => ({
	default: () => {
		throw new Error("The code of the settings did not load");
	},
}));

it("says once that the settings did not open, and stays on the page", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
	);
	const { router } = renderRouteAtWithRouter("/about?settings=account");

	await screen.findByText("We could not open the settings.", undefined, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(router.state.location.search).not.toHaveProperty("settings"));
	expect(router.state.location.pathname).toBe("/about");
	expect(screen.getAllByText("We could not open the settings.")).toHaveLength(1);
});
