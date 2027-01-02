import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeEach, expect, it, vi } from "vitest";

import type { Tool } from "@/api/types.gen";
import { documentPage } from "@/integrations/outline/components/work-fixtures";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { collections, documents, now, period } from "@/stories/outline-documents";
import { ObserverStub } from "@/test/observers";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const outline = {
	key: "OUTLINE",
	name: "Outline",
	placeKinds: [],
	types: [],
} satisfies Partial<Wire<Tool>>;

/** The queries that the page sent for its list. */
function serveOutline() {
	const lists: URLSearchParams[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		// No conversation yet: the header's conversation entry reads it on a workspace page.
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/tools", () => HttpResponse.json([outline])),
		http.get("*/workspaces/acme/work/outline/collections", () => HttpResponse.json(collections)),
		http.get("*/workspaces/acme/work/outline/insights", ({ request }) =>
			HttpResponse.json(new URL(request.url).searchParams.has("from") ? period : now),
		),
		http.get("*/workspaces/acme/work/outline/documents", ({ request }) => {
			lists.push(new URL(request.url).searchParams);
			return HttpResponse.json({ content: documents });
		}),
	);
	return lists;
}

// The end of a list asks for the next page as it scrolls into view, which jsdom cannot report.
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

function firstSyncFailure(role: "MEMBER" | "ADMIN") {
	serveOutline();
	let adminReads = 0;
	server.use(
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership(role))),
		http.get("*/workspaces/acme/tools", () =>
			HttpResponse.json([{ ...outline, connected: true, importing: false }]),
		),
		http.get("*/workspaces/acme/work/outline/documents", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/connections", () => {
			adminReads += 1;
			return HttpResponse.json([
				{
					kind: "OUTLINE",
					state: "ACTIVE",
					id: 9,
					progress: { included: { total: 1, errored: 0, pending: 1, stale: 0 } },
				},
			]);
		}),
		http.get("*/workspaces/acme/connections/9/sync", () => {
			adminReads += 1;
			return HttpResponse.json({ lastJob: { status: "FAILED", type: "INITIAL" } });
		}),
	);
	renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=outline");
	return () => adminReads;
}

it("links admins to the failed first import", async () => {
	firstSyncFailure("ADMIN");
	await screen.findByText("The first document sync failed", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("link", { name: "Open integrations" }).getAttribute("href")).toContain(
		"/w/acme/admin/integrations",
	);
	expect(screen.queryByText("No documents in this period")).toBeNull();
});

it("shows only member-visible freshness without requesting admin details", async () => {
	const adminReads = firstSyncFailure("MEMBER");
	await screen.findByText(/a workspace admin can check/iu, undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("link", { name: "Open integrations" })).toBeNull();
	expect(adminReads()).toBe(0);
	expect(screen.queryByText("No documents in this period")).toBeNull();
});

it("lists the documents of the period, and a count opens the documents that it counts", async () => {
	const lists = serveOutline();
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=outline");

	const table = await screen.findByRole("table", { name: "Documents" }, ROUTE_RENDER_WAIT);
	within(table).getByText("Crossing the river");
	expect(lists.at(-1)?.has("from")).toBe(true);
	expect(lists.at(-1)?.has("person")).toBe(false);

	const byCollection = screen.getByRole("table", { name: "Collections" });
	const [unresolved] = within(byCollection).getAllByRole("link", { name: "4" });
	assert(unresolved);
	await user.click(unresolved);

	await waitFor(() => expect(lists.at(-1)?.get("unresolved")).toBe("true"));
	expect(lists.at(-1)?.getAll("collection")).toStrictEqual(["field-notes"]);
	// What waits for an answer is a fact of today, so no period narrows it.
	expect(lists.at(-1)?.has("from")).toBe(false);
	expect(router.state.location.search).toHaveProperty("unresolved", true);
});

