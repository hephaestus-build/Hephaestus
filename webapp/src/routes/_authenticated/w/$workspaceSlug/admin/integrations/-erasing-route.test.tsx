import { act, screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import type { IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { connectionsOf } from "@/test/connections";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PAGES = "/w/acme/admin/integrations";
const LEVEL = `${PAGES}?detail=connection%3A7`;
const STILL_ERASING = /^Hephaestus is still erasing the data/u;

beforeAll(async () => loadRouteCode(PAGES), ROUTE_RENDER_WAIT.timeout);

function erasing(kind: string, displayName: string): Wire<IntegrationCatalogEntry> {
	return {
		kind,
		reference: exampleReference({ provider: kind, kind: "tool", id: "7", title: displayName }),
		displayName,
		severalConnections: kind === "GITHUB" || kind === "GITLAB",
		nextAction: "NONE",
		noActionReason: "ERASING",
		managedAtProvider: false,
		credentialsStored: false,
		connectionId: 7,
		connectionState: "DISCONNECTED",
	};
}

function serve(readEntry: () => Wire<IntegrationCatalogEntry>) {
	const listed = workspaceListItem("acme");
	const workspace = {
		...listed,
		kind: "GITLAB",
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		updatedAt: listed.createdAt,
	} satisfies Workspace;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([listed])),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections", () =>
			// The list names ended connections too.
			HttpResponse.json(connectionsOf([readEntry()])),
		),
		http.get("*/workspaces/:workspaceSlug/repositories", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () =>
			HttpResponse.json([readEntry()]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/provider-resource-cleanup", () =>
			HttpResponse.json([]),
		),
	);
}

describe("an ended connection whose data is not erased yet", () => {
	afterEach(() => {
		vi.useRealTimers();
	});

	it("offers no connection in the list", async () => {
		serve(() => erasing("OUTLINE", "Outline"));
		renderRouteAt(PAGES);

		await screen.findByText("Deleting data", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /connect/iu })).toBeNull();
		expect(screen.queryByRole("link", { name: /connect/iu })).toBeNull();
	});

	it.each([
		["SLACK", "Slack"],
		["OUTLINE", "Outline"],
		["GITLAB", "GitLab"],
	])("offers no connection in the level of %s", async (kind, displayName) => {
		serve(() => erasing(kind, displayName));
		renderRouteAt(LEVEL);

		await screen.findByText(STILL_ERASING, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /connect/iu })).toBeNull();
		expect(screen.queryByRole("link", { name: /connect/iu })).toBeNull();
		expect(screen.queryByLabelText(/server url|access token/iu)).toBeNull();
	});

	it("offers the connection once the data is erased, without a reload", async () => {
		vi.useFakeTimers({ toFake: ["setInterval", "clearInterval"] });
		let entry = erasing("SLACK", "Slack");
		serve(() => entry);
		renderRouteAt(LEVEL);
		await screen.findByText(STILL_ERASING, undefined, ROUTE_RENDER_WAIT);

		entry = { ...entry, nextAction: "CONNECT", noActionReason: undefined };
		await act(async () => vi.advanceTimersByTimeAsync(60_000));

		await screen.findByRole("button", { name: "Connect Slack workspace" });
		expect(screen.queryByText(STILL_ERASING)).toBeNull();
	});
});
