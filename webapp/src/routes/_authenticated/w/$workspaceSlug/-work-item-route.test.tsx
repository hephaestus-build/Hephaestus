import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";

import { getOwnResultQueryKey, getWorkItemQueryKey } from "@/api/@tanstack/react-query.gen";
import type { GetWorkItemResponse, OutlineDocumentPage } from "@/api/types.gen";
import {
	issueDetail,
	mapFile,
	mergeRequestDetail,
	web,
} from "@/integrations/gitlab/components/work-examples";
import { merge } from "@/integrations/items/token-examples";
import { documentPage } from "@/integrations/outline/components/work-example";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { mergedPullRequest, WORK_LOG } from "@/stories/activity-story-data";
import { pull, issue, thread } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { detailResult } from "@/stories/practice-detail-story-mock-data";
import { deferred } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { ObserverStub } from "@/test/observers";
import { openConversationPanel } from "@/test/open-conversation-panel";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

const timeline = "/w/acme/work?view=workspace&list=timeline";
const path = "*/workspaces/:workspaceSlug/work/items/:itemId";
const documentPath = "*/workspaces/:workspaceSlug/work/outline/documents/:itemId";
const request = { id: "9007199254740993", kind: pull.kind, reference: pull };
const page = `/w/acme/work/items/${request.id}`;
const bug = { id: "902", kind: issue.kind, reference: issue };
// A link that has the reference of the work names its type in the address.
const requestLevel = `item:github.pull_request:${request.id}`;
const bugLevel = `item:github.issue:${bug.id}`;
const resultPath = "*/workspaces/acme/practices/results/:resultId";
const queryKey = getWorkItemQueryKey({ path: { workspaceSlug: "acme", itemId: request.id } });
const reviewId = "6a3f581d-338a-473c-9037-28ca4c36c17a";
const detail = {
	outcome: {
		reviewId,
		recordedAt: new Date("2026-10-19T13:32:00Z"),
		aboutYou: [],
		resultIds: ["14ba0646-d504-483f-af7d-a09ad34b2c31", "430a6fac-22ab-4c0c-ba8d-4c75f5a569a8"],
		counts: { NOT_MET: 1, MET: 1 },
	},
	item: request,
	github: {
		discussions: { partial: false, threads: [] },
		work: { ...mergedPullRequest, reference: pull },
		body: "Keep the last stop when the route reloads.",
		labels: [],
		sourceBranch: "retain-stops",
		targetBranch: "main",
	},
	history: [
		{
			kind: "COMMENTED",
			occurredAt: new Date("2026-10-19T13:02:00Z"),
			text: "The stop stays on the map after a reload.",
		},
	],
	results: [
		{
			resultId: "14ba0646-d504-483f-af7d-a09ad34b2c31",
			practiceName: "Cover the regression",
			outcome: "NOT_MET",
			explanation: "The tests do not reload the route.",
		},
	],
	asOf: new Date("2026-10-19T13:40:00Z"),
	relations: [
		{ kind: "PARENT", item: { id: "1001", kind: pull.place.kind, reference: pull.place } },
		{ kind: "CLOSES", item: bug },
	],
} satisfies GetWorkItemResponse;

function readItems(reads: string[]) {
	return http.get(path, ({ params }) => {
		reads.push(`${String(params.workspaceSlug)}/${String(params.itemId)}`);
		if (params.itemId === bug.id) {
			return HttpResponse.json({ ...detail, item: bug, relations: [], outcome: null });
		}
		return HttpResponse.json(detail);
	});
}

beforeAll(async () => loadRouteCode(timeline, page), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get(resultPath, () => HttpResponse.json({ status: 404 }, { status: 404 })),
		http.get("*/workspaces/acme/activity/facets", () =>
			HttpResponse.json({ teams: [], repositories: [] }),
		),
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
	);
});

