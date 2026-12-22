import { screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import type { TeamVersionContent } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred, nextFrame } from "@/test/async";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAtWithRouter } from "@/test/router-harness";

const TEAM = "7a000000-0000-4000-8000-000000000001";
const VERSION = "3b000000-0000-4000-8000-000000000001";
const SNAPSHOT = "5a000000-0000-4000-8000-000000000001";
const OTHER_SNAPSHOT = "5a000000-0000-4000-8000-000000000002";
const CITED_PLACE = `?element=${encodeURIComponent(`${OTHER_SNAPSHOT}:12:40`)}`;
const PAGE = `/w/acme/team-projects/${TEAM}/versions/${VERSION}`;
const READ = `*/workspaces/acme/team-projects/${TEAM}/versions/${VERSION}`;

beforeAll(async () => loadRouteCode(PAGE), ROUTE_RENDER_WAIT.timeout);

const version = {
	available: true,
	itemId: 501,
	number: 1,
	submittedAt: "2026-12-01T09:00:00Z",
	title: "Journey map",
	versionId: VERSION,
};

/** Both snapshots name an element `12:40`: an element id says nothing without its snapshot. */
const content = {
	version,
	snapshots: [
		{
			snapshotId: SNAPSHOT,
			document: "{}",
			elements: [
				{ elementId: "12:40", kind: "figma.sticky", label: "Sticky note", text: "Ask the kiosk" },
			],
			leftOut: [{ code: "HIDDEN", count: 1 }],
		},
		{
			snapshotId: OTHER_SNAPSHOT,
			document: "{}",
			elements: [
				{ elementId: "12:40", kind: "figma.sticky", label: "Sticky note", text: "Ask the depot" },
			],
			leftOut: [
				{ code: "HIDDEN", count: 2 },
				{ code: "NOT_CAPTURED", count: 1 },
			],
		},
	],
} satisfies Wire<TeamVersionContent>;

const notFound = () => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });

beforeEach(() => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/conversation", notFound),
		http.get(READ, () => HttpResponse.json(content)),
	);
});

describe("one submitted version", () => {
	it("opens at the cited element of the cited snapshot", async ({ onTestFinished }) => {
		const scrolledTo: string[] = [];
		const scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
			this: Element,
		) {
			scrolledTo.push(this.textContent);
		});
		onTestFinished(() => scroll.mockRestore());
		renderRouteAtWithRouter(`${PAGE}${CITED_PLACE}`);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "\u2068Journey map\u2069, version 1" },
			ROUTE_RENDER_WAIT,
		);
		const cited = screen.getByText("Linked place").closest("[role=listitem]");
		expect(cited?.textContent).toContain("Ask the depot");
		await waitFor(() => expect(document.activeElement).toBe(cited));
		expect(scrolledTo).toStrictEqual(["Linked placeAsk the depot"]);
		screen.getByText("Ask the kiosk");
	});

	it("leaves focus where the reader put it while the version loaded", async () => {
		const loaded = deferred();
		server.use(
			http.get(READ, async () => {
				await loaded.promise;
				return HttpResponse.json(content);
			}),
		);
		renderRouteAtWithRouter(`${PAGE}${CITED_PLACE}`);
		const teamLink = await screen.findByRole(
			"link",
			{ name: "Back to the team" },
			ROUTE_RENDER_WAIT,
		);
		teamLink.focus();
		loaded.resolve();

		await screen.findByText("Linked place", {}, ROUTE_RENDER_WAIT);
		await nextFrame();
		expect(document.activeElement).toBe(teamLink);
	});

	it("does not move focus to a cited place that the restored scroll position left off screen", async ({
		onTestFinished,
	}) => {
		const place = vi
			.spyOn(Element.prototype, "getBoundingClientRect")
			.mockReturnValue(new DOMRect(0, window.innerHeight + 100, 300, 40));
		onTestFinished(() => place.mockRestore());
		renderRouteAtWithRouter(`${PAGE}${CITED_PLACE}`);

		const label = await screen.findByText("Linked place", {}, ROUTE_RENDER_WAIT);
		await nextFrame();
		expect(document.activeElement).not.toBe(label.closest("[role=listitem]"));
	});

	it("says what the capture left out, over both snapshots", async () => {
		renderRouteAtWithRouter(PAGE);

		await screen.findByText(
			"Not in this version: 3 hidden layers and 1 item that Hephaestus cannot read.",
			{},
			ROUTE_RENDER_WAIT,
		);
	});

	it("shows no content and no title of a version that has ended", async () => {
		server.use(
			http.get(READ, () =>
				HttpResponse.json({
					version: { ...version, available: false, title: undefined },
					snapshots: [],
				}),
			),
		);
		renderRouteAtWithRouter(PAGE);

		await screen.findByText(/Evidence no longer available/u, {}, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { level: 1, name: "Version 1" });
		expect(document.body.textContent).not.toContain("Journey map");
	});

	it.each([
		{ who: "a reader whom the server refuses", path: PAGE },
		{ who: "an address that names no version", path: `/w/acme/team-projects/${TEAM}/versions/x` },
	])("is not found for $who", async ({ path }) => {
		server.use(http.get(READ, notFound));
		renderRouteAtWithRouter(path);

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
	});
});
