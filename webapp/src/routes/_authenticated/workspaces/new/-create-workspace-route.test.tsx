import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { IntegrationCatalogEntry, Workspace, WorkspaceProviders } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { exampleWireReference } from "@/stories/integrations/test-data";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const SETUP = "/w/design-studio/admin/setup";

beforeAll(async () => loadRouteCode("/workspaces/new", SETUP), ROUTE_RENDER_WAIT.timeout);

function serveProviders(providers: WorkspaceProviders) {
	server.use(
		http.get("*/workspaces/providers", () => HttpResponse.json(providers)),
		http.get("*/workspaces", () => HttpResponse.json([])),
	);
}

function offer(kind: string, displayName: string): Wire<IntegrationCatalogEntry> {
	return {
		kind,
		displayName,
		reference: exampleWireReference({ provider: kind, kind: "tool", id: kind, title: displayName }),
		severalConnections: kind === "GITHUB" || kind === "GITLAB",
		nextAction: "CONNECT",
		managedAtProvider: false,
		credentialsStored: false,
	};
}

/** The server after the first step: the workspace exists and has no connection. */
function serveNewWorkspace() {
	const listed = workspaceListItem("design-studio", { displayName: "Design studio" });
	const workspace = {
		...listed,
		hasRoster: false,
		hasScmIdentity: false,
		ownActivitySources: [],
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		updatedAt: listed.createdAt,
	} satisfies Workspace;
	const created: unknown[] = [];
	server.use(
		http.post("*/workspaces/providers/without-source", async ({ request }) => {
			created.push(await request.json());
			return HttpResponse.json(workspace, { status: 201 });
		}),
		http.get("*/workspaces", () => HttpResponse.json(created.length > 0 ? [listed] : [])),
		http.get("*/workspaces/design-studio", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/design-studio/members/me", () =>
			HttpResponse.json(ownMembership("OWNER")),
		),
		http.get("*/workspaces/design-studio/connections/catalog", () =>
			HttpResponse.json([offer("GITHUB", "GitHub"), offer("SLACK", "Slack")]),
		),
		http.get("*/workspaces/design-studio/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/design-studio/members/join-link", () => HttpResponse.json({})),
	);
	return { created };
}

describe("creating a workspace", () => {
	it("creates the workspace from its name, then connects tools and adds people in it", async () => {
		const user = userEvent.setup();
		serveProviders({ creationPolicy: "SELF_SERVICE", available: [] });
		const { created } = serveNewWorkspace();
		const { router } = renderRouteAtWithRouter("/workspaces/new");

		await user.type(
			await screen.findByRole("textbox", { name: "Display name" }, ROUTE_RENDER_WAIT),
			"Design studio",
		);
		await user.click(
			within(screen.getByRole("main")).getByRole("button", { name: "Create workspace" }),
		);

		// Step two is a page of the workspace, so a person who leaves here finds it again.
		await screen.findByRole("heading", { name: "Design studio", level: 1 }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe(SETUP);
		expect(created).toStrictEqual([
			{ displayName: "Design studio", workspaceSlug: "design-studio" },
		]);
		await user.click(await screen.findByRole("link", { name: "Add organization to GitHub" }));
		await waitFor(() => expect(router.state.location.search.detail).toBe("add:GITHUB"));
		await screen.findByRole("dialog", { name: "Add organization" });
		await user.keyboard("{Escape}");
		await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());

		await user.click(screen.getByRole("link", { name: "Continue" }));
		const heading = await screen.findByRole("heading", { name: "Invite people" });
		expect(router.state.location.search.step).toBe("people");
		expect(document.activeElement).toBe(
			screen.getByRole("heading", { name: "Design studio", level: 1 }),
		);
		expect(heading).toBeDefined();
		await screen.findByRole("button", { name: "Create invitation link" });

		await user.click(screen.getByRole("link", { name: "Back" }));
		await screen.findByRole("link", { name: "Connect Slack" });
		await user.click(screen.getByRole("link", { name: "Continue" }));
		const open = await screen.findByRole("link", { name: "Open workspace" });
		expect(open.getAttribute("href")).toBe("/w/design-studio");
	});

	it("offers no form where only an instance admin creates workspaces", async () => {
		serveProviders({ creationPolicy: "ADMIN_ONLY", available: [] });
		server.use(
			http.get("*/user", () =>
				HttpResponse.json({ ...currentUser, appRole: "USER", roles: ["ROLE_USER"] }),
			),
		);
		renderRouteAtWithRouter("/workspaces/new");

		await screen.findByText("Only instance admins can create workspaces", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("textbox")).toBeNull();
	});

	it("offers a retry when the server does not say who may create a workspace", async () => {
		const user = userEvent.setup();
		server.use(
			http.get("*/workspaces/providers", () => HttpResponse.json({ status: 503 }, { status: 503 })),
			http.get("*/workspaces", () => HttpResponse.json([])),
		);
		renderRouteAtWithRouter("/workspaces/new");

		await screen.findByText(
			"Couldn’t check whether you can create a workspace",
			{},
			ROUTE_RENDER_WAIT,
		);
		serveProviders({ creationPolicy: "SELF_SERVICE", available: [] });
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("textbox", { name: "Display name" });
		expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Create workspace" }));
	});
});
