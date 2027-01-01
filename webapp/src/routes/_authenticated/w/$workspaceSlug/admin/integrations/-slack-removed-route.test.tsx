import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type { IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import { DISCONNECT_EFFECTS } from "@/areas/context/connections/admin/integrations/disconnect-fixtures";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { connectionsOf } from "@/test/connections";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PAGE = "/w/acme/admin/integrations?detail=connection%3A7";

beforeAll(async () => loadRouteCode(PAGE), ROUTE_RENDER_WAIT.timeout);

const removed: Wire<IntegrationCatalogEntry> = {
	kind: "SLACK",
	reference: exampleWireReference({ provider: "SLACK", kind: "tool", id: "7", title: "Slack" }),
	displayName: "Slack",
	severalConnections: false,
	nextAction: "CONNECT",
	managedAtProvider: false,
	credentialsStored: false,
	connectionId: 7,
	connectionState: "DISCONNECTED",
	connectionEtag: '"4"',
	disconnectEffects: { ...DISCONNECT_EFFECTS.SLACK, atProvider: [] },
	eraseAfter: "2026-12-29T12:00:00Z",
};

function mockSlackPage(readEntry: () => Wire<IntegrationCatalogEntry>) {
	const listed = workspaceListItem("acme");
	const workspace = {
		...listed,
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
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () =>
			HttpResponse.json([readEntry()]),
		),
		http.get("*/workspaces/:workspaceSlug/connections", () =>
			HttpResponse.json(connectionsOf([readEntry()])),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/provider-resource-cleanup", () =>
			HttpResponse.json([]),
		),
	);
}

describe("Slack removed in Slack", () => {
	it("shows the erasure date and erases the data only after a confirmation", async () => {
		let entry = removed;
		const requests: unknown[] = [];
		mockSlackPage(() => entry);
		server.use(
			http.delete("*/workspaces/acme/connections/7", ({ request }) => {
				requests.push(request.headers.get("If-Match"));
				entry = { ...removed, eraseAfter: undefined };
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt(PAGE);
		const user = userEvent.setup();

		await screen.findByText(
			"Slack data is erased on 29 December 2026",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		screen.getByRole("button", { name: "Connect Slack workspace" });
		await user.click(screen.getByRole("button", { name: "Erase now…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Erase Slack data now?" });
		expect(requests).toStrictEqual([]);
		await user.click(within(dialog).getByRole("button", { name: "Erase Slack data" }));

		await waitFor(() => expect(screen.queryByText(/^Slack data is erased on /u)).toBeNull());
		expect(requests).toStrictEqual(['"4"']);
		screen.getByRole("button", { name: "Connect Slack workspace" });
	});

	it("shows the date without an erasure when Slack is off on the instance", async () => {
		mockSlackPage(() => ({
			...removed,
			nextAction: "NONE",
			noActionReason: "NOT_ENABLED",
			disconnectEffects: undefined,
		}));
		renderRouteAt(PAGE);

		await screen.findByText(
			"Slack data is erased on 29 December 2026",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("button", { name: "Erase now…" })).toBeNull();
	});

	it("sends the current version with a second try after the server refuses the first", async () => {
		const refused = vi.spyOn(toast, "error");
		const requests: unknown[] = [];
		let etag = '"4"';
		mockSlackPage(() => ({ ...removed, connectionEtag: etag }));
		server.use(
			http.delete("*/workspaces/acme/connections/7", ({ request }) => {
				requests.push(request.headers.get("If-Match"));
				etag = '"5"';
				return HttpResponse.json({ detail: "The connection changed." }, { status: 412 });
			}),
		);
		renderRouteAt(PAGE);
		const user = userEvent.setup();

		for (const sent of [['"4"'], ['"4"', '"5"']]) {
			await user.click(
				await screen.findByRole("button", { name: "Erase now…" }, ROUTE_RENDER_WAIT),
			);
			await user.click(await screen.findByRole("button", { name: "Erase Slack data" }));
			await waitFor(() => expect(requests).toStrictEqual(sent));
		}
		expect(refused).toHaveBeenCalledWith("Couldn’t erase the Slack data", {
			description: "The connection changed.",
		});
	});
});
