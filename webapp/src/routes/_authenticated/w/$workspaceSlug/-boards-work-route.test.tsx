import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeEach, expect, it, vi } from "vitest";

import type { FigJamBoardPage, FigJamNoteNode, Tool } from "@/api/types.gen";
import { boardPage } from "@/integrations/figma/components/work-fixtures";
import { pullRequestDetail } from "@/integrations/github/components/work-fixtures";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { boardInsights, boards } from "@/stories/figjam-boards";
import { exampleWireReference } from "@/stories/integrations/test-data";
import { ObserverStub } from "@/test/observers";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const figma = {
	key: "FIGMA",
	name: "FigJam",
	connected: false,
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
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/tools", () => HttpResponse.json([figma])),
		http.get("*/workspaces/acme/work/figma/files", () => HttpResponse.json({ content: [] })),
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

	const table = await screen.findByRole("table", { name: "Designs" }, ROUTE_RENDER_WAIT);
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
	expect(screen.queryByRole("table", { name: "Designs" })).toBeNull();
	expect(lists).toStrictEqual([]);
});

const plan = "Try it with riders";
const note = (id: string, text: string, rest?: Partial<FigJamNoteNode>): FigJamNoteNode => ({
	kind: "NOTE",
	form: "sticky",
	id,
	text,
	...rest,
});
const stops = note("20:2", "Keep the stop.", { parentId: "20:1", authorName: "Mina Park" });

/** Two sections. The first holds a table, a connector and a section of its own. */
const plannedBoard = {
	...boardPage,
	board: {
		...boardPage.board,
		nodes: [
			{ kind: "SECTION", id: "20:1", name: plan },
			stops,
			note("20:3", "Ask on Thursday.", { parentId: "20:1", form: "shape" }),
			{
				kind: "CONNECTOR",
				id: "20:4",
				parentId: "20:1",
				text: "then",
				from: { kind: "ELEMENT", elementId: "20:2" },
				to: { kind: "ELEMENT", elementId: "20:3" },
			},
			{
				kind: "TABLE",
				id: "20:5",
				parentId: "20:1",
				rows: 2,
				columns: 2,
				headerRow: true,
				headerColumn: true,
				cells: [
					{ id: "20:6", row: 0, column: 0, text: "Stop" },
					{ id: "20:7", row: 0, column: 1, text: "Opens again" },
					{ id: "20:8", row: 1, column: 0, text: "Larch Pass" },
				],
			},
			note("20:9", "Call the operator.", { parentId: "20:1", cellId: "20:8" }),
			{ kind: "SECTION", id: "20:10", parentId: "20:1", name: "After the release" },
			note("20:11", "Count the closed stops.", { parentId: "20:10" }),
			{ kind: "SECTION", id: "21:1", name: "Parking lot" },
			note("21:2", "Paper maps", { parentId: "21:1" }),
			{ kind: "SECTION", id: "22:1", name: "Nothing here yet" },
		],
	},
} satisfies FigJamBoardPage;

const boardAddress = `/w/acme/work/items/${boardPage.work.item.id}?type=figma.board`;

function serveBoard() {
	serveBoards();
	server.use(
		http.get(`*/workspaces/acme/work/figma/boards/${boardPage.work.item.id}`, () =>
			HttpResponse.json(plannedBoard),
		),
	);
}

it("opens one section of a board with all that lies in it, and goes back to the whole board", async () => {
	serveBoard();
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter(boardAddress);
	await user.click(await screen.findByRole("link", { name: plan }, ROUTE_RENDER_WAIT));

	await waitFor(() => expect(screen.queryByText("Paper maps")).toBeNull());
	await screen.findByText("Keep the stop. → Ask on Thursday.: then", {}, ROUTE_RENDER_WAIT);
	screen.getByRole("columnheader", { name: "Opens again" });
	// The note that lies on a cell stays with its row.
	within(screen.getByRole("rowheader", { name: /Larch Pass/u })).getByText("Call the operator.");
	screen.getByRole("cell", { name: "Not sent" });
	screen.getByText("Count the closed stops.");

	await act(async () => router.history.back());
	await screen.findByText("Paper maps", {}, ROUTE_RENDER_WAIT);
});

it("opens one sticky note with its writer and the name of its section, without its neighbors", async () => {
	serveBoard();
	const user = userEvent.setup();
	renderRouteAtWithRouter(boardAddress);
	await user.click(
		await screen.findByRole("link", { name: /^Keep the stop\./u }, ROUTE_RENDER_WAIT),
	);

	await waitFor(() => expect(screen.queryByText("Call the operator.")).toBeNull());
	const alone = within(await screen.findByRole("list", { name: plan }, ROUTE_RENDER_WAIT));
	expect(alone.getAllByRole("listitem")).toHaveLength(1);
	alone.getByText("Keep the stop.");
	alone.getByText("Mina Park");
});