it("reads only the missing merger before the reader opens the other item and follows its peer", async () => {
	const reads: string[] = [];
	server.use(
		http.get("*/workspaces/acme/activity/work", () =>
			HttpResponse.json({
				content: [
					{
						...WORK_LOG[0],
						work: { ...WORK_LOG[0]?.work, reference: pull },
						itemId: request.id,
						hasLinkedWork: true,
					},
					{ ...WORK_LOG[1], itemId: "903", hasLinkedWork: false },
				],
			}),
		),
		readItems(reads),
	);
	const { router, queryClient } = renderRouteAtWithRouter(timeline);
	const trigger = await screen.findByRole(
		"link",
		{ name: /^Linked work for /u },
		ROUTE_RENDER_WAIT,
	);
	await waitFor(() => expect(reads).toStrictEqual(["acme/903"]));
	const user = userEvent.setup();
	await user.click(trigger);
	// The row opens the item's level over Work. Work has no second kind of panel.
	const reviewLink = await screen.findByRole<HTMLAnchorElement>(
		"link",
		{ name: "Open review" },
		ROUTE_RENDER_WAIT,
	);
	const level = within(screen.getByRole("dialog"));
	expect(router.state.location.maskedLocation).toBeUndefined();
	expect(router.state.location.search.detail).toBe(requestLevel);
	expect(level.getAllByRole("link", { name: "Open as page" })[0]?.getAttribute("href")).toBe(
		`${page}?type=github.pull_request`,
	);
	expect(level.queryByRole("link", { name: /Part of repository/u })).toBeNull();
	const review = new URL(reviewLink.href);
	expect(review.pathname).toBe(`/w/acme/reviews/${reviewId}`);
	expect(review.search).toBe("");
	expect(
		level.getByRole("list", { name: "Practice results in this review" }).textContent,
	).toContain("1 not met");
	await user.click(level.getByRole("link", { name: /Closes.*#41/u }));
	await screen.findByRole(
		"heading",
		{ level: 2, name: /Saved stops disappear/u },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByRole("link", { name: "Open review" })).toBeNull();
	expect(screen.queryByText("Cover the regression")).toBeNull();
	expect(screen.queryByText("retain-stops")).toBeNull();
	expect(router.state.location.search.detail).toBe(bugLevel);
	expect(reads).toStrictEqual(["acme/903", `acme/${request.id}`, "acme/902"]);
	// The way back names the item that went, and its answer does not stay behind for the name.
	await waitFor(() => expect(queryClient.getQueryData(queryKey)).toBeUndefined());
	await user.click(await screen.findByRole("button", { name: /Back to.*Save the last stop/u }));
	await screen.findByRole("heading", { level: 2, name: /Save the last stop/u });
	await user.click(screen.getByRole("button", { name: "Close" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(router.state.location.search.detail).toBeUndefined();
	expect(router.state.location.pathname).toBe("/w/acme/work");
});

it("opens an item of an address without a type as a level over Work, and a linked item in its place", async () => {
	const reads: string[] = [];
	server.use(
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
		readItems(reads),
	);
	const { router } = renderRouteAtWithRouter(`${timeline}&detail=item:${request.id}`);
	const closes = await screen.findByRole("link", { name: /Closes.*#41/u }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe("/w/acme/work");
	expect(router.state.location.maskedLocation).toBeUndefined();
	// One level reads back from the address as its plain value.
	expect(router.state.location.search.detail).toBe(`item:${request.id}`);
	const level = within(await screen.findByRole("dialog"));
	expect(level.getAllByRole("link", { name: "Open as page" })[0]?.getAttribute("href")).toBe(page);

	const user = userEvent.setup();
	await user.click(closes);
	await waitFor(
		() => expect(router.state.location.search.detail).toBe(bugLevel),
		ROUTE_RENDER_WAIT,
	);
	const linked = within(screen.getByRole("dialog"));
	expect(linked.getAllByRole("link", { name: "Open as page" })[0]?.getAttribute("href")).toBe(
		`/w/acme/work/items/${bug.id}?type=github.issue`,
	);
	expect(router.state.location.state.workTrail).toStrictEqual([`item:${request.id}`]);
	// The level names itself for a screen reader, and the work shows its own title.
	await screen.findByRole(
		"heading",
		{ level: 2, name: /Saved stops disappear/u },
		ROUTE_RENDER_WAIT,
	);

	await user.click(await screen.findByRole("button", { name: /Back to/u }, ROUTE_RENDER_WAIT));
	await waitFor(() => expect(router.state.location.search.detail).toBe(`item:${request.id}`));
	expect(router.state.location.state.workTrail).toBeUndefined();
});

it("steps to the row after and back in the place of the level, off the trail", async () => {
	server.use(
		http.get("*/workspaces/acme/activity/work", () =>
			HttpResponse.json({
				content: [
					{
						...WORK_LOG[0],
						work: { ...WORK_LOG[0]?.work, reference: pull },
						itemId: request.id,
						hasLinkedWork: false,
					},
					{ ...WORK_LOG[1], itemId: bug.id, hasLinkedWork: false },
				],
			}),
		),
		readItems([]),
	);
	const { router } = renderRouteAtWithRouter(`${timeline}&detail=item:${request.id}`);
	const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
	// The first row of the timeline: no row before it.
	const next = await level.findByRole("link", { name: "Next work" }, ROUTE_RENDER_WAIT);
	expect(level.getByRole("button", { name: "Previous work" }).hasAttribute("disabled")).toBe(true);
	const entry = router.history.location.state.__TSR_index;

	const user = userEvent.setup();
	await user.click(next);
	// A step takes the type from the row that it goes to.
	await waitFor(() =>
		expect(router.state.location.search.detail).toBe(`item:github.pull_request:${bug.id}`),
	);
	expect(router.history.location.state.__TSR_index).toBe(entry);
	expect(router.state.location.state.workTrail).toBeUndefined();
	// The row after has a level of its own, with the last row's controls.
	const previous = await screen.findByRole("link", { name: "Previous work" }, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("button", { name: "Next work" }).hasAttribute("disabled")).toBe(true);

	await user.click(previous);
	await waitFor(() => expect(router.state.location.search.detail).toBe(requestLevel));
});

it("opens the work of a query as a level, an item on top with the rows' order, and closes back", async () => {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("acme", {
					activitySources: [
						exampleReference({
							provider: "GITHUB",
							kind: "site",
							id: "1",
							host: "github.com",
							sourceKey: "17",
						}),
					],
				}),
			]),
		),
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/work/items", () =>
			HttpResponse.json({
				content: [
					{ id: request.id, type: "github.pull_request", reference: pull, people: [] },
					{ id: bug.id, type: "github.issue", reference: issue, people: [] },
				],
			}),
		),
		http.get("*/workspaces/acme/work/counts", ({ request: { url } }) =>
			HttpResponse.json({
				asOf: "2026-10-19T13:40:00Z",
				total: { count: 12, query: new URL(url).searchParams.toString() },
				groups: [],
				incomplete: [],
				moreGroups: false,
			}),
		),
		readItems([]),
	);
	const list = "list:type=github.pull_request";
	const { router } = renderRouteAtWithRouter(`${timeline}&detail=${list}`);
	const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
	// The header is there with the level. Its body says that it loads, and then shows the rows.
	await level.findByText("Loading work…", undefined, ROUTE_RENDER_WAIT);
	level.getByRole("heading", { level: 2, name: "Pull requests" });
	const row = await level.findByRole("link", { name: /Save the last stop/u }, ROUTE_RENDER_WAIT);
	// The page holds two rows of the twelve that the server counts.
	await level.findByText("12 results");

	const user = userEvent.setup();
	await user.click(row);
	await waitFor(() =>
		expect(router.state.location.search.detail).toStrictEqual([list, requestLevel]),
	);
	// The item is the first row of the list behind it.
	await screen.findByRole("link", { name: "Next work" }, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("button", { name: "Previous work" }).hasAttribute("disabled")).toBe(true);

	// The item is over the list, so its way out is the way back to the list.
	await user.click(screen.getByRole("button", { name: "Back" }));
	await waitFor(() => expect(router.state.location.search.detail).toBe(list));
	await screen.findByRole("heading", { level: 2, name: "Pull requests" });
	await user.click(screen.getByRole("button", { name: "Close" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(router.state.location.search.detail).toBeUndefined();
});

it("opens the detail of a chart in the list level and keeps its period in the level's own id", async () => {
	server.use(http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })));
	const { router } = renderRouteAtWithRouter(`${timeline}&detail=list:chart=measures`);
	const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
	// The detail starts with the period of the page, and the page keeps its own.
	const week = await level.findByRole("radio", { name: "7 days" }, ROUTE_RENDER_WAIT);
	expect(level.getByRole("radio", { name: "90 days" }).getAttribute("aria-checked")).toBe("true");
	const entry = router.history.location.state.__TSR_index;

	const user = userEvent.setup();
	await user.click(week);
	await waitFor(() =>
		expect(router.state.location.search.detail).toBe("list:chart=measures&period=week"),
	);
	expect(router.history.location.state.__TSR_index).toBe(entry);
	// The page keeps its own period: the address names none, which is the default.
	expect(router.state.location.search.range).toBeUndefined();
	expect(router.state.location.search.from).toBeUndefined();
	const changed = await screen.findByRole("radio", { name: "7 days" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(changed.getAttribute("aria-checked")).toBe("true"));
});

it("opens the exact heading of a document and returns to the full text", async () => {
	const title = "Bus #3: 50% & rail";
	const reference = exampleReference({
		provider: "OUTLINE",
		kind: "docs.document",
		id: "guide",
		title: "Travel guide",
	});
	const work = {
		item: { id: request.id, kind: reference.kind, reference },
		relations: [],
		asOf: detail.asOf,
	};
	server.use(
		http.get(path, () => HttpResponse.json({ ...work, history: [] } satisfies GetWorkItemResponse)),
		http.get(documentPath, () =>
			HttpResponse.json({
				work,
				document: {
					comments: [],
					revisions: [],
					history: [],
					text: `# ${title}\n\nTake the express.\n\n# Tickets\n\nBuy a ticket.`,
				},
			} satisfies OutlineDocumentPage),
		),
	);
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter(page);
	const link = await screen.findByRole<HTMLAnchorElement>(
		"link",
		{ name: title },
		ROUTE_RENDER_WAIT,
	);
	const address = new URL(link.href);
	expect(address.pathname).toBe(page);
	expect(decodeURIComponent(address.hash)).toBe(`#passage:${title}`);
	await user.click(link);
	await waitFor(() => expect(screen.queryByText("Buy a ticket.")).toBeNull());
	await screen.findByText("Take the express.", {}, ROUTE_RENDER_WAIT);
	await act(async () => router.history.back());
	await screen.findByText("Buy a ticket.", {}, ROUTE_RENDER_WAIT);
});

it.each([
	["its page", page],
	["a level over Work", `${timeline}&detail=item:${request.id}`],
])(
	"shows nothing of the lookup in %s when the document's own read is refused",
	async (_, address) => {
		const reference = { ...documentPage.work.item.reference, title: "Private guide" };
		const lookups: string[] = [];
		const lookup = {
			item: { id: request.id, kind: reference.kind, reference },
			relations: [],
			history: [],
			asOf: detail.asOf,
		} satisfies GetWorkItemResponse;
		server.use(
			http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
			http.get(path, () => {
				lookups.push(request.id);
				return HttpResponse.json(lookup);
			}),
			http.get(documentPath, () =>
				HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 }),
			),
		);
		renderRouteAt(address);
		await screen.findByText("We could not find this work", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(/Private guide/u)).toBeNull();
		expect(lookups).toHaveLength(1);
	},
);

it.each([
	["its page", `/w/acme/work/items/${documentPage.work.item.id}?type=outline.document`],
	["a level over Work", `${timeline}&detail=item:outline.document:${documentPage.work.item.id}`],
])("reads a document whose address names its type from Outline alone in %s", async (_, address) => {
	const lookups: string[] = [];
	server.use(
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
		http.get(path, ({ params }) => {
			lookups.push(String(params.itemId));
			return HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 });
		}),
		http.get(documentPath, () => HttpResponse.json(documentPage)),
	);
	renderRouteAt(address);
	await screen.findByRole(
		"heading",
		{ name: documentPage.work.item.reference.title },
		ROUTE_RENDER_WAIT,
	);
	expect(lookups).toStrictEqual([]);
});

