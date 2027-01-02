import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type JsonBodyType } from "msw";
import { assert, beforeEach, expect, it, vi } from "vitest";

import type { Tool } from "@/api/types.gen";
import {
	earlierReplies,
	longThread,
	threadPage,
} from "@/integrations/slack/items/thread/work-fixtures";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { channels, insights, threads } from "@/stories/slack-threads";
import { ObserverStub } from "@/test/observers";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const slack = {
	key: "SLACK",
	name: "Slack",
	placeKinds: [],
	types: [],
} satisfies Partial<Wire<Tool>>;

/** The queries that the page sent for its list and for its numbers. */
function serveSlack() {
	const lists: URLSearchParams[] = [];
	const counts: URLSearchParams[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		// No conversation yet: the header's conversation entry reads it on a workspace page.
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/tools", () => HttpResponse.json([slack])),
		http.get("*/workspaces/acme/work/slack/channels", () => HttpResponse.json(channels)),
		http.get("*/workspaces/acme/work/slack/insights", ({ request }) => {
			counts.push(new URL(request.url).searchParams);
			return HttpResponse.json(insights);
		}),
		http.get("*/workspaces/acme/work/slack/threads", ({ request }) => {
			lists.push(new URL(request.url).searchParams);
			return HttpResponse.json({ content: threads });
		}),
	);
	return { lists, counts };
}

// The end of a list asks for the next page as it scrolls into view, which jsdom cannot report.
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

it("lists the threads of the period, and a count opens the threads that it counts", async () => {
	const { lists, counts } = serveSlack();
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=slack");

	const table = await screen.findByRole("table", { name: "Threads" }, ROUTE_RENDER_WAIT);
	within(table).getByText("Who can check the release notes before Thursday?");
	expect(lists.at(-1)?.has("from")).toBe(true);
	expect(lists.at(-1)?.has("person")).toBe(false);

	const byChannel = await screen.findByRole("table", { name: "Channels" });
	const [, unanswered] = within(byChannel).getAllByRole("link");
	assert(unanswered);
	expect(unanswered.textContent).toBe("5");
	await user.click(unanswered);

	await waitFor(() => expect(lists.at(-1)?.get("answered")).toBe("false"));
	expect(lists.at(-1)?.getAll("channel")).toStrictEqual(["releases"]);
	// The numbers are those of the listed threads, so both reads have one filter.
	expect(lists.at(-1)?.has("from")).toBe(true);
	expect(counts.at(-1)?.get("answered")).toBe("false");
	expect(router.state.location.search).toMatchObject({ answered: false, channel: "releases" });
});

const importing = (updatedAt?: string) =>
	http.get("*/workspaces/acme/tools", () =>
		HttpResponse.json([{ ...slack, importing: true, updatedAt }]),
	);

it("says that Slack still imports only until its first import ends", async () => {
	serveSlack();
	server.use(importing());
	const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=slack");
	const line = "Slack is still importing, so work can be missing.";
	await screen.findByRole("table", { name: "Threads" }, ROUTE_RENDER_WAIT);
	await screen.findByText(line);

	// A later sync of a tool that was read in full makes no list incomplete.
	server.use(importing("2026-12-30T09:00:00Z"));
	void queryClient.invalidateQueries();
	await waitFor(() => expect(screen.queryByText(line)).toBeNull());
});

it("asks only for the threads that the reader wrote in for Yours", async () => {
	const { lists, counts } = serveSlack();
	renderRouteAtWithRouter("/w/acme/work?view=yours&tool=slack");

	await screen.findByRole("table", { name: "Threads" }, ROUTE_RENDER_WAIT);
	expect(lists.at(-1)?.getAll("person")).toStrictEqual(["me"]);
	expect(counts.at(-1)?.getAll("person")).toStrictEqual(["me"]);
});

