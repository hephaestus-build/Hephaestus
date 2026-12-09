import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { HostGrant } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings"), ROUTE_RENDER_WAIT.timeout);

// Far ahead, so no grant ends while a test runs.
const ISSUED = "2026-12-03T10:00:00.000Z";
const EXPIRES = "2999-12-03T11:00:00.000Z";
const grants: Wire<HostGrant>[] = [
	{
		grantId: "grant-maple",
		hostKind: "FIGJAM",
		team: { id: "team-maple", name: "Team Maple" },
		workspace: { name: "Project Week", slug: "project-week" },
		issuedAt: ISSUED,
		expiresAt: EXPIRES,
	},
	{
		grantId: "grant-birch",
		hostKind: "FIGMA_DESIGN",
		team: { id: "team-birch", name: "Team Birch" },
		workspace: { name: "Project Week", slug: "project-week" },
		issuedAt: ISSUED,
		expiresAt: EXPIRES,
	},
];

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

async function editorsList(): Promise<HTMLElement> {
	return screen.findByRole("list", { name: "Connected editors" }, ROUTE_RENDER_WAIT);
}

describe("connected editors on the settings page", () => {
	it("lists each grant the server returns with its team project and workspace", async () => {
		server.use(http.get("*/user/host-grants", () => HttpResponse.json(grants)));
		renderRouteAt("/settings");
		const list = await editorsList();

		const row = within(list).getByRole("listitem", {
			name: "Figma plugin in FigJam for Team Maple",
		});
		within(row).getByText(/Project Week · connected/u);
		expect(within(list).getAllByRole("listitem")).toHaveLength(2);
	});

	it("revokes one grant and reads the list again", async () => {
		const revoked: string[] = [];
		server.use(
			http.get("*/user/host-grants", () => HttpResponse.json(grants), { once: true }),
			http.get("*/user/host-grants", () =>
				HttpResponse.json(grants.filter((grant) => grant.grantId !== "grant-maple")),
			),
			http.delete("*/user/host-grants/:grantId", ({ params }) => {
				revoked.push(String(params.grantId));
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/settings");
		const list = await editorsList();

		fireEvent.click(
			within(list).getByRole("button", { name: "Revoke Figma plugin in FigJam for Team Maple" }),
		);

		await waitFor(() =>
			expect(
				within(list).queryByRole("listitem", { name: "Figma plugin in FigJam for Team Maple" }),
			).toBeNull(),
		);
		expect(revoked).toStrictEqual(["grant-maple"]);
		await screen.findByText("Editor disconnected");
	});

	it("reads the list again and says so when the grant had already ended", async () => {
		server.use(
			http.get("*/user/host-grants", () => HttpResponse.json(grants), { once: true }),
			http.get("*/user/host-grants", () => HttpResponse.json([])),
			http.delete("*/user/host-grants/:grantId", () =>
				HttpResponse.json(
					{
						status: 404,
						title: "Not Found",
						detail: "This editor connection is not available.",
						type: problemType("grant-unavailable"),
					},
					{ status: 404 },
				),
			),
		);
		renderRouteAt("/settings");
		const list = await editorsList();

		fireEvent.click(
			within(list).getByRole("button", { name: "Revoke Figma plugin in FigJam for Team Maple" }),
		);

		await screen.findByText("That editor was already disconnected");
		await screen.findByText("No editor is connected.");
		expect(screen.queryByText(/could not disconnect that editor/u)).toBeNull();
	});

	it("keeps the loaded list when a revoke fails and the read after it fails too", async () => {
		server.use(
			http.get("*/user/host-grants", () => HttpResponse.json(grants), { once: true }),
			http.get("*/user/host-grants", () =>
				HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
			),
			http.delete("*/user/host-grants/:grantId", () =>
				HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
			),
		);
		renderRouteAt("/settings");
		const list = await editorsList();

		fireEvent.click(
			within(list).getByRole("button", { name: "Revoke Figma plugin in FigJam for Team Maple" }),
		);

		await screen.findByText("We could not disconnect that editor. Try again.");
		await screen.findByText("We could not refresh your connected editors");
		expect(
			within(await editorsList())
				.getAllByRole("listitem")
				.map((row) => row.getAttribute("aria-label")),
		).toStrictEqual([
			"Figma plugin in FigJam for Team Maple",
			"Figma plugin in Figma Design for Team Birch",
		]);
	});

	it("drops a revoked grant at once and offers a retry when the read after it fails", async () => {
		server.use(
			http.get("*/user/host-grants", () => HttpResponse.json(grants), { once: true }),
			http.get("*/user/host-grants", () =>
				HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
			),
			http.delete("*/user/host-grants/:grantId", () => new HttpResponse(null, { status: 204 })),
		);
		renderRouteAt("/settings");
		const list = await editorsList();

		fireEvent.click(
			within(list).getByRole("button", { name: "Revoke Figma plugin in FigJam for Team Maple" }),
		);

		await screen.findByText("We could not refresh your connected editors");
		expect(
			within(await editorsList())
				.getAllByRole("listitem")
				.map((row) => row.getAttribute("aria-label")),
		).toStrictEqual(["Figma plugin in Figma Design for Team Birch"]);
		expect(
			screen.queryByRole("button", { name: "Revoke Figma plugin in FigJam for Team Maple" }),
		).toBeNull();
	});

	it("holds every row whose revoke is still in flight", async () => {
		const deletion = deferred();
		server.use(
			http.get("*/user/host-grants", () => HttpResponse.json(grants)),
			http.delete("*/user/host-grants/:grantId", async () => {
				await deletion.promise;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/settings");
		const list = await editorsList();
		const maple = within(list).getByRole("button", {
			name: "Revoke Figma plugin in FigJam for Team Maple",
		});
		const birch = within(list).getByRole("button", {
			name: "Revoke Figma plugin in Figma Design for Team Birch",
		});

		fireEvent.click(maple);
		await waitFor(() => expect(maple.getAttribute("aria-disabled")).toBe("true"));
		fireEvent.click(birch);

		await waitFor(() => expect(birch.getAttribute("aria-disabled")).toBe("true"));
		expect(maple.getAttribute("aria-disabled")).toBe("true");
		deletion.resolve();
		// Both revokes end while the page is mounted: a toast raised after the test has no region.
		await waitFor(() => expect(screen.getAllByText("Editor disconnected")).toHaveLength(2));
	});

	it("shows the error with a retry when the list does not load", async () => {
		server.use(
			http.get("*/user/host-grants", () =>
				HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
			),
		);
		renderRouteAt("/settings");

		await screen.findByText(
			"We could not load your connected editors",
			undefined,
			ROUTE_RENDER_WAIT,
		);
	});

	it("keeps its Retry pending until the list reads again, and a second press reads nothing", async () => {
		server.use(
			http.get("*/user/host-grants", () =>
				HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
			),
		);
		renderRouteAt("/settings");
		await screen.findByText(
			"We could not load your connected editors",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		let reads = 0;
		const held = deferred();
		server.use(
			http.get("*/user/host-grants", async () => {
				reads += 1;
				await held.promise;
				return HttpResponse.json(grants);
			}),
		);

		fireEvent.click(screen.getByRole("button", { name: "Retry" }));
		const retrying = await screen.findByRole("button", { name: "Retrying…" });
		expect(retrying.getAttribute("aria-disabled")).toBe("true");
		fireEvent.click(retrying);
		expect(reads).toBe(1);

		held.resolve();
		const list = await editorsList();
		expect(within(list).getAllByRole("listitem")).toHaveLength(grants.length);
	});
});