it.each([
	"private-name.ts:NEW:4",
	"private-name.ts:OLD:0",
	`private-name.ts:NEW:${"9".repeat(4000)}`,
])("leaves an unknown or invalid file unavailable without echoing the fragment", async (anchor) => {
	server.use(http.get(path, () => HttpResponse.json(detail)));
	renderRouteAt(`${page}#file:${anchor}`);
	await screen.findByText("Content unavailable", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText(/private-name|Keep the last stop/u)).toBeNull();
});

it("marks only the description on arrival", async () => {
	server.use(http.get(path, () => HttpResponse.json(detail)));
	const targets: Element[] = [];
	using scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
		this: Element,
	) {
		targets.push(this);
	});
	renderRouteAt(`${page}#at:DESCRIPTION:description`);
	const body = await screen.findByText(detail.github.body, {}, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(targets.some((target) => target.contains(body))).toBe(true));
	expect(scroll).toHaveBeenCalledWith({ block: "center" });
});

it("marks in the level what its address points at", async () => {
	server.use(
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
		http.get(path, () => HttpResponse.json(detail)),
	);
	const targets: Element[] = [];
	using scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
		this: Element,
	) {
		targets.push(this);
	});
	renderRouteAt(`${timeline}&detail=item:${request.id}&at=DESCRIPTION:description`);
	const body = await screen.findByText(detail.github.body, {}, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(targets.some((target) => target.contains(body))).toBe(true));
	expect(scroll).toHaveBeenCalledWith({ block: "center" });
});

