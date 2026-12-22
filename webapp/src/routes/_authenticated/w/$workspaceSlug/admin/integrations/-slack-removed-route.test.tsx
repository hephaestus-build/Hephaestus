import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";

import type { IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PAGE = "/w/acme/admin/integrations/slack";

beforeAll(async () => loadRouteCode(PAGE), ROUTE_RENDER_WAIT.timeout);

vi.mock("@/areas/connections/hooks/use-sync-events", () => ({ useSyncEvents: () => false }));

const removed: Wire<IntegrationCatalogEntry> = {
	kind: "SLACK",
	displayName: "Slack",
	connected: false,
	connectable: true,
	appInstallation: false,
	credentialsStored: false,
	connectionId: 7,
	connectionState: "UNINSTALLED",
	connectionEtag: '"4"',
	eraseAfter: "2026-12-29T12:00:00Z",
};

function mockSlackPage(readEntry: () => Wire<IntegrationCatalogEntry>) {
	const listed = workspaceListItem("acme");
	const workspace = {
		...listed,
		publicActivityEnabled: false,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		teamMentorEnabled: false,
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
		http.get("*/workspaces/:workspaceSlug/connections/7/provider-repairs", () =>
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
		await user.click(screen.getByRole("button", { name: "Erase now" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Erase Slack data now?" });
		expect(requests).toStrictEqual([]);
		await user.click(within(dialog).getByRole("button", { name: "Erase Slack data" }));

		await waitFor(() => expect(screen.queryByText(/^Slack data is erased on /u)).toBeNull());
		expect(requests).toStrictEqual(['"4"']);
		screen.getByRole("button", { name: "Connect Slack workspace" });
	});

	it("shows the date without an erasure when Slack is off on the instance", async () => {
		mockSlackPage(() => ({ ...removed, connectable: false }));
		renderRouteAt(PAGE);

		await screen.findByText(
			"Slack data is erased on 29 December 2026",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("button", { name: "Erase now" })).toBeNull();
	});
});