it.each([
	["a shape, which has no address of its own", "sticky:20:3"],
	["a section without words", "section:22:1"],
])("says that the content is unavailable for %s", async (_, anchor) => {
	serveBoard();
	renderRouteAtWithRouter(`${boardAddress}#${anchor}`);

	await screen.findByText("Content unavailable", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Keep the stop.")).toBeNull();
});

const design = {
	id: "93",
	kind: "figma.file",
	reference: exampleWireReference({
		provider: "FIGMA",
		sourceKey: "17",
		id: "93",
		itemId: "93",
		kind: "figma.file",
		title: "Checkout",
		noun: { one: "Figma design", many: "Figma designs" },
		path: "Project 362",
	}),
};

it("filters connected designs by folder without including a personal submission", async () => {
	const lists = serveBoards();
	const names: (string | null)[] = [];
	server.use(
		http.get("*/workspaces/acme/work/figma/files", ({ request }) => {
			names.push(new URL(request.url).searchParams.get("name"));
			return HttpResponse.json({ content: [design] });
		}),
	);
	const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=figma&project=362");
	const table = await screen.findByRole("table", { name: "Designs" }, ROUTE_RENDER_WAIT);
	within(table).getByRole("link", { name: /Checkout/u });
	expect(screen.getByLabelText<HTMLInputElement>("File name or folder ID").value).toBe("362");
	expect(names.at(-1)).toBe("folder:362");
	expect(lists).toHaveLength(0);
	expect(within(table).queryByText(/Sent by you/u)).toBeNull();
	const user = userEvent.setup();
	await user.click(screen.getByRole("button", { name: "Clear" }));
	await waitFor(() => expect(lists).toHaveLength(1));
	expect(router.state.location.search.project).toBeUndefined();
	expect(names.at(-1)).toBe("");
	const sent = await screen.findAllByText(/Sent by you/u, {}, ROUTE_RENDER_WAIT);
	expect(sent.length).toBeGreaterThan(0);
});

function servePagedFiles() {
	const cursors: URLSearchParams[] = [];
	server.use(
		http.get("*/workspaces/acme/work/figma/files", ({ request }) => {
			const params = new URL(request.url).searchParams;
			const cursor = params.get("cursor");
			cursors.push(params);
			if (cursor === null) {
				return HttpResponse.json({ content: [], nextCursor: "20" });
			}
			return HttpResponse.json({ content: [design] });
		}),
	);
	return cursors;
}

it("keeps the folder filter while loading the next page of files", async () => {
	serveBoards();
	const cursors = servePagedFiles();
	renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=figma&project=362");
	const more = await screen.findByRole("button", { name: /more files/iu }, ROUTE_RENDER_WAIT);
	await userEvent.setup().click(more);
	await screen.findByRole("link", { name: /Checkout/u }, ROUTE_RENDER_WAIT);
	expect(cursors.map((params) => params.get("cursor"))).toStrictEqual([null, "20"]);
	expect(cursors.map((params) => params.get("name"))).toStrictEqual(["folder:362", "folder:362"]);
});

function serveFrame(revision: string) {
	serveBoards();
	const opens: URLSearchParams[] = [];
	const png =
		"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
	const work = { item: design, revision: "41", asOf: "2026-12-20T14:00:00Z", relations: [] };
	const frame = {
		partType: "node",
		partKey: "6:7",
		format: "TEXT",
		content: "Pay",
		fields: { type: "FRAME" },
	};
	server.use(
		http.get("*/workspaces/acme/work/figma/files/93", ({ request }) => {
			const params = new URL(request.url).searchParams;
			if (params.get("partKey") !== null) {
				opens.push(params);
				return HttpResponse.json({
					work: { ...work, revision },
					parts: [
						frame,
						{
							...frame,
							partKey: "6:8",
							content: "Save card",
							fields: { type: "TEXT" },
							parent: "6:7",
						},
					],
					image: { mimeType: "image/png", data: png, sha256: "8".repeat(64) },
				});
			}
			return HttpResponse.json({ work, parts: [frame] });
		}),
	);
	return { opens, png, work };
}

async function expectFrame({ opens, png }: ReturnType<typeof serveFrame>) {
	const picture = await screen.findByRole("img", { name: "Pay" }, ROUTE_RENDER_WAIT);
	expect(picture.getAttribute("src")).toBe(`data:image/png;base64,${png}`);
	expect(opens.at(-1)?.get("partKey")).toBe("6:7");
	screen.getByText(/TEXT Save card/u);
}
it("opens a frame with its picture at the current revision", async () => {
	const frame = serveFrame("41");
	renderRouteAtWithRouter("/w/acme/work/items/93?type=figma.file#frame:6:7");
	await expectFrame(frame);
	expect(frame.opens.at(-1)?.get("version")).toBe("41");
});

it("opens the frame linked in a pull request at its linked revision", async () => {
	const revision = "39";
	const frame = serveFrame(revision);
	const { work } = frame;
	const links: (string | null)[] = [];
	const { reference } = pullRequestDetail.work;
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { linkHosts: ["www.figma.com"] })]),
		),
		http.get("*/workspaces/acme/work/items/18", () =>
			HttpResponse.json({
				item: { id: "18", kind: reference.kind, reference },
				history: [],
				relations: [],
				asOf: work.asOf,
				github: {
					...pullRequestDetail,
					body: "See [the checkout frame](https://www.figma.com/design/abc123/Payment?node-id=6-7&version-id=39&t=ignore).",
				},
			}),
		),
		http.get("*/workspaces/acme/work/links/resolve", ({ request }) => {
			links.push(new URL(request.url).searchParams.get("url"));
			return HttpResponse.json({
				itemId: "93",
				kind: "figma.file",
				partType: "node",
				partKey: "6:7",
				version: revision,
			});
		}),
	);
	renderRouteAtWithRouter("/w/acme/work/items/18?type=github.pull_request");
	const link = await screen.findByRole("link", { name: "the checkout frame" }, ROUTE_RENDER_WAIT);
	expect(links).toHaveLength(0);
	await userEvent.setup().click(link);
	await waitFor(() =>
		expect(links).toStrictEqual(["https://www.figma.com/design/abc123?node-id=6-7&version-id=39"]),
	);
	await expectFrame(frame);
	expect(frame.opens.at(-1)?.get("version")).toBe(revision);
});