it("removes the previous title and all peers when access is refused", async () => {
	server.use(http.get(path, () => HttpResponse.json(detail)));
	const client = renderRouteAt(page);
	await screen.findByRole("link", { name: /Closes.*#41/u }, ROUTE_RENDER_WAIT);
	await screen.findByRole("link", { name: "Open review" }, ROUTE_RENDER_WAIT);
	await screen.findByText("Keep the last stop when the route reloads.", {}, ROUTE_RENDER_WAIT);
	screen.getByText("Merged");
	screen.getByText("retain-stops");
	screen.getByText("The stop stays on the map after a reload.");
	screen.getByText("Cover the regression");
	screen.getByText("The tests do not reload the route.");
	server.use(
		http.get(path, () => HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 })),
	);
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	await screen.findByText("We could not find this work");
	await waitFor(() => expect(client.getQueryData(queryKey)).toBeUndefined());
	expect(
		screen.queryByText(
			/Save the last stop|Saved stops disappear|Linked work|Your latest review|Open review|retain-stops|last stop when|stop stays|Cover the regression|tests do not reload/u,
		),
	).toBeNull();
});

it("removes a discussion when the reader can still open the item but no longer read the messages", async () => {
	const threadTs = "1792411200.000100";
	const message = {
		ts: threadTs,
		sentAt: new Date("2026-10-19T12:00:00Z"),
		author: "U123",
		url: "https://trail.slack.com/archives/CRIDE/p1793373500123456",
		reply: false,
		edited: false,
		text: "I can reproduce it offline.",
		details: {
			observedAt: detail.asOf,
			reactions: { eyes: 2 },
			files: [{ type: "png", bytes: 860 }],
		},
	};
	const item = { id: request.id, kind: thread.kind, reference: thread };
	const current = {
		item,
		asOf: detail.asOf,
		relations: [],
		history: [
			{
				kind: "CREATED",
				occurredAt: message.sentAt,
				actor: { ...thread, id: "U123", kind: "person", title: "Ali", nativeLabel: undefined },
			},
		],
		discussion: { threadTs, partial: false, messages: [message] },
	} satisfies GetWorkItemResponse;
	server.use(http.get(path, () => HttpResponse.json(current)));
	const client = renderRouteAt(page);
	await screen.findByText(message.text, {}, ROUTE_RENDER_WAIT);
	screen.getByText("860 bytes · png");
	const discussion = screen.getByRole("region", { name: "Thread messages" });
	expect(discussion.textContent).toContain("Ali");
	expect(within(discussion).getByRole("link").getAttribute("href")).toBe(
		`${page}#message:${message.ts}`,
	);
	expect(discussion.textContent).not.toContain("U123");
	server.use(http.get(path, () => HttpResponse.json({ ...current, discussion: null })));
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	await waitFor(() => expect(screen.queryByText(message.text)).toBeNull());
	expect(screen.queryByRole("region", { name: "Thread messages" })).toBeNull();
	expect(screen.getByRole("heading", { level: 1 }).textContent).toContain(thread.title);
});

