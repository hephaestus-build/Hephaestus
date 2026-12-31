import { screen, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeEach, expect, it, vi } from "vitest";

import type { Tool } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { boardInsights, boards } from "@/stories/figjam-boards";
import { ObserverStub } from "@/test/observers";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const figma = {
	key: "FIGMA",
	name: "FigJam",
	connected: false,
	activities: [],
	placeKinds: [],
	types: [],
} satisfies Partial<Wire<Tool>>;

/** The queries that the page sent for its list. */
function serveBoards() {
	const lists: URLSearchParams[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		// No conversation yet: the header's conversation entry reads it on a workspace page.
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/tools", () => HttpResponse.json([figma])),
		http.get("*/workspaces/acme/work/figma/insights", () => HttpResponse.json(boardInsights)),
		http.get("*/workspaces/acme/work/figma/boards", ({ request }) => {
			lists.push(new URL(request.url).searchParams);
			return HttpResponse.json({ content: boards });
		}),
	);
	return lists;
}

// The end of a list asks for the next page as it scrolls into view, which jsdom cannot report.
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

it.each(["yours", "workspace"])("lists the reader's own boards in %s", async (view) => {
	const lists = serveBoards();
	renderRouteAtWithRouter(`/w/acme/work?view=${view}&tool=figma`);

	const table = await screen.findByRole("table", { name: "Boards" }, ROUTE_RENDER_WAIT);
	within(table).getByRole("link", { name: /Closed stops: what riders need/u });
	expect(lists.at(-1)?.has("from")).toBe(true);
	// The read refuses a person.
	expect(lists.at(-1)?.has("person")).toBe(false);
});

it("never shows the reader's boards as those of another person", async () => {
	const lists = serveBoards();
	server.use(http.get("*/workspaces/acme/people*", () => HttpResponse.json({ content: [] })));
	renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=figma&person=member.7");

	await screen.findByText("Boards are private", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("table", { name: "Boards" })).toBeNull();
	expect(lists).toStrictEqual([]);
});
