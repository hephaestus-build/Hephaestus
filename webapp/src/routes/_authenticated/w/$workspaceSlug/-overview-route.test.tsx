import { screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";

import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/w/acme/overview", "/w/acme/practices"),
	ROUTE_RENDER_WAIT.timeout,
);

beforeEach(() => {
	server.use(
		...workspaceHandlers(),
		http.get("*/user", () => HttpResponse.json({ ...currentUser, appRole: "APP_USER" })),
		http.get("*/workspaces/acme/conversation", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: false })]),
		),
		...workspaceHandlers(),
	);
});

it("refuses a member before requesting any admin overview reads", async () => {
	const read = vi.fn(() => new HttpResponse(null, { status: 403 }));
	server.use(
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/overview", read),
		http.get("*/workspaces/acme/practices/reviews/overview", read),
		http.get("*/workspaces/acme/practices/reviews/queue", read),
		http.get("*/workspaces/acme/llm/usage", read),
		http.get("*/workspaces/acme/connections/catalog", read),
	);
	const { router } = renderRouteAtWithRouter("/w/acme/overview");
	await waitFor(
		() => expect(router.state.location.pathname).toBe("/w/acme/work"),
		ROUTE_RENDER_WAIT,
	);
	expect(read).not.toHaveBeenCalled();
});

it("keeps a known connection fault when another read fails", async () => {
	server.use(
		http.get(
			"*/workspaces/acme/practices/reviews/overview",
			() => new HttpResponse(null, { status: 503 }),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get("*/workspaces/acme/overview", () =>
			HttpResponse.json({
				checkedAt: "2026-12-28T08:02:00Z",
				feedback: { paused: true, automatic: true, onRequest: false, workCopyEnabled: true },
				integrations: {
					connected: [],
					faults: [
						{
							tool: "GITHUB",
							cause: "PROVIDER_SUSPENDED",
							action: "RESTORE_AT_PROVIDER",
							openedAt: "2026-12-27T13:05:00Z",
						},
					],
				},
			}),
		),
	);
	renderRouteAtWithRouter("/w/acme/overview");
	const link = await screen.findByText("Open GitHub", undefined, ROUTE_RENDER_WAIT);
	expect(link.closest("a")?.getAttribute("href")).toBe("/w/acme/integrations/github");
	expect(screen.getByText("Feedback outside Hephaestus is stopped.")).not.toBeNull();
	await screen.findByText("We could not load review activity", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("region", { name: "The queue" })).not.toBeNull();
	expect(screen.queryByText("Nothing needs an admin")).toBeNull();
	await expect(screen.findByRole("heading", { name: "Setup summary" })).resolves.not.toBeNull();
});