it("redirects old drawer addresses without showing a cached item after access changes", async () => {
	const access = deferred();
	server.use(
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
		http.get(path, async () => {
			await access.promise;
			return HttpResponse.json({ title: "Forbidden", status: 403 }, { status: 403 });
		}),
	);
	const client = testQueryClient();
	client.setQueryData(queryKey, detail);
	renderRouteAt(`${timeline}&detail=item:${request.id}`, client);
	const panel = screen;
	await screen.findByText("Loading work…", {}, ROUTE_RENDER_WAIT);
	const previous = panel.queryByText("Cover the regression");
	access.resolve();
	expect(previous).toBeNull();
	await panel.findByText("You do not have access to this work", {}, ROUTE_RENDER_WAIT);
	expect(panel.queryByRole("link", { name: "Open review" })).toBeNull();
	expect(panel.queryByRole("button", { name: "Retry" })).toBeNull();
	expect(client.getQueryData(queryKey)).toBeUndefined();
});

it.each(["work:123", "12345678901234567890"])(
	"rejects an invalid item address before requesting %s",
	async (itemId) => {
		const reads: string[] = [];
		server.use(readItems(reads));
		renderRouteAt(`/w/acme/work/items/${itemId}`);
		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(reads).toStrictEqual([]);
	},
);

