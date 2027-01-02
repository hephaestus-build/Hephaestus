import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, beforeEach, expect, it, vi } from "vitest";
import { boardPage } from "@/integrations/figma/components/work-fixtures";

import type {
	FigJamBoard,
	GetWorkItemResponse,
	GitHubDetail,
	OutlineDocumentPage,
	ReviewAnswers,
	WorkEvidence,
	WorkFinding,
} from "@/api/types.gen";
import { mergedPullRequest } from "@/app/activity-example";
import { merge, openPull } from "@/domain/items/token-fixtures";
import {
	issueDetail as gitHubIssue,
	mergeCommit,
	mergedBy,
	milestone,
	partialDetail,
	pullRequestDetail,
} from "@/integrations/github/components/work-fixtures";
import {
	issueDetail,
	mapFile,
	mergeRequestDetail,
	web,
} from "@/integrations/gitlab/components/work-fixtures";
import { documentPage } from "@/integrations/outline/components/work-fixtures";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { workItemKey } from "@/modules/context/queries/work/work-cache";
import { pull, issue } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { deferred } from "@/test/async";
import { cachedReadKey } from "@/test/cached-read-key";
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

const workPage = "/w/acme/work?view=workspace";
const path = "*/workspaces/:workspaceSlug/work/items/:itemId";
const documentPath = "*/workspaces/:workspaceSlug/work/outline/documents/:itemId";
const request = { id: "9007199254740993", kind: pull.kind, reference: pull };
const page = `/w/acme/work/items/${request.id}`;
const bug = { id: "902", kind: issue.kind, reference: issue };
// A link that has the reference of the work names its type in the address.
const requestLevel = `item:github.pull_request:${request.id}`;
const bugLevel = `item:github.issue:${bug.id}`;
const answersPath = "*/workspaces/acme/practices/reviews/:reviewId/answers";
const queryKey = workItemKey({ workspaceSlug: "acme", itemId: request.id });
const reviewId = "6a3f581d-338a-473c-9037-28ca4c36c17a";
const detail = {
	outcome: {
		reviewId,
		recordedAt: new Date("2026-10-19T13:32:00Z"),
		aboutYou: [],
		checkIds: ["14ba0646-d504-483f-af7d-a09ad34b2c31", "430a6fac-22ab-4c0c-ba8d-4c75f5a569a8"],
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
	checks: [
		{
			checkId: "14ba0646-d504-483f-af7d-a09ad34b2c31",
			question: "Is the regression covered?",
			status: "ANSWERED",
			answer: "No",
			interpretation: "NOT_MET",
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

beforeAll(async () => loadRouteCode(workPage, page), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get(answersPath, () => HttpResponse.json({ status: 404 }, { status: 404 })),
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
	);
});

it("waits for Show earlier, retries the same cursor and appends the remaining history", async () => {
	const cursors: (string | null)[] = [];
	const occurredAt = new Date("2026-10-19T12:55:00Z");
	const responses = [
		HttpResponse.json({
			content: [{ kind: "COMMENTED", occurredAt, text: "Can you check this?" }],
			nextCursor: "2",
		}),
		HttpResponse.json({ status: 503 }, { status: 503 }),
		HttpResponse.json({ content: [{ kind: "COMMENTED", occurredAt, text: "The first report." }] }),
	];
	server.use(
		http.get(path, () => HttpResponse.json({ ...detail, earlier: true, relations: [] })),
		http.get(`${path}/history`, ({ request: read }) => {
			cursors.push(new URL(read.url).searchParams.get("cursor"));
			return responses.shift();
		}),
	);
	const user = userEvent.setup();
	renderRouteAt(page);
	await screen.findByText(detail.github.body, {}, ROUTE_RENDER_WAIT);
	const more = await screen.findByRole("button", { name: "Show earlier" }, ROUTE_RENDER_WAIT);
	expect(cursors).toStrictEqual([]);
	await user.click(more);
	await screen.findByText("Can you check this?");
	await user.click(screen.getByRole("button", { name: "Show earlier" }));
	await waitFor(() => expect(cursors).toStrictEqual(["1", "2"]));
	const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Can you check this?")).not.toBeNull();
	await user.click(retry);
	await screen.findByText("The first report.");
	expect(cursors).toStrictEqual(["1", "2", "2"]);
	expect(screen.queryByRole("button", { name: "Show earlier" })).toBeNull();
	expect(screen.getAllByText("Can you check this?")).toHaveLength(1);
});

it("clears earlier pages when the next history read is refused", async () => {
	const responses = [
		HttpResponse.json({
			content: [
				{
					kind: "COMMENTED",
					occurredAt: new Date("2026-10-19T12:55:00Z"),
					text: "A comment in the earlier page.",
				},
			],
			nextCursor: "2",
		}),
		HttpResponse.json({ status: 403 }, { status: 403 }),
	];
	server.use(
		http.get(path, () => HttpResponse.json({ ...detail, earlier: true, relations: [] })),
		http.get(`${path}/history`, () => responses.shift()),
	);
	const user = userEvent.setup();
	renderRouteAt(page);
	await screen.findByText(detail.github.body, {}, ROUTE_RENDER_WAIT);
	await user.click(await screen.findByRole("button", { name: "Show earlier" }, ROUTE_RENDER_WAIT));
	await screen.findByText("A comment in the earlier page.");
	await user.click(screen.getByRole("button", { name: "Show earlier" }));
	await waitFor(() => expect(screen.queryByText("A comment in the earlier page.")).toBeNull());
	expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
	expect(screen.queryByRole("button", { name: "Show earlier" })).toBeNull();
});

it("reads each item once when the reader opens a linked item, and opens its review", async () => {
	const reads: string[] = [];
	server.use(readItems(reads));
	const { router, queryClient } = renderRouteAtWithRouter(`${workPage}&detail=${requestLevel}`);
	const user = userEvent.setup();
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
	expect(level.getByRole("list", { name: "Answers in this review" }).textContent).toContain(
		"1 not met",
	);
	await user.click(level.getByRole("link", { name: /Closes.*#41/u }));
	await screen.findByRole(
		"heading",
		{ level: 2, name: /Saved stops disappear/u },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByRole("link", { name: "Open review" })).toBeNull();
	expect(screen.queryByText("Is the regression covered?")).toBeNull();
	expect(screen.queryByText("retain-stops")).toBeNull();
	expect(router.state.location.search.detail).toBe(bugLevel);
	expect(reads).toStrictEqual([`acme/${request.id}`, "acme/902"]);
	// The way back names the item that went, and its answer does not stay behind for the name.
	await waitFor(() => expect(queryClient.getQueryData(queryKey)).toBeUndefined());
	await user.click(await screen.findByRole("button", { name: /Back to.*Save the last stop/u }));
	// Its answer is gone, so the way back reads the item again.
	await screen.findByRole("heading", { level: 2, name: /Save the last stop/u }, ROUTE_RENDER_WAIT);
	await user.click(screen.getByRole("button", { name: "Close" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(router.state.location.search.detail).toBeUndefined();
	expect(router.state.location.pathname).toBe("/w/acme/work");
});

it("opens an item of an address without a type as a level over Work, and a linked item in its place", async () => {
	const reads: string[] = [];
	server.use(readItems(reads));
	const { router } = renderRouteAtWithRouter(`${workPage}&detail=item:${request.id}`);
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
		http.get("*/workspaces/acme/work/items", () =>
			HttpResponse.json({
				content: [
					{ id: request.id, type: "github.pull_request", reference: pull, people: [] },
					{ id: bug.id, type: "github.issue", reference: issue, people: [] },
				],
			}),
		),
		readItems([]),
	);
	const list = "list:tool=github";
	const { router } = renderRouteAtWithRouter(`${workPage}&detail=${list}&detail=${requestLevel}`);
	const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
	// The first row of the list: no row before it.
	const next = await level.findByRole("link", { name: "Next work" }, ROUTE_RENDER_WAIT);
	expect(level.getByRole("button", { name: "Previous work" }).hasAttribute("disabled")).toBe(true);
	const entry = router.history.location.state.__TSR_index;

	const user = userEvent.setup();
	await user.click(next);
	// A step takes the type from the row that it goes to.
	await waitFor(() => expect(router.state.location.search.detail).toStrictEqual([list, bugLevel]));
	expect(router.history.location.state.__TSR_index).toBe(entry);
	expect(router.state.location.state.workTrail).toBeUndefined();
	// The row after has a level of its own, with the last row's controls.
	const previous = await screen.findByRole("link", { name: "Previous work" }, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("button", { name: "Next work" }).hasAttribute("disabled")).toBe(true);

	await user.click(previous);
	await waitFor(() =>
		expect(router.state.location.search.detail).toStrictEqual([list, requestLevel]),
	);
});

it("opens the work of a query as a level, an item on top with the rows' order, and closes back", async () => {
	const items = deferred();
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
		http.get("*/workspaces/acme/work/overview", () =>
			HttpResponse.json({
				asOf: "2026-10-19T13:40:00Z",
				from: "2026-09-19T00:00:00Z",
				to: "2026-10-20T00:00:00Z",
				tools: [],
				query: "",
				items: { content: [] },
			}),
		),
		http.get("*/workspaces/acme/work/items", async () => {
			await items.promise;
			return HttpResponse.json({
				content: [
					{ id: request.id, type: "github.pull_request", reference: pull, people: [] },
					{ id: bug.id, type: "github.issue", reference: issue, people: [] },
				],
			});
		}),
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
	const { router } = renderRouteAtWithRouter(`${workPage}&detail=${list}`);
	const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
	// The header is there with the level. Its body says that it loads, and then shows the rows.
	await level.findByText("Loading work…", undefined, ROUTE_RENDER_WAIT);
	level.getByRole("heading", { level: 2, name: "Pull requests" });
	items.resolve();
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
	const { router } = renderRouteAtWithRouter(`${workPage}&detail=list:chart=measures`);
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
		kind: "outline.document",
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
	["a level over Work", `${workPage}&detail=item:${request.id}`],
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
	["a level over Work", `${workPage}&detail=item:outline.document:${documentPage.work.item.id}`],
])("reads a document whose address names its type from Outline alone in %s", async (_, address) => {
	const lookups: string[] = [];
	server.use(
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
	server.use(http.get(path, () => HttpResponse.json(detail)));
	const targets: Element[] = [];
	using scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
		this: Element,
	) {
		targets.push(this);
	});
	renderRouteAt(`${workPage}&detail=item:${request.id}&at=DESCRIPTION:description`);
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
	screen.getByText("Is the regression covered?");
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

it("redirects old drawer addresses without showing a cached item after access changes", async () => {
	const access = deferred();
	server.use(
		http.get(path, async () => {
			await access.promise;
			return HttpResponse.json({ title: "Forbidden", status: 403 }, { status: 403 });
		}),
	);
	const client = testQueryClient();
	client.setQueryData(queryKey, detail);
	renderRouteAt(`${workPage}&detail=item:${request.id}`, client);
	const panel = screen;
	await screen.findByText("Loading work…", {}, ROUTE_RENDER_WAIT);
	const previous = panel.queryByText("Is the regression covered?");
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

it("shows what an answer rests on, and takes it away when the review can no longer be read", async () => {
	const [check] = detail.checks;
	assert(check);
	const quoted: WorkEvidence = {
		kind: "LOCATION",
		ofReviewedWork: true,
		open: true,
		quoteErased: false,
		partType: "changed_file",
		partKey: "route.test.ts",
		side: "NEW",
		startLine: 37,
		endLine: 37,
	};
	const finding: WorkFinding = {
		id: "finding-1",
		versionId: "version-1",
		quoteHidden: false,
		kind: "NEGATIVE",
		state: "ACTIVE",
		statement: "No test reloads the route.",
		basis: [],
		learning: [],
		explains: [check.checkId],
		evidence: [{ ...quoted, quote: "expect(route).toBeDefined()" }],
		disputes: [],
	};
	const answers = {
		criteria: [
			{
				key: "regression",
				question: check.question,
				form: "DECISION",
				options: [{ key: "no", label: "No", description: "", interpretation: "NOT_MET" }],
				complete: true,
				notChecked: [],
				checks: [
					{
						id: check.checkId,
						status: check.status,
						optionKey: "no",
						explanation: check.explanation,
						fromPerson: false,
						recordedAt: detail.outcome.recordedAt,
						people: [],
						evidence: [],
						disputes: [],
					},
				],
			},
		],
		findings: [
			finding,
			{ ...finding, id: "finding-2", state: "RESOLVED", statement: "The name is unclear." },
			{ ...finding, id: "finding-3", explains: ["another"], statement: "Another answer." },
		],
	} satisfies ReviewAnswers;
	server.use(
		http.get(path, () => HttpResponse.json(detail)),
		http.get(answersPath.replace(":reviewId", reviewId), () => HttpResponse.json(answers)),
	);
	const client = renderRouteAt(page);
	const quote = await screen.findByText("expect(route).toBeDefined()", {}, ROUTE_RENDER_WAIT);
	expect(quote.closest("[id^=check-]")?.id).toBe(`check-${check.checkId}`);
	screen.getByText("No test reloads the route.");
	screen.getByText("route.test.ts, line 37");
	expect(screen.getAllByText(check.explanation)).toHaveLength(1);
	expect(screen.queryByText("The name is unclear.")).toBeNull();
	expect(screen.queryByText("Another answer.")).toBeNull();

	server.use(http.get(answersPath, () => HttpResponse.json({ status: 404 }, { status: 404 })));
	await act(async () => {
		await client.invalidateQueries({
			queryKey: cachedReadKey("getReviewAnswers", { workspaceSlug: "acme", reviewId }),
		});
	});
	await waitFor(() => expect(screen.queryByText("No test reloads the route.")).toBeNull());
	expect(screen.queryByText("expect(route).toBeDefined()")).toBeNull();
	screen.getByText(check.explanation);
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

it("links a staff review to Reviews without requesting the author's personal checks", async () => {
	const ownReads: string[] = [];
	const outcome = {
		...detail.outcome,
		reviewedPerson: { id: "17", displayName: "Sam Rivera" },
		aboutYou: [],
		checkIds: [],
	};
	server.use(
		http.get(path, () => HttpResponse.json({ ...detail, outcome, checks: undefined })),
		http.get(answersPath, ({ request: read }) => {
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
	expect(screen.queryByText("Is the regression covered?")).toBeNull();
	// Even a stray result from the personal response cannot change the audience.
	server.use(
		http.get(path, () =>
			HttpResponse.json({
				...detail,
				outcome: { ...outcome, checkIds: detail.outcome.checkIds },
			}),
		),
	);
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	expect(screen.queryByText("Is the regression covered?")).toBeNull();
	expect(ownReads).toStrictEqual([]);
	server.use(
		http.get(path, () => HttpResponse.json({ ...detail, outcome: undefined, checks: undefined })),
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

	// The level of the item over Work asks about the item.
	router.history.push(`${workPage}&detail=${requestLevel}`);
	const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
	await level.findByText("Keep the retry here.", {}, ROUTE_RENDER_WAIT);
	const [askAboutItem] = level.getAllByRole("button", { name: "Ask Hephaestus" });
	assert(askAboutItem);
	await user.click(askAboutItem);
	await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/conversation"));
	await screen.findByText(/^About .*Save the last stop/u);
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

const hubRequest = { id: "18", kind: openPull.kind, reference: openPull };

function serveGitHub(item: GetWorkItemResponse["item"], github: GitHubDetail) {
	server.use(
		http.get(path, () =>
			HttpResponse.json({ item, asOf: detail.asOf, history: [], relations: [], github }),
		),
	);
	return `/w/acme/work/items/${item.id}`;
}

/** The text of the page of the pull request or the issue, once the view of the tool is there. */
async function gitHubPage() {
	await screen.findByRole("heading", { level: 2, name: "Description" }, ROUTE_RENDER_WAIT);
	return screen.getByRole("main").textContent;
}

const closing = { closedAt: detail.asOf, closedBy: mergedBy };

it.each<[string, GitHubDetail, string[], string[]]>([
	[
		"open",
		pullRequestDetail,
		[
			"#18Pull request Open",
			"wants to merge 2 commits into main from fix/save-last-stop",
			"Changes approved",
			"All checks have passed",
			"No conflicts with base branch",
			// The reviewer who approved, then the team whose review is asked.
			"ReviewersCPcasey\u2060 (opens in a new tab)TransitAssignees",
		],
		["Merge commit", "closed this"],
	],
	[
		"draft with failing checks and a conflict",
		{
			...pullRequestDetail,
			work: {
				...pullRequestDetail.work,
				isDraft: true,
				checks: "FAILURE",
				reviewDecision: "CHANGES_REQUESTED",
			},
			merge: { mergeable: false, mergeStateStatus: "DIRTY" },
		},
		[
			"#18Pull request Draft",
			"Changes requested",
			"Checks failing",
			"This branch has conflicts that must be resolved",
		],
		["All checks have passed"],
	],
	[
		"merged",
		{
			...pullRequestDetail,
			work: { ...pullRequestDetail.work, state: "MERGED" },
			merge: {
				mergedBy,
				mergedAt: detail.asOf,
				mergeCommitSha: mergeCommit.sha,
				mergeCommitUrl: mergeCommit.url,
			},
		},
		[
			"#18Pull request Merged",
			"casey\u2060 (opens in a new tab) merged 2 commits into main from",
			"Merge commit7c31f0a",
		],
		["Changes approved", "All checks have passed"],
	],
	[
		"merged by nobody that the tool names",
		{
			...pullRequestDetail,
			work: { ...pullRequestDetail.work, state: "MERGED" },
			sourceBranch: undefined,
			targetBranch: undefined,
			merge: undefined,
		},
		["ari-r\u2060 (opens in a new tab) opened this pull request"],
		["Merge commit", " into "],
	],
	[
		"closed",
		{ ...pullRequestDetail, ...closing, work: { ...pullRequestDetail.work, state: "CLOSED" } },
		[
			"#18Pull request Closed",
			"wanted to merge 2 commits into main from fix/save-last-stop",
			"closed thison Oct 19",
		],
		["Changes approved"],
	],
])("says where a pull request of GitHub stands: %s", async (_, github, said, unsaid) => {
	renderRouteAt(serveGitHub(hubRequest, github));
	const text = await gitHubPage();
	expect(said.filter((words) => !text.includes(words))).toStrictEqual([]);
	expect(unsaid.filter((words) => text.includes(words))).toStrictEqual([]);
});

it.each<[GitHubDetail["merge"], string]>([
	[{ mergeStateStatus: "BLOCKED" }, "Merging is blocked"],
	[{ mergeStateStatus: "BEHIND" }, "This branch is out-of-date with the base branch"],
	[{ mergeStateStatus: "CLEAN" }, "No conflicts with base branch"],
])("says what GitHub reports about the merge: %j", async (reported, words) => {
	const work = { ...pullRequestDetail.work, checks: undefined, reviewDecision: undefined };
	renderRouteAt(serveGitHub(hubRequest, { ...pullRequestDetail, work, merge: reported }));
	await expect(gitHubPage()).resolves.toContain(words);
});

it("says which parts of a GitHub pull request the tool sent only in part", async () => {
	renderRouteAt(serveGitHub(hubRequest, partialDetail));
	const text = await gitHubPage();
	const said = [
		"Only some comments are available.",
		"Only some commits are available.",
		"Some checks may be missing.",
		"Only some changes are available.",
		"Some lines are unavailable.",
		"Outdated",
		"Removed account",
		"Unknown account",
	];
	expect(said.filter((words) => !text.includes(words))).toStrictEqual([]);
});

it("says who closed a GitHub issue, and that its milestone is closed", async () => {
	const address = serveGitHub(bug, {
		...gitHubIssue,
		...closing,
		work: { ...gitHubIssue.work, state: "CLOSED" },
		milestone: { ...milestone, state: "CLOSED" },
	});
	renderRouteAt(address);
	const text = await gitHubPage();
	expect(text).toContain("#41Issue Closed");
	expect(text).toContain("casey\u2060 (opens in a new tab)closed thison Oct 19");
	expect(text).toContain("Route editor 2\u2060 (opens in a new tab)Closed");
	expect(text).not.toContain("Due by");
	expect(screen.queryByRole("tablist")).toBeNull();
});

it("leaves out the side column of a GitHub issue that has nothing for it", async () => {
	renderRouteAt(
		serveGitHub(bug, {
			work: { ...gitHubIssue.work, author: undefined },
			labels: [],
			discussions: { partial: false, threads: [] },
		}),
	);
	await gitHubPage();
	expect(screen.queryByRole("complementary", { name: "Issue details" })).toBeNull();
});

const routeFile = "src/route-editor/route.ts";

it.each([
	["the whole file", `file:${routeFile}`, "export function saveRoute", "return stops"],
	["a new line", `file:${routeFile}:NEW:24`, "save(stops);", "Saved stops"],
	["a removed line", `file:${routeFile}:OLD:24`, "save(trimStops(stops));", "Saved stops"],
	[
		"a removed file",
		"file:src/route-editor/trim-stops.ts",
		"return stops.slice(0, -1);",
		"saveRoute(",
	],
])("opens %s of a GitHub pull request by its address", async (_, anchor, shows, hides) => {
	const address = `${serveGitHub(hubRequest, pullRequestDetail)}?type=github.pull_request`;
	renderRouteAt(`${address}#${anchor}`);
	const back = await screen.findByRole("link", { name: "Back to pull request" }, ROUTE_RENDER_WAIT);
	expect(back.getAttribute("href")).toBe(address);
	const main = screen.getByRole("main");
	await waitFor(() => expect(main.textContent).toContain(shows), ROUTE_RENDER_WAIT);
	expect(main.textContent).not.toContain(hides);
	expect(screen.queryByRole("tablist")).toBeNull();
});

it("opens only the cited board section and restores the other notes on return", async () => {
	const { id } = boardPage.work.item;
	server.use(
		http.get(`*/workspaces/acme/work/figma/boards/${id}`, () => HttpResponse.json(boardPage)),
	);
	const { router } = renderRouteAtWithRouter(`/w/acme/work/items/${id}?type=figma.board`);
	const side = within(
		await screen.findByRole("complementary", { name: "Board details" }, ROUTE_RENDER_WAIT),
	);
	const other = "Tell me when it opens again.";
	screen.getByText(other);
	await userEvent.click(side.getByRole("link", { name: "What we try next" }));
	await waitFor(() => expect(screen.queryByText(other)).toBeNull());
	await screen.findByText("Keep the stop. Mark it closed.");
	expect(router.state.location.hash).toBe("section:12:20");
	await act(async () => router.history.back());
	await screen.findByText(other);
	screen.getByText("Show the reopening date under the name.");
});

it("warns about incomplete GitHub checks and opens the removed line alone", async () => {
	server.use(http.get(path, () => HttpResponse.json({ ...detail, github: partialDetail })));
	const { router } = renderRouteAtWithRouter(page);
	const user = userEvent.setup();
	const views = within(
		await screen.findByRole("tablist", { name: "Pull request views" }, ROUTE_RENDER_WAIT),
	);
	await user.click(views.getByRole("tab", { name: "Checks" }));
	const checks = within(shown());
	checks.getByText("Some checks may be missing.");
	checks.getByText("Lint");
	expect(checks.queryByRole("link", { name: /Lint/u })).toBeNull();
	await user.click(views.getByRole("tab", { name: "Commits" }));
	expect(shown().textContent).toContain("31c0de9");
	await user.click(views.getByRole("tab", { name: /Files changed/u }));
	const files = within(shown());
	files.getByText("Only some changes are available.");
	expect(files.queryByText("This uses the old editor.")).toBeNull();
	await user.click(files.getByRole("link", { name: "Original line 6" }));
	await screen.findByText("Selected original line", {}, ROUTE_RENDER_WAIT);
	expect(router.state.location.hash).toBe("file:src/legacy.ts:OLD:6");
	expect(screen.getByRole("main").textContent).toContain("save(previous);");
	expect(screen.getByRole("main").textContent).not.toContain("save(stops);");
});

it("opens a cited table note without exposing the rest of the submitted board", async () => {
	const { id } = boardPage.work.item;
	const board = {
		...boardPage.board,
		extent: "PART_OF_PAGE",
		leftOut: [
			{ reason: "IMAGE", count: 2 },
			{ reason: "NOT_PLACED", count: 1 },
		],
		nodes: [
			{
				kind: "TABLE",
				id: "t",
				rows: 2,
				columns: 2,
				headerRow: true,
				headerColumn: true,
				cells: [
					{ id: "a", row: 0, column: 0, text: "Stop" },
					{ id: "b", row: 0, column: 1, text: "Date" },
					{ id: "c", row: 1, column: 0, text: "Central" },
				],
			},
			{ kind: "NOTE", id: "n", form: "sticky", cellId: "c", text: "Ask the operator." },
			{ kind: "NOTE", id: "loose", form: "sticky", text: "Confirm the date." },
			{
				kind: "CONNECTOR",
				id: "link",
				text: "",
				from: { kind: "ELEMENT", elementId: "c" },
				to: { kind: "OUTSIDE" },
			},
		],
	} satisfies FigJamBoard;
	server.use(
		http.get(`*/workspaces/acme/work/figma/boards/${id}`, () =>
			HttpResponse.json({ ...boardPage, board }),
		),
	);
	renderRouteAtWithRouter(`/w/acme/work/items/${id}?type=figma.board`);
	const cell = await screen.findByRole("rowheader", { name: /Central/u }, ROUTE_RENDER_WAIT);
	screen.getByRole("cell", { name: "Not sent" });
	screen.getByText("Central → an item that was not sent");
	screen.getByText("2 images");
	screen.getByText("1 note on a table");
	screen.getByText("Confirm the date.");
	await userEvent.click(within(cell).getByRole("link", { name: /Ask the operator/u }));
	await waitFor(() => expect(screen.queryByRole("table")).toBeNull());
	screen.getByText("Ask the operator.");
	expect(screen.queryByText("Confirm the date.")).toBeNull();
});