it("lists every document of a collection for its count, whatever the period", async () => {
	const lists = serveOutline();
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=outline");
	const byCollection = await screen.findByRole("table", { name: "Collections" }, ROUTE_RENDER_WAIT);
	await user.click(within(byCollection).getByRole("link", { name: "18" }));

	await screen.findByText("Edited: at any time");
	await waitFor(() => expect(lists.at(-1)?.has("from")).toBe(false));
	expect(lists.at(-1)?.has("anytime")).toBe(false);
	await user.click(screen.getByRole("button", { name: /Clear edited/u }));
	await waitFor(() => expect(lists.at(-1)?.has("from")).toBe(true));
	expect(router.state.location.search).not.toHaveProperty("anytime");
});

it("asks only for the reader's own documents in Yours", async () => {
	const lists = serveOutline();
	renderRouteAtWithRouter("/w/acme/work?view=yours&tool=outline");

	await screen.findByRole("table", { name: "Documents" }, ROUTE_RENDER_WAIT);
	expect(lists.at(-1)?.getAll("person")).toStrictEqual(["me"]);
});

it("keeps the filter for a collection when a failed list is read again", async () => {
	const lists = serveOutline();
	server.use(
		http.get("*/workspaces/acme/work/outline/documents", () =>
			HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
		),
	);
	const user = userEvent.setup();
	renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=outline&collection=field-notes");

	await screen.findByText("We could not load the documents", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("table", { name: "Documents" })).toBeNull();
	// The numbers have a read of their own, which did not fail.
	screen.getByRole("table", { name: "Collections" });

	server.use(
		http.get("*/workspaces/acme/work/outline/documents", ({ request }) => {
			lists.push(new URL(request.url).searchParams);
			return HttpResponse.json({ content: documents });
		}),
	);
	await user.click(screen.getByRole("button", { name: /^Retry/u }));
	await screen.findByRole("table", { name: "Documents" });
	expect(lists.at(-1)?.getAll("collection")).toStrictEqual(["field-notes"]);
});

const failed = () => HttpResponse.json({ status: 503 }, { status: 503 });

it("says one failure once when neither the documents nor their numbers load, and reads both again", async () => {
	serveOutline();
	server.use(
		http.get("*/workspaces/acme/work/outline/documents", failed),
		http.get("*/workspaces/acme/work/outline/insights", failed),
	);
	const user = userEvent.setup();
	renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=outline");

	await screen.findByText("We could not load the documents", undefined, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(screen.getAllByText(/^We could not load/u)).toHaveLength(1));

	serveOutline();
	await user.click(screen.getByRole("button", { name: /^Retry/u }));
	await screen.findByRole("table", { name: "Documents" });
	await screen.findByRole("table", { name: "Collections" });
	expect(screen.queryByText(/^We could not load/u)).toBeNull();
});

it("shows on the page of a document what one revision changed", async () => {
	serveOutline();
	const { item } = documentPage.work;
	const reads: URLSearchParams[] = [];
	server.use(
		http.get(`*/workspaces/acme/work/outline/documents/${item.id}`, () =>
			HttpResponse.json(documentPage),
		),
		http.get(`*/workspaces/acme/work/outline/documents/${item.id}/comparison`, ({ request }) => {
			reads.push(new URL(request.url).searchParams);
			return HttpResponse.json({ before: "Hide a closed stop.", after: "Keep a closed stop." });
		}),
	);
	const user = userEvent.setup();
	renderRouteAtWithRouter(`/w/acme/work/items/${item.id}?type=outline.document`);

	// The newest revision is first.
	const [newest] = await screen.findAllByRole(
		"button",
		{ name: "Compare with previous" },
		ROUTE_RENDER_WAIT,
	);
	const { revisions } = documentPage.document;
	assert(newest);
	await user.click(newest);

	await screen.findByText("Hide a closed stop.");
	screen.getByText("Keep a closed stop.");
	expect(reads.map((read) => [read.get("from"), read.get("to")])).toStrictEqual([
		[revisions[1]?.id, revisions[2]?.id],
	]);
	await user.click(screen.getByRole("button", { name: "Hide comparison" }));
	await waitFor(() => expect(screen.queryByText("Hide a closed stop.")).toBeNull());
});