it("shows only the evidence and suggestion for the admitted review on this work", async () => {
	const resultId = "14ba0646-d504-483f-af7d-a09ad34b2c31";
	const record = {
		...detailResult,
		currentness: "STALE",
		item: request,
		id: resultId,
		reviewId,
		evidence: null,
		problems: detailResult.problems.slice(0, 1).map((problem) => ({
			...problem,
			resultId,
			nextStep: "Check the last stop after a reload.",
			citations: [
				{
					...problem.citations[0],
					piece: { kind: "QUOTE", quote: "expect(route).toBeDefined()", omissions: [] },
					endLine: 37,
					path: "route.test.ts",
					startLine: 37,
					quote: "expect(route).toBeDefined()",
					verification: { status: "VERIFIED", itemSha256: "a".repeat(64) },
				},
			],
		})),
	};
	server.use(
		http.get(path, () => HttpResponse.json(detail)),
		http.get(resultPath, () =>
			HttpResponse.json({
				...record,
				evidence: {
					citations: record.problems.flatMap(({ citations }) => citations),
					openQuestions: [],
				},
			}),
		),
	);
	const client = renderRouteAt(page);
	await screen.findByText("expect(route).toBeDefined()", {}, ROUTE_RENDER_WAIT);
	expect(screen.getByText("route.test.ts:37").closest("[id^=result-]")?.id).toBe(
		`result-${resultId}`,
	);
	expect(
		screen.getByText("The tests do not reload the route.").closest('[data-slot="code-block"]'),
	).toBe(screen.getByText("route.test.ts:37").closest('[data-slot="code-block"]'));
	screen.getByText("This observation is out of date.");
	screen.getByText("Check the last stop after a reload.");
	server.use(http.get(resultPath, () => HttpResponse.json({ ...record, reviewId: "another" })));
	await act(async () => {
		await client.invalidateQueries({
			queryKey: getOwnResultQueryKey({ path: { workspaceSlug: "acme", resultId } }),
		});
	});
	await waitFor(() => expect(screen.queryByText("Check the last stop after a reload.")).toBeNull());
	expect(screen.queryByText("expect(route).toBeDefined()")).toBeNull();
});

