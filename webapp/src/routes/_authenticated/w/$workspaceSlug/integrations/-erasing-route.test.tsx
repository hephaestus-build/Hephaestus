import { act, screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import type { IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PAGES = "/w/acme/integrations";
const STILL_ERASING = /^Hephaestus is still erasing the data/u;

beforeAll(
	async () => loadRouteCode(PAGES, `${PAGES}/slack`, `${PAGES}/outline`, `${PAGES}/gitlab`),
	ROUTE_RENDER_WAIT.timeout,
);

beforeEach(() => {
	server.use(
		...new ConversationFake("acme").handlers(),
		...new ConversationFake("intro-course").handlers(),
	);
});

function erasing(kind: string, displayName: string): IntegrationCatalogEntry {
	return {
		kind,
		displayName,
		nextAction: "NONE",
		noActionReason: "ERASING",
		managedAtProvider: false,
		credentialsStored: false,
		connectionId: 7,
		connectionState: "DISCONNECTED",
	};
}

function serve(readEntry: () => IntegrationCatalogEntry) {
	const listed = workspaceListItem("acme", { providerType: "GITLAB" });
	const workspace = {
		...listed,
		kind: "GITLAB",
		publicActivityEnabled: false,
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
		http.get("*/workspaces/:workspaceSlug/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/repositories", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () =>
			HttpResponse.json([readEntry()]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/latest-posts", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/notices", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/connections/7/provider-resource-cleanup", () =>
			HttpResponse.json([]),
		),
	);
}

describe("an ended connection whose data is not erased yet", () => {
	afterEach(() => {
		vi.useRealTimers();
	});

	it.each([
		["the overview", PAGES, "OUTLINE", "Outline", /^Data deletion is still in progress/u],
		["Slack", `${PAGES}/slack`, "SLACK", "Slack", STILL_ERASING],
		["Outline", `${PAGES}/outline`, "OUTLINE", "Outline", STILL_ERASING],
		["GitLab", `${PAGES}/gitlab`, "GITLAB", "GitLab", STILL_ERASING],
	] as const)(
		"offers no connection on the page of %s",
		async (_page, path, kind, displayName, notice) => {
			serve(() => erasing(kind, displayName));
			renderRouteAt(path);

			await screen.findByText(notice, undefined, ROUTE_RENDER_WAIT);
			expect(screen.queryByRole("button", { name: /connect/iu })).toBeNull();
			expect(screen.queryByRole("link", { name: /connect/iu })).toBeNull();
			expect(screen.queryByLabelText(/server url|access token/iu)).toBeNull();
		},
	);

	it("offers the connection once the data is erased, without a reload", async () => {
		vi.useFakeTimers({ toFake: ["setInterval", "clearInterval"] });
		let entry = erasing("SLACK", "Slack");
		serve(() => entry);
		renderRouteAt(`${PAGES}/slack`);
		await screen.findByText(STILL_ERASING, undefined, ROUTE_RENDER_WAIT);

		entry = { ...entry, nextAction: "CONNECT", noActionReason: undefined };
		await act(async () => vi.advanceTimersByTimeAsync(60_000));

		await screen.findByRole("button", { name: "Connect Slack workspace" });
		expect(screen.queryByText(STILL_ERASING)).toBeNull();
	});
});