it("reads the older replies of a long thread only when the reader asks", async () => {
	serveSlack();
	const cursors: (string | null)[] = [];
	const [older, newer] = earlierReplies;
	const pages = new Map<string | null | undefined, JsonBodyType>([
		[longThread.earlier, { content: [newer], nextCursor: newer?.id }],
		[newer?.id, { content: [older] }],
	]);
	server.use(
		http.get("*/workspaces/acme/work/slack/threads/7301", () =>
			HttpResponse.json({ ...threadPage, thread: longThread }),
		),
		http.get("*/workspaces/acme/work/slack/threads/7301/messages", ({ request }) => {
			const cursor = new URL(request.url).searchParams.get("cursor");
			cursors.push(cursor);
			// One message on each page, the newest first.
			return HttpResponse.json(pages.get(cursor));
		}),
	);
	const user = userEvent.setup();
	renderRouteAtWithRouter("/w/acme/work/items/7301?type=slack.thread");

	await user.click(
		await screen.findByRole("button", { name: "Show earlier replies" }, ROUTE_RENDER_WAIT),
	);
	const newerReply = await screen.findByText("I added their messages to the interview notes.");
	expect(cursors).toStrictEqual([longThread.earlier]);

	await user.click(screen.getByRole("button", { name: "Show earlier replies" }));
	const olderReply = await screen.findByText(
		"Three riders wrote to us about Larch Pass this week.",
	);
	expect(cursors).toStrictEqual([longThread.earlier, newer?.id]);
	expect(olderReply.compareDocumentPosition(newerReply)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
	expect(screen.queryByRole("button", { name: "Show earlier replies" })).toBeNull();
	screen.getByText("4 replies");
});

it("removes the messages of a thread that the reader can no longer open", async () => {
	serveSlack();
	const path = "*/workspaces/acme/work/slack/threads/7301";
	server.use(http.get(path, () => HttpResponse.json(threadPage)));
	const { queryClient } = renderRouteAtWithRouter("/w/acme/work/items/7301?type=slack.thread");
	await screen.findByText(/Riders who saved Larch Pass/u, {}, ROUTE_RENDER_WAIT);

	server.use(
		http.get(path, () => HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 })),
	);
	void queryClient.invalidateQueries();
	await screen.findByText("We could not find this work");
	expect(screen.queryByText(/Riders who saved Larch Pass/u)).toBeNull();
});

const threadAddress = "/w/acme/work/items/7301?type=slack.thread";

it("opens one message of a thread from its time, without the rest of the thread", async () => {
	serveSlack();
	server.use(
		http.get("*/workspaces/acme/work/slack/threads/7301", () => HttpResponse.json(threadPage)),
	);
	const user = userEvent.setup();
	renderRouteAtWithRouter(threadAddress);
	const messages = await screen.findByRole(
		"region",
		{ name: "Thread messages" },
		ROUTE_RENDER_WAIT,
	);
	within(messages).getByText("4 replies");
	const withFile = threadPage.thread.messages.find(({ extras }) => extras?.files.length === 1);
	assert(withFile);
	const time = within(messages)
		.getAllByRole<HTMLAnchorElement>("link")
		.find(({ hash }) => hash === `#message:${withFile.id}`);
	assert(time);
	await user.click(time);

	await waitFor(() => expect(screen.queryByText(/Riders who saved Larch Pass/u)).toBeNull());
	await screen.findByText(/I drew the closed state/u, {}, ROUTE_RENDER_WAIT);
	screen.getByText("Priya Nair");
	screen.getByText("closed-stop.png");
	// One message proves no count of replies.
	expect(screen.queryByText(/\d repl(?:y|ies)/u)).toBeNull();
});

/** Opens one message of the long thread, and reads the replies before the newest ones. */
async function openInLongThread(id: string) {
	serveSlack();
	server.use(
		http.get("*/workspaces/acme/work/slack/threads/7301", () =>
			HttpResponse.json({ ...threadPage, thread: longThread }),
		),
		http.get("*/workspaces/acme/work/slack/threads/7301/messages", () =>
			HttpResponse.json({ content: [...earlierReplies].reverse() }),
		),
	);
	renderRouteAtWithRouter(`${threadAddress}#message:${id}`);
	const more = await screen.findByRole(
		"button",
		{ name: "Show earlier replies" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByText("This message is not in the thread")).toBeNull();
	await userEvent.setup().click(more);
}

it("shows an old message alone when the replies before the newest ones are read", async () => {
	const [oldest] = earlierReplies;
	assert(oldest);
	await openInLongThread(oldest.id);
	await screen.findByText("Three riders wrote to us about Larch Pass this week.");
	expect(screen.queryByText("I added their messages to the interview notes.")).toBeNull();
});

it("says that a message is not in the thread only when the whole thread is read", async () => {
	await openInLongThread("1.000001");
	await screen.findByText("This message is not in the thread");
	expect(screen.queryByRole("button", { name: "Show earlier replies" })).toBeNull();
});