it("reads an item with a type in its address by its id, and opens a linked item with its type", async () => {
	const reads: string[] = [];
	server.use(readItems(reads));
	const { router } = renderRouteAtWithRouter(`${page}?type=github.pull_request`);
	const link = await screen.findByRole("link", { name: /Closes.*#41/u }, ROUTE_RENDER_WAIT);
	expect(reads[0]).toBe(`acme/${request.id}`);
	const linked = `/w/acme/work/items/${bug.id}?type=github.issue`;
	expect(link.getAttribute("href")).toBe(linked);

	// The page opens the linked item in its panel, under the address of that item.
	await userEvent.setup().click(link);
	await waitFor(() => expect(router.state.location.maskedLocation?.href).toBe(linked));
	expect(router.state.location.pathname).toBe(page);
});

it("takes the state of a linked issue from its own admitted work", async () => {
	const reference = { ...issue, state: undefined };
	const item = { ...bug, reference };
	server.use(
		http.get("*/workspaces/acme/work/items/902", () =>
			HttpResponse.json({
				item,
				asOf: detail.asOf,
				history: [],
				relations: [],
				github: {
					discussions: { partial: false, threads: [] },
					work: { ...detail.github.work, type: "ISSUE", state: "CLOSED", reference },
					labels: [],
				},
			}),
		),
		http.get(path, () => HttpResponse.json({ ...detail, relations: [{ kind: "CLOSES", item }] })),
	);
	renderRouteAt(page);
	const link = await screen.findByRole("link", { name: /Closes.*#41/u }, ROUTE_RENDER_WAIT);
	await within(link).findByRole("img", { name: "Issue · Closed" });
});

it("names the merger only for an exact match in the item history", async () => {
	const actor = {
		...pull,
		kind: "person",
		id: "8",
		title: "Morgan Lee",
		nativeLabel: "activity-admin",
		place: undefined,
		state: undefined,
		url: undefined,
		noun: { one: "person", many: "people" },
	};
	const occurrence = { kind: "PULL_REQUEST_MERGED", occurredAt: detail.asOf };
	const row = {
		...WORK_LOG[0],
		work: detail.github.work,
		itemId: request.id,
		hasLinkedWork: true,
		occurrences: [{ ...occurrence, actorId: 4 }],
		lastOccurredAt: detail.asOf,
	};
	server.use(
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [row] })),
		http.get(path, () => HttpResponse.json({ ...detail, history: [{ ...occurrence, actor }] })),
	);
	const client = renderRouteAt(timeline);
	const event = await screen.findByRole(
		"button",
		{ name: /Events for.*Merged.*Morgan Lee/u },
		ROUTE_RENDER_WAIT,
	);
	expect(event.textContent).not.toContain("activity-admin");
	server.use(
		http.get(path, () =>
			HttpResponse.json({
				...detail,
				history: [{ ...occurrence, actor, occurredAt: new Date(detail.asOf.getTime() - 1) }],
			}),
		),
	);
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	await waitFor(() => expect(screen.queryByText("Morgan Lee")).toBeNull());
});

it("links a staff review to Reviews without requesting the author's personal results", async () => {
	const ownReads: string[] = [];
	const outcome = {
		...detail.outcome,
		reviewedPerson: { id: "17", displayName: "Sam Rivera" },
		aboutYou: [],
		resultIds: [],
	};
	server.use(
		http.get(path, () => HttpResponse.json({ ...detail, outcome, results: undefined })),
		http.get(resultPath, ({ request: read }) => {
			ownReads.push(read.url);
			return HttpResponse.json({}, { status: 404 });
		}),
	);
	const client = renderRouteAt(page);
	const link = await screen.findByRole<HTMLAnchorElement>(
		"link",
		{ name: "Open review" },
		ROUTE_RENDER_WAIT,
	);
	const address = new URL(link.href);
	expect(address.pathname).toBe(`/w/acme/reviews/${reviewId}`);
	expect(address.searchParams.get("view")).toBe("workspace");
	screen.getByRole("heading", { name: "Hephaestus review" });
	screen.getByText(/Review of Sam Rivera’s work/u);
	expect(screen.queryByText("Your latest review")).toBeNull();
	expect(screen.queryByText("Cover the regression")).toBeNull();
	// Even a stray result from the personal response cannot change the audience.
	server.use(
		http.get(path, () =>
			HttpResponse.json({
				...detail,
				outcome: { ...outcome, resultIds: detail.outcome.resultIds },
			}),
		),
	);
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	expect(screen.queryByText("Cover the regression")).toBeNull();
	expect(ownReads).toStrictEqual([]);
	server.use(
		http.get(path, () => HttpResponse.json({ ...detail, outcome: undefined, results: undefined })),
	);
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	await waitFor(() => expect(screen.queryByRole("link", { name: "Open review" })).toBeNull());
	expect(screen.queryByText(/Sam Rivera/u)).toBeNull();
});

it("asks about the open work with the version on the page, and about one comment of it", async () => {
	const user = userEvent.setup();
	const acme = new ConversationFake("acme");
	const comment = {
		id: "PRRT_1",
		resolved: false,
		comments: [{ id: "c1", body: "Keep the retry here.", createdAt: detail.asOf }],
	};
	server.use(
		http.get(path, () =>
			HttpResponse.json({
				...detail,
				revision: "abc123",
				github: { ...detail.github, discussions: { partial: false, threads: [comment] } },
			}),
		),
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding(),
				aiOptions: [
					{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: false, models: [] },
				],
			}),
		),
		...acme.handlers(),
	);
	const { router } = renderRouteAtWithRouter(page);
	await screen.findByText("Keep the retry here.", {}, ROUTE_RENDER_WAIT);
	const ask = async (text: string) =>
		user.type(await screen.findByRole("textbox", { name: "Message Hephaestus" }), `${text}{Enter}`);

	await openConversationPanel(user);
	await screen.findByText(/^About .*Save the last stop/u);
	await ask("Is this ready?");
	await waitFor(() => expect(acme.submissions).toHaveLength(1));
	await user.click(screen.getByRole("button", { name: "Do not ask about this work" }));
	await ask("Who is on my team?");
	await waitFor(() => expect(acme.submissions).toHaveLength(2));
	await user.click(screen.getByRole("button", { name: "Close Ask Hephaestus" }));

	await user.click(screen.getByRole("button", { name: "Ask Hephaestus" }));
	await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/conversation"));
	await screen.findByText(/^About a comment on .*Save the last stop/u);
	await ask("Do I have to change this?");
	await waitFor(() => expect(acme.submissions).toHaveLength(3));
	expect(acme.submissions.map(({ about }) => about)).toStrictEqual([
		{ itemId: request.id, revision: "abc123" },
		undefined,
		{ itemId: request.id, part: "comment:PRRT_1", revision: "abc123" },
	]);
	// A part goes with one question.
	expect(screen.queryByText(/^About a comment/u)).toBeNull();
});

const labRequest = { id: "18", kind: merge.kind, reference: merge };
const labIssue = { id: "42", kind: issue.kind, reference: issueDetail.work.reference };
/** The one panel of the sections that is open. */
const shown = () => screen.getByRole("tabpanel");

