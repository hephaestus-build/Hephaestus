import { screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import type { IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { testReadRetry } from "@/test/read-retry";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const SLUG = "intro-course";
const OUTLINE_PAGE = `/w/${SLUG}/admin/integrations/outline`;
const SLACK_PAGE = `/w/${SLUG}/admin/integrations/slack`;
const OVERVIEW_PAGE = `/w/${SLUG}/admin/integrations`;

beforeAll(
	async () => loadRouteCode(OUTLINE_PAGE, SLACK_PAGE, OVERVIEW_PAGE),
	ROUTE_RENDER_WAIT.timeout,
);

function entry(
	kind: IntegrationCatalogEntry["kind"],
	displayName: string,
	enabled: boolean,
): IntegrationCatalogEntry {
	return {
		kind,
		reference: exampleReference({ provider: kind, kind: "tool", id: "7", title: displayName }),
		displayName,
		...(enabled
			? { nextAction: "CONNECT" }
			: { nextAction: "NONE", noActionReason: "NOT_ENABLED" }),
		managedAtProvider: false,
		credentialsStored: false,
	};
}

/** An admin of a workspace with no connection, on an instance whose catalog is `catalog`. */
function serveWorkspace(catalog: IntegrationCatalogEntry[]) {
	const listed = workspaceListItem(SLUG);
	const workspace = {
		...listed,
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		publicActivityEnabled: false,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		updatedAt: listed.createdAt,
	} satisfies Workspace;
	const connects: unknown[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([listed])),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json(catalog)),
		http.get("*/workspaces/:workspaceSlug/connections", () => HttpResponse.json([])),
		http.post("*/workspaces/:workspaceSlug/connections", async ({ request }) => {
			connects.push(await request.json());
			return HttpResponse.json({}, { status: 400 });
		}),
	);
	return { connects };
}

testReadRetry({
	path: OVERVIEW_PAGE,
	endpoint: "*/workspaces/:workspaceSlug/connections/catalog",
	heading: "Integrations",
	loaded: { role: "heading", name: /Outline/u },
	refusalTitle: "You do not have access to the integration catalog",
	prepare: () => {
		serveWorkspace([]);
	},
	success: () => HttpResponse.json([entry("OUTLINE", "Outline", true)]),
});

describe("an integration this instance has not enabled", () => {
	it("offers no Outline connect form, and says the instance has not enabled Outline", async () => {
		const { connects } = serveWorkspace([entry("OUTLINE", "Outline", false)]);
		renderRouteAt(OUTLINE_PAGE);

		await screen.findByText(
			"Outline is not enabled on this instance",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByLabelText(/server url/iu)).toBeNull();
		expect(screen.queryByRole("button", { name: "Connect Outline" })).toBeNull();
		expect(connects).toStrictEqual([]);
	});

	it("offers the Outline connect form when the instance has enabled Outline", async () => {
		serveWorkspace([entry("OUTLINE", "Outline", true)]);
		renderRouteAt(OUTLINE_PAGE);

		await screen.findByLabelText(/server url/iu, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Outline is not enabled on this instance")).toBeNull();
	});

	it("offers no Slack install, and says the instance has not enabled Slack", async () => {
		serveWorkspace([entry("SLACK", "Slack", false)]);
		renderRouteAt(SLACK_PAGE);

		await screen.findByText("Slack is not enabled on this instance", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /connect slack workspace/iu })).toBeNull();
	});

	it.each([
		["SLACK", "Slack", "MESSAGING", SLACK_PAGE, "RECONNECT"],
		["OUTLINE", "Outline", "DOCUMENTATION", OUTLINE_PAGE, "REPLACE_TOKEN"],
	] as const)(
		"offers no action on a %s connection from before the instance turned it off, and says who can enable it",
		async (kind, displayName, family, page, action) => {
			const problem = { type: "CREDENTIAL_REFUSED", action };
			serveWorkspace([
				{
					...entry(kind, displayName, false),
					credentialsStored: true,
					connectionId: 7,
					connectionState: "ACTIVE",
					connectionEtag: '"4"',
					problem,
				},
			]);
			const at = "2026-11-10T14:05:00Z";
			server.use(
				http.get("*/workspaces/:workspaceSlug/connections", () =>
					HttpResponse.json([
						{
							id: 7,
							kind,
							reference: exampleReference({
								provider: kind,
								kind: "tool",
								id: "7",
								title: displayName,
							}),
							family,
							state: "ACTIVE",
							etag: '"4"',
							createdAt: at,
							updatedAt: at,
							problem,
						},
					]),
				),
				http.get("*/workspaces/:workspaceSlug/connections/7/sync", () =>
					HttpResponse.json({
						connectionId: 7,
						connectionState: "ACTIVE",
						kind,
						reference: exampleReference({
							provider: kind,
							kind: "tool",
							id: "7",
							title: displayName,
						}),
						health: "DEGRADED",
						resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
						backfillSupported: false,
						freshness: "NEVER",
					}),
				),
				http.get("*/workspaces/:workspaceSlug/connections/7/sync/resources", () =>
					HttpResponse.json([]),
				),
				http.get("*/workspaces/:workspaceSlug/connections/7/sync/jobs", () =>
					HttpResponse.json({ content: [], totalPages: 0 }),
				),
				http.get("*/workspaces/:workspaceSlug/connections/7/provider-resource-cleanup", () =>
					HttpResponse.json([]),
				),
			);
			renderRouteAt(page);

			await screen.findByText(
				`${displayName} is not enabled on this instance`,
				undefined,
				ROUTE_RENDER_WAIT,
			);
			await screen.findByRole("heading", { name: /sync state$/iu });
			expect(
				screen.queryByRole("button", {
					name: /connect|replace|sync now|add channel|add collection/iu,
				}),
			).toBeNull();
			expect(screen.queryByText(/^Connect Slack/u)).toBeNull();
			screen.getByText(/the connection can be repaired after/iu);
			expect(screen.getAllByText(/instance operator/iu)).toHaveLength(1);
			expect(screen.queryByText(/enter a new key|reconnect slack to/iu)).toBeNull();
		},
	);

	it("says so on the overview card instead of linking to a connect page", async () => {
		serveWorkspace([entry("OUTLINE", "Outline", false), entry("SLACK", "Slack", true)]);
		renderRouteAt(OVERVIEW_PAGE);

		await screen.findByText(/^not enabled on this instance/iu, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: /^connect outline/iu })).toBeNull();
		screen.getByRole("link", { name: /^connect slack/iu });
	});
});