function serveGitLab(item: GetWorkItemResponse["item"], gitlab: GetWorkItemResponse["gitlab"]) {
	server.use(
		http.get(path, () =>
			HttpResponse.json({
				item,
				asOf: detail.asOf,
				history: [],
				relations: [],
				gitlab,
			} satisfies GetWorkItemResponse),
		),
	);
	return `/w/acme/work/items/${item.id}`;
}

it("opens a GitLab merge request with its approval, the jobs of its pipeline and its changes", async () => {
	renderRouteAt(serveGitLab(labRequest, mergeRequestDetail));
	// The page of the tool replaces the shared one when its code is there.
	const sections = within(
		await screen.findByRole("tablist", { name: "Merge request sections" }, ROUTE_RENDER_WAIT),
	);
	screen.getByRole("heading", { level: 1, name: /Keep the route after a reload/u });
	const user = userEvent.setup();

	// The overview says how the pipeline and the tests stand, and who approved.
	expect(shown().textContent).toContain("Reloading a saved route used to open a blank map.");
	const pipeline = within(shown()).getByRole<HTMLAnchorElement>("link", {
		name: /^Pipeline running/u,
	});
	expect(pipeline.href).toBe(`${web}/-/pipelines/492`);
	expect(
		within(within(shown()).getByRole("list", { name: "Jobs by status" })).getAllByRole("listitem"),
	).toHaveLength(3);
	expect(shown().textContent).toContain("21 of 25 passed");
	expect(within(shown()).getByText("Approved by").textContent).toContain("Nia Vale");
	expect(within(shown()).getByText("Approved by").textContent).not.toContain("Lee Park");
	const activity = within(shown()).getByRole("region", { name: "Activity" });
	expect(activity.textContent).toContain("The stops keep their order.");

	// Its button opens the jobs by stage, with the suites of the tests.
	await user.click(within(shown()).getByRole("button", { name: "View jobs" }));
	expect(sections.getByRole("tab", { name: "Pipelines" }).getAttribute("aria-selected")).toBe(
		"true",
	);
	const compile = within(
		within(shown()).getByRole("list", { name: "build jobs" }),
	).getByRole<HTMLAnchorElement>("link", { name: /^compile/u });
	expect(compile.href).toBe(`${web}/-/jobs/817`);
	expect(
		within(within(shown()).getByRole("list", { name: "test jobs" })).getAllByRole("listitem"),
	).toHaveLength(2);
	const suite = within(shown()).getByRole("row", { name: /Route editor/u });
	expect(
		within(suite)
			.getAllByRole("cell")
			.map((cell) => cell.textContent),
	).toStrictEqual(["Failed1", "Errors1", "Skipped0", "Passed12", "Total14"]);

	// The changes hold the file with the comment on its line.
	await user.click(sections.getByRole("tab", { name: /^Changes/u }));
	expect(shown().textContent).toContain(mapFile);
	expect(shown().textContent).toContain("return reload(route);");
	expect(shown().textContent).toContain("The route might be out of date.");

	const side = within(screen.getByRole("complementary", { name: "Merge request details" }));
	side.getByRole("link", { name: /^Lee Park/u });
	// A scoped label is two parts, with the colons for a screen reader between them.
	expect(side.getByText("type").parentElement?.textContent).toBe("type::bug");
});

it("opens one changed file of a GitLab merge request by its address", async () => {
	const address = `${serveGitLab(labRequest, mergeRequestDetail)}?type=gitlab.merge_request`;
	renderRouteAt(`${address}#file:${mapFile}`);
	await screen.findByText(mapFile, {}, ROUTE_RENDER_WAIT);
	const back = screen.getByRole("link", { name: "Back to merge request" });
	expect(back.getAttribute("href")).toBe(address);
	const main = screen.getByRole("main");
	expect(main.textContent).toContain("return reload(route);");
	expect(screen.queryByRole("tablist")).toBeNull();
	expect(main.textContent).not.toContain("Reloading a saved route");
});

it("opens a GitLab issue with its description and comments, without sections", async () => {
	renderRouteAt(serveGitLab(labIssue, issueDetail));
	const description = await screen.findByRole("region", { name: "Description" }, ROUTE_RENDER_WAIT);
	screen.getByRole("heading", { level: 1, name: /The map clears after a reload/u });
	expect(screen.queryByRole("tablist")).toBeNull();
	expect(description.textContent).toContain("When I reload a saved route, I see an empty map.");
	expect(screen.getByRole("region", { name: "Activity" }).textContent).toContain(
		"The map draws before the stops arrive.",
	);
	expect(screen.queryByText("Approved by")).toBeNull();
	expect(screen.queryByRole("button", { name: "View jobs" })).toBeNull();
});
