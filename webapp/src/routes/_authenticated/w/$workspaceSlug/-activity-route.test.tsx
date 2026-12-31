import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, assert, beforeEach, describe, expect, it, vi } from "vitest";
import { chartLevelId } from "@/areas/work/chart-level";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { listLevel } from "@/integrations/levels/level-kinds";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";

import { listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import type {
	Visibility,
	Tool,
	WorkCounts,
	WorkDurations,
	WorkspaceMembership,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { apiPathOf } from "@/test/api-path";
import { deferred } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme/work?view=yours",
			"/w/acme/work?view=workspace",
			"/w/acme/practices?view=yours",
			"/w/acme/admin/members",
			"/w/acme/admin/settings",
			"/settings",
		),
	ROUTE_RENDER_WAIT.timeout,
);

// The end of a list asks for the next page as it scrolls into view, which jsdom cannot report.
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

const counts = {
	contributions: 5,
	pullRequestsOpened: 2,
	pullRequestsMerged: 1,
	pullRequestsReviewed: 3,
	peopleHelped: 2,
	issuesOpened: 0,
	comments: 4,
	activeWeeks: 1,
};
const people = {
	actionSeries: { days: [], weeks: [] },
	from: "2026-09-01T00:00:00Z",
	to: "2026-10-01T00:00:00Z",
	// The server lists people by id, not by name: a tie must still read in name order.
	people: ["bob", "ada-lrz"].map((login) => ({
		person: {
			id: login === "bob" ? 8 : 7,
			login,
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "person",
				id: login === "bob" ? "8" : "7",
				title: login === "bob" ? "Bob" : "Ada",
			}),
		},
		kind: "PERSON",
		counts: { ...counts, pullRequestsReviewed: login === "bob" ? 9 : 3 },
		weeks: [{ start: "2026-09-21T00:00:00Z", contributions: counts.contributions }],
	})),
	automation: [],
	coverage: { completeRepositories: 1, totalRepositories: 1 },
	highlights: { firstContributors: [] },
	repositories: [],
	teams: [],
};

const personDetail = {
	actionSeries: { days: [], weeks: [] },
	from: people.from,
	to: people.to,
	person: people.people[1]?.person,
	kind: "PERSON",
	counts,
	breakdown: {
		pullRequestsClosed: 0,
		approvals: 2,
		changeRequests: 1,
		commentReviews: 0,
		discussionComments: 4,
		codeComments: 0,
		issuesClosed: 0,
	},
	weeks: [
		{
			start: "2026-09-21T00:00:00Z",
			counts,
			breakdown: {
				pullRequestsClosed: 0,
				approvals: 2,
				changeRequests: 1,
				commentReviews: 0,
				discussionComments: 4,
				codeComments: 0,
				issuesClosed: 0,
			},
		},
	],
	repositories: [],
};

/** The reference of a merged pull request, as a row of the table has it. */
function pullRequest(id: number) {
	return exampleWireReference({
		provider: "GITHUB",
		kind: "scm.pull_request",
		id: String(id),
		title: `Pull request ${id}`,
		nativeLabel: `#${id}`,
		url: `https://github.com/acme/app/pull/${id}`,
		state: { code: "MERGED", name: "Merged" },
	});
}

function adaMembership(
	role: WorkspaceMembership["role"],
	identities: Wire<WorkspaceMembership>["account"]["identities"] = [
		{
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "identity",
				id: "ada-lrz",
				nativeLabel: "ada-lrz",
				title: "Ada",
			}),
		},
	],
): Wire<WorkspaceMembership> {
	return {
		account: { id: "70", status: "ACTIVE", displayName: "Ada", identities },
		role,
		joinedAt: "2026-01-01T00:00:00Z",
		leftAt: null,
		hidden: false,
		inReviewScope: true,
		eligibleForPracticeReview: true,
		roleSource: "PROVIDER",
	};
}

/** A workspace with practice reviews off, as a new one starts, and the reader's role in it. */
function servePracticesOff(readerRole: WorkspaceMembership["role"]) {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: false })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(adaMembership(readerRole)),
		),
	);
}

const thread = exampleReference({ provider: "SLACK", kind: "chat.thread", id: "301" });
const guide = exampleReference({ provider: "OUTLINE", kind: "docs.document", id: "401" });
const workSources = [thread, guide];
const codeSources = [
	exampleReference({ provider: "GITLAB", kind: "scm.pull_request", id: "1219" }),
	exampleReference({ provider: "GITHUB", kind: "scm.pull_request", id: "2219" }),
];
const connectedWorkspace = workspaceListItem("acme", { activitySources: codeSources, workSources });

/** Two tools outside code of that workspace, the counts of both, and the workspace after the first left. */
function twoToolsOfWhichOneLeaves() {
	const left = thread.origin;
	const stays = guide.origin;
	const answer = {
		current: {
			counts: [
				{ origin: left, kind: "REPLIED", day: people.from, count: 417 },
				{ origin: stays, kind: "REVISED", day: people.from, count: 523 },
			],
			from: people.from,
			to: people.to,
		},
	};
	const without = workspaceListItem("acme", {
		activitySources: codeSources,
		workSources: workSources.filter(({ origin }) => origin.sourceKey !== left.sourceKey),
	});
	return { left, stays, answer, without };
}

type TestRouter = ReturnType<typeof renderRouteAtWithRouter>["router"];

/** Opens the list of all work of GitHub over the page. */
async function openWorkOfGitHub(router: TestRouter) {
	await act(async () => {
		await router.navigate({
			to: ".",
			search: (previous) => ({
				...previous,
				...detailSearch(listLevel(chartLevelId({ query: { tool: ["github"] } }))),
			}),
		});
	});
}

/**
 * Three connections of one code tool, the people and the work of each, and the workspace after
 * the first left. The second and the third must not stand in for the first.
 */
function threeConnectionsOfWhichOneLeaves() {
	const names = ["Zed", "Yan", "Xia"];
	const opened = [400, 20, 3];
	const keys = ["17", "18", "19"];
	const sites = keys.map((sourceKey) =>
		exampleWireReference({
			provider: "GITHUB",
			kind: "site",
			id: sourceKey,
			host: "github.com",
			sourceKey,
			title: `org-${sourceKey}`,
		}),
	);
	const groups = sites.map((source, index) => ({
		source,
		people: {
			...people,
			actionSeries: {
				weeks: [],
				days: [
					{
						start: people.from,
						actions: [{ kind: "PULL_REQUEST_OPENED", count: opened[index] }],
					},
				],
			},
			people: [
				{
					person: {
						id: 30 + index,
						login: `member-${index}`,
						reference: exampleWireReference({
							provider: "GITHUB",
							kind: "person",
							id: String(30 + index),
							sourceKey: source.origin.sourceKey,
							title: names[index],
						}),
					},
					kind: "PERSON",
					counts,
					// The table lists a person by their latest work.
					lastWork: { occurredAt: "2026-09-27T09:00:00Z" },
					weeks: [{ start: "2026-09-21T00:00:00Z", contributions: counts.contributions }],
				},
			],
		},
	}));
	const rows = sites.map(({ origin }, index) => ({
		id: `work:${70 + index}`,
		type: "github.pull_request",
		reference: { ...pullRequest(70 + index), origin },
		status: "merged",
		people: [],
		lastEventAt: "2026-09-27T09:00:00Z",
	}));
	return {
		keys,
		groups,
		rows,
		all: workspaceListItem("acme", { activitySources: sites }),
		without: workspaceListItem("acme", { activitySources: sites.slice(1) }),
	};
}

async function openCopy(user: UserEvent) {
	await user.click(await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT));
}

/** Answers what waits for the reader: the reviews that are asked of them, and their own work that came back or is approved. */
function serveAttention(
	{
		reviews = [],
		returned = [],
		approved = [],
	}: Partial<Record<"reviews" | "returned" | "approved", unknown[]>>,
	record?: (request: Request) => void,
) {
	return http.get("*/workspaces/acme/work/items", ({ request }) => {
		record?.(request);
		const status = new URL(request.url).searchParams.get("status") ?? "";
		const parts = new Map([
			["review", reviews],
			["changes", returned],
			["merge", approved],
		]);
		return HttpResponse.json({ content: parts.get(status) ?? [] });
	});
}

/** The table of Work with one group: the four pull requests of a period. */
const ONE_TYPE = {
	asOf: "2026-09-30T12:00:00Z",
	groups: [
		{
			by: { type: "github.pull_request" },
			query: "of=activity&type=github.pull_request",
			count: 4,
			latest: [],
		},
	],
	moreGroups: false,
	incomplete: [],
} satisfies Wire<WorkCounts>;

/** The table of the counts, as it stands now: a new answer draws it again. */
const activityTable = () => within(screen.getByRole("table", { name: "Activity" }));

describe("Your activity", () => {
	let reads: URL[] = [];
	const record = (request: Request) => {
		reads.push(new URL(request.url));
	};

	beforeEach(() => {
		reads = [];
		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, username: "ada" })),
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
			),
			http.get("*/workspaces/:workspaceSlug", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: true,
					ownActivitySources: [],
				}),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(adaMembership("MEMBER")),
			),
			http.get("*/workspaces/:workspaceSlug/activity/me/by-source", ({ request }) => {
				record(request);
				return HttpResponse.json([]);
			}),
		);
	});

	const readsOf = (path: string) => reads.filter((url) => apiPathOf(url).endsWith(path));

	it("starts with what connected tools counted for you, without a code account", async () => {
		const { origin } = thread;
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...connectedWorkspace, hasScmIdentity: false, ownActivitySources: [] }),
			),
			http.get("*/workspaces/acme/work/activity/summary", ({ request }) => {
				record(request);
				return HttpResponse.json({
					current: {
						counts: [{ origin, kind: "REPLIED", day: people.from, count: 17 }],
						from: people.from,
						to: people.to,
					},
				});
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		// The charts stand behind the cards of the tools.
		await user.click(
			await screen.findByRole("button", { name: "Show all charts" }, ROUTE_RENDER_WAIT),
		);
		const activity = await screen.findByRole("table", { name: "Activity" });
		within(activity).getByText("17");
		expect(
			readsOf("/work/activity/summary").map((read) => read.searchParams.get("own")),
		).toStrictEqual(["true"]);
		// No tool with code is the reader's: no table of open work and no account prompt.
		expect(screen.queryByRole("table", { name: "Work" })).toBeNull();
		expect(screen.queryByText("No connected account")).toBeNull();
	});

	it("draws the last year of your own work", async () => {
		serveGitHubRequests();
		serveOwnAccount();
		server.use(
			http.get("*/workspaces/acme/work/counts", ({ request }) => {
				record(request);
				return answerCounts(request, yearCountsOf(request));
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await user.click(
			await screen.findByRole("button", { name: "Show weeks as table" }, ROUTE_RENDER_WAIT),
		);
		screen.getByRole("table", { name: "Pull requests by week" });
		expect(yearReadsOf(readsOf("/work/counts"))).toStrictEqual([
			{ of: "activity", tool: ["github"], type: [], person: ["me"], by: "type" },
			{ of: "activity", tool: [], type: ["github.pull_request"], person: ["me"], by: "day" },
		]);
	});

	it("drops what a tool counted for you when it left the workspace, and keeps the other tool", async () => {
		const { left, stays, answer, without } = twoToolsOfWhichOneLeaves();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...connectedWorkspace, hasScmIdentity: false, ownActivitySources: [] }),
			),
			http.get("*/workspaces/acme/work/activity/summary", () => HttpResponse.json(answer)),
		);
		const user = userEvent.setup();
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=yours");
		// The charts stand behind the cards of the tools.
		await user.click(
			await screen.findByRole("button", { name: "Show all charts" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("table", { name: "Activity" });
		activityTable().getByText("417");
		activityTable().getByText("523");
		expect(activityTable().getAllByText(left.name).length).toBeGreaterThan(0);

		// The address stays, so the reads keep their answers, which still hold the tool that left.
		server.use(http.get("*/workspaces", () => HttpResponse.json([without])));
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		});
		await waitFor(() => expect(activityTable().queryByText("417")).toBeNull());
		expect(activityTable().queryAllByText(left.name)).toHaveLength(0);
		activityTable().getByText("523");
		expect(activityTable().getAllByText(stays.name).length).toBeGreaterThan(0);
	});

	it("reads what waits for you again when a connection left the workspace, and drops its work", async () => {
		const { keys, rows, all, without } = threeConnectionsOfWhichOneLeaves();
		const waiting = rows.map((row) => ({ ...row, status: "review" }));
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([all])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...all, hasScmIdentity: true, ownActivitySources: keys }),
			),
			http.get("*/workspaces/acme/activity/me/by-source", () => HttpResponse.json([])),
			serveAttention({ reviews: waiting }),
		);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=yours");
		await screen.findByText("Pull request 70", undefined, ROUTE_RENDER_WAIT);
		screen.getByText("Pull request 71");

		server.use(
			http.get("*/workspaces", () => HttpResponse.json([without])),
			serveAttention({ reviews: waiting.slice(1) }),
		);
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		});
		await waitFor(() => expect(screen.queryByText("Pull request 70")).toBeNull());
		await screen.findByText("Pull request 71");
		screen.getByText("Pull request 72");
	});

	it("starts with the card of your code tool: your requests merged, then opened, your reviews and your issues closed", async () => {
		const [site] = listSources(["17"]);
		serveOwnAccount();
		const current = {
			...personDetail,
			actionSeries: {
				weeks: [],
				days: [
					{
						start: people.from,
						actions: [
							{ kind: "ISSUE_CLOSED", count: 2 },
							{ kind: "REVIEW_APPROVED", count: 3 },
							{ kind: "PULL_REQUEST_OPENED", count: 7 },
							{ kind: "PULL_REQUEST_MERGED", count: 4 },
						],
					},
				],
			},
		};
		server.use(
			http.get("*/workspaces/acme/activity/me/by-source", () =>
				HttpResponse.json([{ source: site, current }]),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await screen.findByText("pull requests merged", undefined, ROUTE_RENDER_WAIT);
		const overview = screen.getByRole("region", { name: "Overview" });
		within(overview).getByText("GitHub");
		expect(overview.textContent).toMatch(
			/4\s*pull requests merged.*7\s*pull requests opened.*3\s*reviews.*2\s*issues closed/u,
		);
	});

	it("lists your drafts as they are now, and what you reviewed in the period", async () => {
		serveGitHubRequests();
		serveOwnAccount();
		server.use(
			http.get("*/workspaces/acme/work/counts", ({ request }) => {
				record(request);
				return answerCounts(request, NO_COUNT);
			}),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=yours&from=2026-09-01&to=2026-09-30",
		);
		const page = within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT));
		// Your own view is about nobody else.
		expect(page.queryByRole("combobox", { name: "Person" })).toBeNull();
		const choose = async (filter: string, name: string) => {
			await user.click(await page.findByRole("combobox", { name: filter }));
			await user.click(await screen.findByRole("option", { name }));
			await user.keyboard("{Escape}");
		};
		await choose("Status", "Draft");
		await choose("Role", "Author");
		await waitFor(() =>
			expect(router.state.location.search).toMatchObject({
				status: "draft",
				role: "author",
			}),
		);
		await waitFor(() =>
			expect(lastQuestionOf(readsOf("/work/counts"))).toBe(
				"by=type&person=me&role=author&status=draft",
			),
		);

		await user.click(page.getByRole("button", { name: "Clear status" }));
		await choose("Role", "Reviewed");
		await waitFor(() =>
			expect(lastQuestionOf(readsOf("/work/counts"))).toBe(
				"by=type&from=2026-09-01&person=me&role=reviewed&to=2026-10-01",
			),
		);
	});

	it("asks for your work of a tool in the days of the page, whatever its connections are", async () => {
		const { keys, all } = threeConnectionsOfWhichOneLeaves();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([all])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...all, hasScmIdentity: true, ownActivitySources: keys }),
			),
			http.get("*/workspaces/acme/activity/me/by-source", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/work/items", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: [] });
			}),
		);
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=yours&from=2026-09-01&to=2026-09-30",
		);
		await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT);
		await openWorkOfGitHub(router);
		await within(await screen.findByRole("dialog")).findByText("No work in this period");
		expect(
			readsOf("/work/items")
				.map(({ searchParams }) => Object.fromEntries(searchParams))
				.filter((query) => query.role === undefined),
		).toStrictEqual([
			{
				tool: "github",
				person: "me",
				of: "activity",
				from: "2026-09-01",
				to: "2026-10-01",
				size: "20",
			},
		]);
	});

	it("reads a custom period from local midnight of its first day to the night after its last", async () => {
		listSources(["17"]);
		serveOwnAccount();
		renderRouteAtWithRouter("/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31");

		await waitFor(
			() => expect(readsOf("/activity/me/by-source").length).toBeGreaterThan(0),
			ROUTE_RENDER_WAIT,
		);
		const [first] = readsOf("/activity/me/by-source");
		assert(first);
		expect(first.searchParams.get("range")).toBe("custom");
		expect(new Date(String(first.searchParams.get("from")))).toStrictEqual(new Date(2026, 2, 1));
		expect(new Date(String(first.searchParams.get("to")))).toStrictEqual(new Date(2026, 3, 1));
	});

	it("cancels a draft on Escape and writes a calendar range only after Apply", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31",
		);
		await user.click(
			await screen.findByRole("button", { name: /custom period/u }, ROUTE_RENDER_WAIT),
		);
		const picker = within(await screen.findByRole("dialog", { name: "Choose the days to count" }));
		const march = within(picker.getByRole("grid", { name: "March 2026" }));
		const apply = picker.getByRole<HTMLButtonElement>("button", { name: "Apply" });
		picker.getByText("1–31 March 2026");
		const start = march.getByRole("gridcell", { name: /\b12 March 2026/u });
		await user.click(start);
		expect(apply.disabled).toBe(false);
		expect(start.dataset.rangeStart).toBe("");
		picker.getByText("12 March 2026");
		await user.keyboard("{Escape}");
		expect(start.dataset.rangeStart).toBeUndefined();
		picker.getByText("1–31 March 2026");
		expect(apply.disabled).toBe(false);
		await user.click(start);
		await user.click(march.getByRole("gridcell", { name: /\b14 March 2026/u }));
		expect(router.state.location.href).toBe(
			"/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31",
		);
		await user.click(apply);
		await waitFor(() => {
			expect(router.state.location.href).toBe(
				"/w/acme/work?view=yours&from=2026-03-12&to=2026-03-14",
			);
		});
	});

	it("counts one day when Apply follows a single calendar pick", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31",
		);
		await user.click(
			await screen.findByRole("button", { name: /custom period/u }, ROUTE_RENDER_WAIT),
		);
		const picker = within(await screen.findByRole("dialog", { name: "Choose the days to count" }));
		await user.click(picker.getByRole("gridcell", { name: "Thursday, 12 March 2026" }));
		expect(router.state.location.href).toBe(
			"/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31",
		);
		await user.click(picker.getByRole("button", { name: "Apply" }));
		await waitFor(() => {
			expect(router.state.location.href).toBe(
				"/w/acme/work?view=yours&from=2026-03-12&to=2026-03-12",
			);
		});
	});

	it("tells a member with no connected account in the workspace how to connect one", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", {
						activitySources: [
							exampleReference({ provider: "GITHUB", kind: "site", id: "1", host: "github.com" }),
						],
					}),
				]),
			),
			http.get("*/workspaces/:workspaceSlug", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: false,
					ownActivitySources: [],
				}),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours");

		await screen.findByRole("heading", { name: "No connected account" }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: "Connect an account" }).getAttribute("href")).toBe(
			"/settings/account#connected-accounts",
		);
		expect(readsOf("/activity/me/by-source")).toStrictEqual([]);
	});

	it("offers no account link when there is no code source", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { activitySources: [] })]),
			),
			http.get("*/workspaces/:workspaceSlug", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: false,
					ownActivitySources: [],
				}),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await screen.findByRole("heading", { name: "No code activity to show" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: "Connect an account" })).toBeNull();
		expect(reads.filter((url) => apiPathOf(url).includes("/activity/"))).toStrictEqual([]);
	});

	it("counts the code of a tool only where you have an account in it", async () => {
		const { gitHub, gitLab } = twoCodeTools();
		serveOwnAccount();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(`/w/acme/work?view=yours&tool=${gitLab}`);
		await screen.findByRole("heading", { name: "No connected account" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/me/by-source")).toStrictEqual([]);

		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: "GitHub" }));
		await waitFor(() => expect(readsOf("/activity/me/by-source")).toHaveLength(1));
		expect(router.state.location.search.tool).toBe(gitHub);
		expect(screen.queryByRole("heading", { name: "No connected account" })).toBeNull();
	});

	it("says that charts are missing when it cannot tell whether you have an account", async () => {
		listSources(["17"]);
		server.use(
			http.get("*/workspaces/acme", () => HttpResponse.json({ status: 500 }, { status: 500 })),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await screen.findByText("We could not load all charts", undefined, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/me/by-source")).toStrictEqual([]);
	});

	it("starts with what waits for you, then your work of the period by type", async () => {
		const { rows } = threeConnectionsOfWhichOneLeaves();
		const [asked, returned, approved] = rows;
		const items: string[] = [];
		const counted: Record<string, string>[] = [];
		server.use(
			serveAttention(
				{
					reviews: [{ ...asked, status: "review" }],
					returned: [{ ...returned, status: "failed" }],
					approved: [{ ...approved, status: "merge" }],
				},
				(request) => {
					items.push(new URL(request.url).searchParams.toString());
				},
			),
			http.get("*/workspaces/acme/work/counts", ({ request }) => {
				counted.push(Object.fromEntries(new URL(request.url).searchParams));
				return HttpResponse.json(ONE_TYPE);
			}),
		);
		// The table had a group "by place". An address that still names it shows the first group.
		renderRouteAtWithRouter("/w/acme/work?view=yours&by=place&from=2026-09-01&to=2026-09-30");
		const waiting = within(
			await screen.findByRole("region", { name: "Needs your attention" }, ROUTE_RENDER_WAIT),
		);
		// The row is its tool's own row, and says why it waits in the words of its tool.
		expect(waiting.queryByRole("table")).toBeNull();
		await expect(waiting.findAllByText("Review requested")).resolves.toHaveLength(1);
		waiting.getByText("Pull request 71");
		waiting.getByText("Pull request 72");
		waiting.getByText("Changes approved");
		const table = within(await screen.findByRole("table", { name: "Work" }));
		table.getByRole("button", { name: "Pull requests" });
		table.getByRole("columnheader", { name: "Type" });
		expect(items).toStrictEqual([
			"person=me&role=reviewer&status=review&size=10",
			"person=me&role=author&status=changes&status=failed&size=10",
			"person=me&role=author&status=merge&size=10",
		]);
		expect(counted.filter(({ by }) => by === "type")).toStrictEqual([
			{ person: "me", of: "activity", from: "2026-09-01", to: "2026-10-01", by: "type" },
		]);
	});

	/** The reader's work in pages of these rows. A page without rows does not load. */
	function serveWork(pages: readonly (object[] | undefined)[]) {
		server.use(
			http.get("*/workspaces/acme/work/counts", () => HttpResponse.json(ONE_TYPE)),
			http.get("*/workspaces/acme/work/items", ({ request }) => {
				record(request);
				const page = Number(new URL(request.url).searchParams.get("cursor") ?? 0);
				const content = pages[page];
				return content === undefined
					? HttpResponse.json({ title: "Unavailable" }, { status: 400 })
					: HttpResponse.json({
							content,
							nextCursor: page + 1 < pages.length ? String(page + 1) : undefined,
						});
			}),
		);
	}
	const copyReads = () =>
		readsOf("/work/items").filter((url) => url.searchParams.get("size") === "50");

	it("copies the page's work, which it reads page by page when the preview opens", async () => {
		const { rows } = threeConnectionsOfWhichOneLeaves();
		serveWork([rows.slice(0, 2), rows.slice(2)]);
		const user = userEvent.setup();
		renderRouteAtWithRouter(
			"/w/acme/work?view=yours&type=github.pull_request&by=type&from=2026-09-01&to=2026-09-30",
		);
		await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT);
		expect(copyReads()).toHaveLength(0);

		await openCopy(user);
		const preview = await screen.findByLabelText("Text to copy");
		expect(preview.textContent).toContain("Pull request 70");
		expect(preview.textContent).toContain("Pull request 72");
		expect(preview.textContent).not.toContain("More work matches");
		// The text names other people's work, so the page tools do not get it.
		expect(preview.closest("[data-agent-hidden]")).not.toBeNull();
		const read = {
			type: "github.pull_request",
			person: "me",
			of: "activity",
			from: "2026-09-01",
			to: "2026-10-01",
			size: "50",
		};
		expect(copyReads().map(({ searchParams }) => Object.fromEntries(searchParams))).toStrictEqual([
			read,
			{ ...read, cursor: "1" },
		]);
		await user.click(screen.getByRole("button", { name: "Copy 3 items" }));
		await screen.findByText("Copied 3 items");
		await expect(navigator.clipboard.readText()).resolves.toBe(preview.textContent);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	});

	it("copies the first 1,000 items and says that there is more", async () => {
		const [row] = threeConnectionsOfWhichOneLeaves().rows;
		serveWork(
			Array.from({ length: 21 }, (_page, page) =>
				Array.from({ length: 50 }, (_row, index) => ({ ...row, id: `work:${page}.${index}` })),
			),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await openCopy(user);
		await screen.findByRole("button", { name: "Copy first 1,000 items" }, ROUTE_RENDER_WAIT);
		expect(screen.getByLabelText("Text to copy").textContent).toContain(
			"First 1,000 items. Days are in UTC.\nMore work matches than this list shows.",
		);
		expect(copyReads()).toHaveLength(20);
	});

	it("offers no part of the work when a later page of the copy does not load", async () => {
		const { rows } = threeConnectionsOfWhichOneLeaves();
		serveWork([rows, undefined]);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await openCopy(user);
		const dialog = within(await screen.findByRole("dialog", { name: "Copy as text" }));
		await dialog.findByText("We could not load the text");
		expect(dialog.queryByLabelText("Text to copy")).toBeNull();
		expect(dialog.queryByRole("button", { name: /^Copy/u })).toBeNull();
	});

	it("keeps the preview open when the browser refuses the clipboard", async () => {
		serveWork([threeConnectionsOfWhichOneLeaves().rows.slice(0, 2)]);
		const user = userEvent.setup();
		vi.spyOn(navigator.clipboard, "write").mockRejectedValue(new Error("denied"));
		vi.spyOn(navigator.clipboard, "writeText").mockRejectedValue(new Error("denied"));
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await openCopy(user);
		await user.click(await screen.findByRole("button", { name: "Copy 2 items" }));
		await screen.findByText(/could not copy/iu);
		expect(screen.getByRole("dialog", { name: "Copy as text" })).not.toBeNull();
	});

	it("keeps refused work hidden through a later failure, until an authorized read", async () => {
		const { keys, rows, all } = threeConnectionsOfWhichOneLeaves();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([all])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...all, hasScmIdentity: true, ownActivitySources: keys }),
			),
			http.get("*/workspaces/acme/activity/me/by-source", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/work/items", () => HttpResponse.json({ content: rows })),
		);
		const { router, queryClient } = renderRouteAtWithRouter("/w/acme/work?view=yours");
		await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT);
		await openWorkOfGitHub(router);
		const list = within(await screen.findByRole("dialog"));
		await list.findByText("Pull request 70");
		const answerWith = async (body: object, status: number) => {
			server.use(
				http.get("*/workspaces/acme/work/items", () => HttpResponse.json(body, { status })),
			);
			await act(async () => {
				await queryClient.invalidateQueries();
			});
		};

		await answerWith({ status: 403 }, 403);
		await waitFor(() => expect(list.queryByText("Pull request 70")).toBeNull());
		await answerWith({ status: 503 }, 503);
		await list.findByRole("button", { name: "Retry" });
		expect(list.queryByText("Pull request 70")).toBeNull();
		await answerWith({ content: rows }, 200);
		await list.findByText("Pull request 70");
	});
});

/** Serves these connections of GitHub, and gives them. */
function listSources(keys: string[]) {
	const activitySources = keys.map((sourceKey) =>
		exampleReference({
			provider: "GITHUB",
			kind: "site",
			id: sourceKey,
			host: "github.test",
			sourceKey,
		}),
	);
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { activitySources })]),
		),
	);
	return activitySources;
}

/** The reader has an account in the connection "17" alone. */
function serveOwnAccount() {
	server.use(
		http.get("*/workspaces/acme", () =>
			HttpResponse.json({
				...workspaceListItem("acme"),
				hasScmIdentity: true,
				ownActivitySources: ["17"],
			}),
		),
	);
}

/** One connection of GitHub, "17", and one of GitLab, "18", with the tool of each. */
function twoCodeTools() {
	const activitySources = [
		{ provider: "GITHUB", host: "github.com", sourceKey: "17" },
		{ provider: "GITLAB", host: "gitlab.test", sourceKey: "18" },
	].map((site) => exampleWireReference({ ...site, kind: "site", id: site.sourceKey }));
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { activitySources })]),
		),
		http.get("*/workspaces/acme/tools", () =>
			HttpResponse.json([
				GITHUB_TOOL,
				{ ...GITHUB_TOOL, key: "GITLAB", name: "GitLab", types: [] },
			]),
		),
	);
	return { activitySources, gitHub: "github", gitLab: "gitlab" };
}

const NO_COUNT = {
	asOf: "2026-12-30T10:00:00Z",
	groups: [],
	incomplete: [],
	moreGroups: false,
} satisfies Wire<WorkCounts>;

/** A type that GitHub names and that is no work of its own: a count refuses it. */
const REPOSITORY_TYPE = {
	key: "github.repository",
	kind: "scm.repository",
	name: { one: "repository", many: "repositories" },
	part: { one: "file", many: "files" },
	group: "code",
	events: [],
	onWork: [],
	peopleRoles: [],
	roles: [],
	statuses: [],
} satisfies Wire<Tool>["types"][number];

/** The counts as the server answers them: one refused type refuses the whole count. */
const answerCounts = (request: Request, answer: Wire<WorkCounts>) =>
	new URL(request.url).searchParams.getAll("type").includes(REPOSITORY_TYPE.key)
		? HttpResponse.json(
				{ status: 400, detail: "No tool has this type of work. Check the address." },
				{ status: 400 },
			)
		: HttpResponse.json(answer);

/**
 * GitHub as the read of the tools gives it: its pull requests, with its order and its words of their
 * statuses, and its repositories.
 */
const GITHUB_TOOL = {
	key: "GITHUB",
	name: "GitHub",
	activities: [],
	placeKinds: [],
	types: [
		{
			key: "github.pull_request",
			kind: "scm.pull_request",
			name: { one: "pull request", many: "pull requests" },
			part: { one: "file", many: "files" },
			group: "code",
			events: [],
			onWork: [],
			peopleRoles: [],
			roles: [],
			statuses: [
				{ code: "review", label: "Review requested", open: true, waitsFor: "REVIEWER" },
				{ code: "open", label: "No review requested", open: true },
				{ code: "changes", label: "Changes requested", open: true, waitsFor: "AUTHOR" },
				{ code: "merge", label: "Ready to merge", open: true, waitsFor: "AUTHOR" },
				{ code: "failed", label: "Checks failing", open: true, waitsFor: "AUTHOR" },
				{ code: "draft", label: "Draft", open: true, waitsFor: "AUTHOR" },
				{ code: "merged", label: "Merged", open: false },
				{ code: "closed", label: "Closed", open: false },
			],
		},
		REPOSITORY_TYPE,
	],
} satisfies Wire<Tool>;

/** One connection of GitHub, and the read of the tools that names its pull requests. */
function serveGitHubRequests() {
	listSources(["17"]);
	server.use(http.get("*/workspaces/acme/tools", () => HttpResponse.json([GITHUB_TOOL])));
}

/** Two hours to the first review of seven requests, three days to the merge of nine. */
const DURATIONS = new Map<string | null, Wire<WorkDurations>>([
	[
		"first-review",
		{
			asOf: NO_COUNT.asOf,
			measure: "first-review",
			groups: [
				{
					by: {},
					n: { count: 7, query: "reviewed" },
					median: 7200,
					quartiles: { lower: 3600, upper: 14_400 },
				},
			],
		},
	],
	[
		"merge",
		{
			asOf: NO_COUNT.asOf,
			measure: "merge",
			groups: [
				{
					by: {},
					n: { count: 9, query: "merged" },
					median: 259_200,
					quartiles: { lower: 86_400, upper: 432_000 },
				},
			],
		},
	],
]);
const durationsOf = (request: Request) =>
	DURATIONS.get(new URL(request.url).searchParams.get("measure"));

/** The query of the list that a link of the overview opens over the page. */
function listTargetOf(link: HTMLElement) {
	const target = new URL(String(link.getAttribute("href")), "http://localhost");
	return target.searchParams.get("detail")?.replace(/^list:/u, "");
}

/** Slack as the read of the tools gives it: its threads, which have no status. */
const SLACK_TOOL = {
	...GITHUB_TOOL,
	key: "SLACK",
	name: "Slack",
	types: GITHUB_TOOL.types.slice(0, 1).map((type) => ({
		...type,
		key: "slack.thread",
		kind: "chat.thread",
		name: { one: "thread", many: "threads" },
		statuses: [],
	})),
} satisfies Wire<Tool>;

const YEAR_COUNTS = new Map<string | null, Wire<WorkCounts>>([
	[
		"type",
		{
			...NO_COUNT,
			from: "2026-09-21T00:00:00Z",
			to: "2026-10-05T00:00:00Z",
			// One pull request was active on both days, so the week has fewer than its days together.
			groups: [
				{ by: { type: "github.pull_request" }, count: 6, weeks: [6, 0], latest: [], query: "" },
			],
		},
	],
	[
		"day",
		{
			...NO_COUNT,
			from: "2026-09-21T00:00:00Z",
			to: "2026-10-05T00:00:00Z",
			groups: [
				{ by: { day: "2026-09-22" }, count: 4, latest: [], query: "" },
				{ by: { day: "2026-09-23" }, count: 3, latest: [], query: "" },
			],
		},
	],
]);
/** The counts of the calendars, by type for the weeks and by day. Another count has no number. */
const yearCountsOf = (request: Request) =>
	YEAR_COUNTS.get(new URL(request.url).searchParams.get("by")) ?? NO_COUNT;
/** Nine merged pull requests, seven of them with a review. Another count has no number. */
const MERGED_COUNTS = new Map<string, Wire<WorkCounts>>([
	["merged", { ...NO_COUNT, total: { count: 9, query: "merged" } }],
	["merged first-review", { ...NO_COUNT, total: { count: 7, query: "reviewed" } }],
]);
const mergedCountsOf = (request: Request) => {
	const { searchParams } = new URL(request.url);
	const asked = [...searchParams.getAll("stage"), ...searchParams.getAll("measure")];
	return MERGED_COUNTS.get(asked.join(" ")) ?? NO_COUNT;
};

/** What the calendars asked, without their days, which follow the clock. The table names no tool and no type. */
const yearReadsOf = (reads: readonly URL[]) =>
	reads
		.filter(
			({ searchParams }) =>
				searchParams.has("of") && (searchParams.has("tool") || searchParams.has("type")),
		)
		.map(({ searchParams }) => ({
			of: searchParams.get("of"),
			tool: searchParams.getAll("tool"),
			type: searchParams.getAll("type"),
			person: searchParams.getAll("person"),
			by: searchParams.get("by"),
		}));

/** The counts of pull requests by status, with an answer for no other group. */
const countsByStatus = (request: Request): Wire<WorkCounts> => {
	const byStatus = new URL(request.url).searchParams.get("by") === "status";
	const group = {
		by: { status: "changes" },
		query: "status=changes&type=github.pull_request",
		count: 3,
		latest: [],
	};
	return { ...NO_COUNT, groups: byStatus ? [group] : [] };
};

/** The last question of these reads as text, its keys in the order of the alphabet. */
function lastQuestionOf(reads: readonly URL[]) {
	const query = new URLSearchParams(reads.at(-1)?.searchParams);
	query.sort();
	return query.toString();
}

describe("Workspace activity", () => {
	let reads: URL[] = [];
	let role: WorkspaceMembership["role"] = "MEMBER";
	const record = (request: Request) => {
		reads.push(new URL(request.url));
	};
	const readsOf = (path: string) => reads.filter((url) => apiPathOf(url).endsWith(path));
	const countsIn = (workspaceSlug: string) => readsOf(`/${workspaceSlug}/work/counts`);
	beforeEach(() => {
		reads = [];
		role = "MEMBER";
		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, username: "ada" })),
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
			http.get("*/workspaces/:workspaceSlug", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: true,
					ownActivitySources: [],
				}),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(adaMembership(role)),
			),
			http.get("*/workspaces/:workspaceSlug/activity/by-source", ({ request }) => {
				record(request);
				return HttpResponse.json([]);
			}),
			// The Overview reads what the other tools counted.
			http.get("*/workspaces/:workspaceSlug/work/activity/summary", ({ request }) => {
				record(request);
				return HttpResponse.json({ current: { counts: [], from: people.from, to: people.to } });
			}),
			// A count without a total: the reader can read this type of work nowhere.
			http.get("*/workspaces/:workspaceSlug/work/counts", ({ request }) => {
				record(request);
				return HttpResponse.json(NO_COUNT);
			}),
			// Durations without a group: the same, for the time to merge.
			http.get("*/workspaces/:workspaceSlug/work/durations", ({ request }) => {
				record(request);
				return HttpResponse.json({ asOf: NO_COUNT.asOf, measure: "merge", groups: [] });
			}),
		);
	});

	it("narrows the page to one tool, and shows every tool again", async () => {
		const { activitySources, gitHub, gitLab } = twoCodeTools();
		const opened = [41, 7];
		server.use(
			http.get("*/workspaces/acme/activity/by-source", () =>
				HttpResponse.json(
					activitySources.map((source, index) => ({
						source,
						people: {
							...people,
							actionSeries: {
								weeks: [],
								days: [
									{
										start: people.from,
										actions: [{ kind: "PULL_REQUEST_OPENED", count: opened[index] }],
									},
								],
							},
						},
					})),
				),
			),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			`/w/acme/work?view=workspace&tool=${gitHub}&type=github.pull_request&status=open`,
		);
		const page = within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT));
		await page.findAllByText("41");
		expect(page.queryAllByText("7")).toHaveLength(0);
		const choose = async (name: string) => {
			await user.click(page.getByRole("combobox", { name: "Tool" }));
			await user.click(await screen.findByRole("option", { name }));
		};

		// A type and its status belong to their tool, so another tool leaves them behind.
		await choose("GitLab");
		await waitFor(() =>
			expect(router.state.location.href).toBe(`/w/acme/work?view=workspace&tool=${gitLab}`),
		);
		await page.findAllByText("7");
		expect(page.queryAllByText("41")).toHaveLength(0);
		await waitFor(() =>
			expect(readsOf("/work/counts").map((url) => url.searchParams.get("tool"))).toContain(gitLab),
		);

		await choose("All tools");
		await waitFor(() => expect(router.state.location.href).toBe("/w/acme/work?view=workspace"));
		await page.findAllByText("41");
		page.getAllByText("7");
	});

	it("shows the work of one person, without the charts of everyone", async () => {
		serveGitHubRequests();
		const grace = { key: "member.8", name: "Grace Hopper", accounts: [] };
		server.use(
			http.get("*/workspaces/acme/people", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: [grace] });
			}),
			http.get("*/workspaces/acme/people/member.8", () => HttpResponse.json(grace)),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
		const person = await screen.findByRole("combobox", { name: "Person" }, ROUTE_RENDER_WAIT);
		// A role is that of a person, and the list of people loads as it opens.
		expect(screen.queryByRole("combobox", { name: "Role" })).toBeNull();
		expect(readsOf("/people")).toStrictEqual([]);
		await waitFor(() => expect(readsOf("/activity/by-source")).toHaveLength(1));

		await user.click(person);
		await user.type(await screen.findByRole("combobox", { name: "Search person options" }), "gra");
		await waitFor(() => expect(readsOf("/people").at(-1)?.searchParams.get("q")).toBe("gra"));
		await user.click(await screen.findByRole("option", { name: "Grace Hopper" }));
		await user.keyboard("{Escape}");
		await waitFor(() => expect(router.state.location.search.person).toBe("member.8"));
		await waitFor(() =>
			expect(lastQuestionOf(readsOf("/work/counts"))).toContain("person=member.8"),
		);
		expect(screen.queryByRole("region", { name: "Overview" })).toBeNull();

		await user.click(screen.getByRole("combobox", { name: "Role" }));
		await user.click(await screen.findByRole("option", { name: "Reviewed" }));
		await waitFor(() => expect(router.state.location.search.role).toBe("reviewed"));
		await user.click(screen.getByRole("button", { name: "Clear person" }));
		await waitFor(() => expect(router.state.location.href).toBe("/w/acme/work?view=workspace"));
	});

	it("keeps a person whose name it cannot read in the bar, and lets the reader remove them", async () => {
		server.use(
			http.get("*/workspaces/acme/people/member.9", () =>
				HttpResponse.json({ status: 404 }, { status: 404 }),
			),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&person=member.9");
		await screen.findByText("Unknown person", undefined, ROUTE_RENDER_WAIT);
		await userEvent.setup().click(screen.getByRole("button", { name: "Clear person" }));
		await waitFor(() => expect(router.state.location.search.person).toBeUndefined());
	});

	it("shows the work of a GitHub repository, without the charts of all of them", async () => {
		serveGitHubRequests();
		const web = { id: "19", name: "web", server: "github.com", teamIds: [], complete: true };
		server.use(
			http.get("*/workspaces/acme/work/github/repositories", ({ request }) => {
				record(request);
				return HttpResponse.json([{ ...web, url: "https://github.com/atlas/web" }]);
			}),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&tool=github&from=2026-09-01&to=2026-09-30",
		);
		const repository = await screen.findByRole(
			"combobox",
			{ name: "Repository" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("combobox", { name: "Project" })).toBeNull();
		expect(readsOf("/work/github/repositories")).toStrictEqual([]);

		await user.click(repository);
		await user.click(await screen.findByRole("option", { name: /^web/u }));
		await user.keyboard("{Escape}");
		await waitFor(() =>
			expect(lastQuestionOf(readsOf("/work/counts"))).toBe(
				"by=type&from=2026-09-01&repository=19&to=2026-10-01&tool=github",
			),
		);
		expect(screen.queryByRole("region", { name: "Overview" })).toBeNull();
		await waitFor(() => expect(router.state.location.search).toHaveProperty("repository", "19"));
	});

	it("keeps a project that it cannot name in the bar, and lets the reader remove it", async () => {
		server.use(
			http.get("*/workspaces/acme/work/gitlab/projects", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/work/counts", () => HttpResponse.json(NO_COUNT)),
		);
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&tool=gitlab&project=404",
		);
		await screen.findByText("Unknown project", undefined, ROUTE_RENDER_WAIT);
		await userEvent.setup().click(screen.getByRole("button", { name: "Clear project" }));
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("project"));
	});

	it("groups the work of one type by the statuses of its tool", async () => {
		serveGitHubRequests();
		server.use(
			http.get("*/workspaces/acme/work/counts", ({ request }) =>
				answerCounts(request, countsByStatus(request)),
			),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=workspace&type=github.pull_request");
		await user.click(await screen.findByRole("link", { name: "Status" }, ROUTE_RENDER_WAIT));
		const table = within(await screen.findByRole("table", { name: "Work" }));
		await table.findByRole("button", { name: "Changes requested" });
		table.getByRole("link", { name: /^Pull requests\s*3$/u });
	});

	it("shows the documents of Outline when it is the tool, and keeps the focus in the filter", async () => {
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme/tools", () =>
				HttpResponse.json([
					SLACK_TOOL,
					{ ...SLACK_TOOL, key: "OUTLINE", name: "Outline", types: [] },
				]),
			),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
		await screen.findByText("No activity in this period", undefined, ROUTE_RENDER_WAIT);
		await user.click(await screen.findByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: "Outline" }));

		await screen.findByRole("combobox", { name: "Comments" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.search.tool).toBe("outline");
		expect(screen.queryByText("No activity in this period")).toBeNull();
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("combobox", { name: "Tool" })),
		);
	});

	it("opens all work for an address that names a team, a repository or one connection", async () => {
		listSources(["17", "18"]);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&source=17&repo=acme/api&team=core");
		await waitFor(() => expect(readsOf("/activity/by-source")).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/by-source")[0]?.search).toBe("?range=90d");
	});

	it("reads the last 90 days and leaves the default period out of the address", async () => {
		listSources(["17"]);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");

		await waitFor(() => expect(readsOf("/activity/by-source")).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/by-source")[0]?.search).toBe("?range=90d");
		expect(router.state.location.href).toBe("/w/acme/work?view=workspace");
	});

	it("opens the page alone for an address of a view or a person that Work no longer has", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people&sort=name&detail=person:bob");

		await screen.findByRole("radiogroup", { name: "Whose work" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(readsOf("/work/counts").length).toBeGreaterThan(0));
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	it("reads the counts again after hiding and showing a member in Members", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		let hidden = false;
		const bob = () =>
			ownMembership("MEMBER", {
				hidden,
				account: {
					id: "80",
					status: "ACTIVE",
					displayName: "Bob",
					identities: [
						{
							reference: exampleWireReference({
								provider: "GITHUB",
								kind: "identity",
								id: "bob",
								nativeLabel: "bob",
								title: "Bob",
							}),
						},
					],
				},
			});
		const [site] = listSources(["17"]);
		assert(site);
		const acme = workspaceListItem("acme", { activitySources: [site] });
		const beta = workspaceListItem("beta", { id: 2, activitySources: [site] });
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([acme, beta])),
			http.get("*/workspaces/beta", () => HttpResponse.json(beta)),
			http.get("*/workspaces/acme/members", () =>
				HttpResponse.json({ content: [bob()], page: 0, size: 10, totalElements: 1, totalPages: 1 }),
			),
			http.patch<never, Visibility>("*/workspaces/acme/people/member.80", async ({ request }) => {
				({ hidden } = await request.json());
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/beta/work?view=workspace",
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		const openWorkOf = async (workspaceSlug: string) => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug },
					search: { view: "workspace" },
				});
			});
		};
		const openMembers = async () => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/admin/members",
					params: { workspaceSlug: "acme" },
				});
			});
		};
		const hide = { name: "Hide Bob from workspace activity" };
		const show = { name: "Show Bob in workspace activity" };

		await waitFor(() => expect(countsIn("beta")).not.toHaveLength(0), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), ROUTE_RENDER_WAIT);
		await openWorkOf("acme");
		await waitFor(() => expect(countsIn("acme")).not.toHaveLength(0), ROUTE_RENDER_WAIT);

		await openMembers();
		await user.click(await screen.findByRole("button", hide, ROUTE_RENDER_WAIT));
		await screen.findByRole("button", show, ROUTE_RENDER_WAIT);
		reads = [];
		await openWorkOf("acme");
		await waitFor(() => expect(countsIn("acme")).not.toHaveLength(0), ROUTE_RENDER_WAIT);

		await openMembers();
		await user.click(await screen.findByRole("button", show, ROUTE_RENDER_WAIT));
		await screen.findByRole("button", hide, ROUTE_RENDER_WAIT);
		reads = [];
		await openWorkOf("acme");
		await waitFor(() => expect(countsIn("acme")).not.toHaveLength(0), ROUTE_RENDER_WAIT);

		await openWorkOf("beta");
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(countsIn("beta")).toHaveLength(0);
	});

	it("switches between the workspace's work and your own with one control and keeps the period", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&range=30d");
		const scope = await screen.findByRole("radiogroup", { name: "Whose work" }, ROUTE_RENDER_WAIT);
		expect(
			within(scope).getByRole("radio", { name: "Workspace" }).getAttribute("aria-checked"),
		).toBe("true");
		expect(screen.getByRole("link", { name: "My reviews" }).getAttribute("href")).toBe(
			"/w/acme/my-reviews",
		);

		await user.click(within(scope).getByRole("radio", { name: "Yours" }));

		await waitFor(() => expect(router.state.location.search.view).toBe("yours"));
		expect(router.state.location.search.range).toBe("30d");
		await waitFor(() =>
			expect(
				within(screen.getByRole("radiogroup", { name: "Whose work" }))
					.getByRole("radio", { name: "Yours" })
					.getAttribute("aria-checked"),
			).toBe("true"),
		);
		expect(window.localStorage.getItem("hephaestus:page-view:acme:activity")).toBe("yours");
	});

	it("draws the open work of a type from its count by status, with the total and the queries of the server", async () => {
		serveGitHubRequests();
		server.use(
			http.get("*/workspaces/acme/work/counts", ({ request }) => {
				record(request);
				return HttpResponse.json({
					...NO_COUNT,
					// More than the lanes below hold: the page must show this number and add nothing up.
					total: { count: 12, query: "status=draft&status=review&type=github.pull_request" },
					groups: [
						{
							by: { status: "draft" },
							count: 5,
							oldest: "2026-11-01T08:00:00Z",
							latest: [],
							query: "status=draft&type=github.pull_request",
						},
						{
							by: { status: "review" },
							count: 3,
							oldest: "2026-12-20T08:00:00Z",
							latest: [],
							query: "status=review&type=github.pull_request",
						},
					],
				});
			}),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace");
		// No tool has a card here, so the first charts stand where the cards would.
		const lanes = await screen.findByRole(
			"list",
			{ name: "Open pull requests" },
			ROUTE_RENDER_WAIT,
		);

		expect(screen.getByRole("heading", { name: /^Pull requests/u, level: 4 }).textContent).toMatch(
			/12\s*open/u,
		);
		// The lanes stand in the tool's order, with the tool's words. The server gave the larger count first.
		expect(
			within(lanes)
				.getAllByRole("listitem")
				.map((lane) => lane.textContent),
		).toStrictEqual(["Review requested3", "Draft5"]);
		expect(listTargetOf(within(lanes).getByRole("link", { name: "Review requested" }))).toBe(
			"status=review&type=github.pull_request",
		);
		expect(listTargetOf(screen.getByRole("link", { name: /^Show all/u }))).toBe(
			"status=draft&status=review&type=github.pull_request",
		);
		expect(
			readsOf("/work/counts")
				.filter((read) => read.searchParams.get("by") === "status")
				.map((read) => read.search),
		).toStrictEqual([
			"?type=github.pull_request&status=review&status=open&status=changes&status=merge&status=failed&status=draft&by=status",
		]);
	});

	it("draws the last year of a type from its count by day, with the number of the server for each week", async () => {
		serveGitHubRequests();
		server.use(
			http.get("*/workspaces/acme/work/counts", ({ request }) => {
				record(request);
				return answerCounts(request, yearCountsOf(request));
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=workspace");
		await user.click(
			await screen.findByRole("button", { name: "Show weeks as table" }, ROUTE_RENDER_WAIT),
		);

		const weeks = screen.getByRole("table", { name: "Pull requests by week" });
		const week = within(weeks).getByRole("link", { name: /^21/u });
		expect(within(weeks).getByRole("cell", { name: "6" })).not.toBeNull();
		expect(listTargetOf(week)).toBe(
			"of=activity&type=github.pull_request&from=2026-09-21&to=2026-09-28",
		);
		expect(yearReadsOf(readsOf("/work/counts"))).toStrictEqual([
			{ of: "activity", tool: ["github"], type: [], person: [], by: "type" },
			{ of: "activity", tool: [], type: ["github.pull_request"], person: [], by: "day" },
		]);
	});

	it("draws the time to merge from the two reads of the durations, in the days of the page", async () => {
		serveGitHubRequests();
		server.use(
			http.get("*/workspaces/acme/work/durations", ({ request }) => {
				record(request);
				return HttpResponse.json(durationsOf(request));
			}),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&from=2026-09-01&to=2026-09-30");
		const table = await screen.findByRole("table", { name: "Time to merge" }, ROUTE_RENDER_WAIT);

		expect(
			within(table)
				.getAllByRole("row")
				.map((row) => row.textContent),
		).toStrictEqual([
			"Pull requests on GitHubMedianMiddle 50%Pull requests",
			"Time to first review2\u00A0h2 hours1\u00A0h1 hour – 4\u00A0h4 hours7",
			"Time to merge3\u00A0d3 days24\u00A0h24 hours – 5\u00A0d5 days9",
		]);
		expect(listTargetOf(within(table).getByRole("link", { name: "9" }))).toBe("merged");
		expect(
			readsOf("/work/durations")
				.map((read) => read.search)
				.sort(),
		).toStrictEqual([
			"?type=github.pull_request&stage=merged&from=2026-09-01&to=2026-10-01&measure=first-review",
			"?type=github.pull_request&stage=merged&from=2026-09-01&to=2026-10-01&measure=merge",
		]);
	});

	it("draws the share of merged work with a review from two counts, in the days of the page", async () => {
		serveGitHubRequests();
		server.use(
			http.get("*/workspaces/acme/work/counts", ({ request }) => {
				record(request);
				return answerCounts(request, mergedCountsOf(request));
			}),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&from=2026-09-01&to=2026-09-30");
		const reviewed = await screen.findByRole(
			"link",
			{ name: "7 Reviewed by a person" },
			ROUTE_RENDER_WAIT,
		);

		expect(listTargetOf(reviewed)).toBe("reviewed");
		expect(screen.getByText("Merged pull requests").textContent).toBe("Merged pull requests9");
		// Seven with a review leave two without one.
		expect(screen.getByText("No review by a person").closest("li")?.textContent).toBe(
			"2 No review by a person",
		);
		expect(
			readsOf("/work/counts")
				.filter((read) => read.searchParams.has("stage"))
				.map((read) => read.search),
		).toStrictEqual([
			"?type=github.pull_request&stage=merged&from=2026-09-01&to=2026-10-01",
			"?type=github.pull_request&stage=merged&from=2026-09-01&to=2026-10-01&measure=first-review",
		]);
	});

	it("counts no open work and no time to merge before the read of the tools names a type", async () => {
		listSources(["17"]);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
		await waitFor(() => expect(readsOf("/activity/by-source")).toHaveLength(1), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		// The table under the charts counts by type and names none.
		expect(
			readsOf("/work/counts").filter(({ searchParams }) => searchParams.has("type")),
		).toStrictEqual([]);
		expect(readsOf("/work/durations")).toStrictEqual([]);
	});

	it.each(["range=all", "from=2020-01-01&to=2026-09-30"])(
		"opens the last 90 days for an address with a period that Work does not count: %s",
		async (period) => {
			serveGitHubRequests();
			renderRouteAtWithRouter(`/w/acme/work?view=workspace&${period}`);
			await waitFor(
				() => expect(readsOf("/activity/by-source")).toHaveLength(1),
				ROUTE_RENDER_WAIT,
			);
			expect(readsOf("/activity/by-source")[0]?.search).toBe("?range=90d");
		},
	);

	it("drops the counts of a tool that left the workspace while its address stays", async () => {
		const { origin } = thread;
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme/work/activity/summary", () =>
				HttpResponse.json({
					current: {
						counts: [{ origin, kind: "REPLIED", day: people.from, count: 17 }],
						from: people.from,
						to: people.to,
					},
				}),
			),
			// The counts of the year fail, so the page also shows a failure of these reads.
			http.get("*/workspaces/acme/tools", () => HttpResponse.json([SLACK_TOOL])),
			http.get("*/workspaces/acme/work/counts", () =>
				HttpResponse.json({ status: 503 }, { status: 503 }),
			),
		);
		const user = userEvent.setup();
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace&tool=slack");
		// The charts stand behind the cards of the tools.
		await user.click(
			await screen.findByRole("button", { name: "Show all charts" }, ROUTE_RENDER_WAIT),
		);
		const activity = await screen.findByRole("table", { name: "Activity" });
		expect(within(activity).getByText("17")).not.toBeNull();
		await screen.findByText("We could not load all charts");

		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { activitySources: codeSources })]),
			),
			http.get("*/workspaces/acme/tools", () => HttpResponse.json([])),
		);
		await act(async () => {
			await queryClient.invalidateQueries();
		});
		// A read that is switched off keeps its last answer: the page must not show it.
		await waitFor(() => expect(screen.queryByRole("table", { name: "Activity" })).toBeNull());
		expect(screen.queryByText("We could not load all charts")).toBeNull();
	});

	it("drops the counts of a tool that left the workspace under all tools, also in the detail of the chart", async () => {
		const { left, stays, answer, without } = twoToolsOfWhichOneLeaves();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme/activity/by-source", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/work/activity/summary", () => HttpResponse.json(answer)),
		);
		const user = userEvent.setup();
		const { router, queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
		// The charts stand behind the cards of the tools.
		await user.click(
			await screen.findByRole("button", { name: "Show all charts" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("table", { name: "Activity" });
		activityTable().getByText("417");
		activityTable().getByText("523");
		expect(activityTable().getAllByText(left.name).length).toBeGreaterThan(0);

		// The address stays, so the reads keep their answers, which still hold the tool that left.
		server.use(http.get("*/workspaces", () => HttpResponse.json([without])));
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		});
		await waitFor(() => expect(activityTable().queryByText("417")).toBeNull());
		expect(activityTable().queryAllByText(left.name)).toHaveLength(0);
		activityTable().getByText("523");
		expect(activityTable().getAllByText(stays.name).length).toBeGreaterThan(0);

		// The detail of the chart makes the same reads, and counts the same sources.
		await act(async () => {
			await router.navigate({
				to: ".",
				search: (previous) => ({
					...previous,
					...detailSearch(listLevel(chartLevelId({ chart: "measures", query: {} }))),
				}),
			});
		});
		const detail = within(await screen.findByRole("dialog"));
		const kept = await detail.findAllByText(/\b523\b/u);
		expect(kept.length).toBeGreaterThan(0);
		expect(detail.queryAllByText(/\b417\b/u)).toHaveLength(0);
	});

	it("drops the counts of a connection that left the workspace, and keeps the other connections of its tool", async () => {
		const { groups, all, without } = threeConnectionsOfWhichOneLeaves();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([all])),
			http.get("*/workspaces/acme/activity/by-source", () => HttpResponse.json(groups)),
		);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
		const page = within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT));
		// The card of the tool adds up its three connections.
		await page.findAllByText("423");

		// The address stays, so the read by connection keeps its answer, which still holds the first.
		server.use(http.get("*/workspaces", () => HttpResponse.json([without])));
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		});
		await waitFor(() => expect(page.queryAllByText("423")).toHaveLength(0));
		expect(page.getAllByText("23").length).toBeGreaterThan(0);
	});

	it("reads the list of work again when a connection left the workspace, and drops its work", async () => {
		const { rows, all, without } = threeConnectionsOfWhichOneLeaves();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([all])),
			http.get("*/workspaces/acme/activity/by-source", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/work/items", () => HttpResponse.json({ content: rows })),
		);
		const { router, queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
		await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT);
		await openWorkOfGitHub(router);
		const list = within(await screen.findByRole("dialog"));
		await list.findByText("Pull request 70");
		list.getByText("Pull request 71");

		const answer = deferred<undefined>();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([without])),
			http.get("*/workspaces/acme/work/items", async () => {
				await answer.promise;
				return HttpResponse.json({ content: rows.slice(1) });
			}),
		);
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		});
		// The kept answer is gone before the new one arrives.
		await waitFor(() => expect(list.queryByText("Pull request 70")).toBeNull());
		answer.resolve(undefined);
		await list.findByText("Pull request 71");
		list.getByText("Pull request 72");
	});
	it.each([
		["a period it does not know", "range=5y&from=2026-13-01"],
		["a last day after today", "from=2026-01-01&to=2999-12-31"],
		["a first day before any history", "from=1970-01-01&to=2026-01-31"],
	])("falls back to the default period for %s", async (_case, days) => {
		listSources(["17"]);
		renderRouteAtWithRouter(`/w/acme/work?view=workspace&${days}`);

		await waitFor(
			() => expect(readsOf("/activity/by-source").length).toBeGreaterThan(0),
			ROUTE_RENDER_WAIT,
		);
		expect(readsOf("/activity/by-source")[0]?.search).toBe("?range=90d");
	});

	it("writes a preset over a custom period and drops the custom days", async () => {
		listSources(["17"]);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&from=2026-03-01&to=2026-03-31",
		);
		await waitFor(
			() => expect(readsOf("/activity/by-source").length).toBeGreaterThan(0),
			ROUTE_RENDER_WAIT,
		);
		expect(readsOf("/activity/by-source")[0]?.searchParams.get("range")).toBe("custom");

		await user.click(screen.getByRole("radio", { name: "12 months" }));

		await waitFor(() =>
			expect(router.state.location.href).toBe("/w/acme/work?view=workspace&range=1y"),
		);
	});

	it("carries the period, and only the period, to your own Activity", async () => {
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&from=2026-03-01&to=2026-03-31",
		);
		await waitFor(
			() => expect(readsOf("/work/counts").length).toBeGreaterThan(0),
			ROUTE_RENDER_WAIT,
		);

		await router.navigate({
			to: "/w/$workspaceSlug/work",
			params: { workspaceSlug: "acme" },
			search: { view: "yours" },
		});

		expect(router.state.location.href).toBe(
			"/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31",
		);
	});

	it("shows an address from before 1.0 as not found instead of sending it on", async () => {
		const { router } = renderRouteAtWithRouter("/w/acme/user/bob");

		await screen.findByText(/^It may have been deleted or moved/u, undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/acme/user/bob");
	});

	describe("a workspace with practice reviews off", () => {
		const OFF_NOTE = /Practice reviews are off in/u;
		it("tells an admin where setup goes on, from their own membership", async () => {
			servePracticesOff("ADMIN");
			renderRouteAtWithRouter("/w/acme/work?view=yours");
			const note = await screen.findByText(OFF_NOTE, undefined, ROUTE_RENDER_WAIT);
			expect(within(note).getByRole("link", { name: "Settings" }).getAttribute("href")).toBe(
				"/w/acme/admin/settings",
			);
		});

		it("says nothing to a member, who cannot change it", async () => {
			servePracticesOff("MEMBER");
			renderRouteAtWithRouter("/w/acme/work?view=yours");
			await screen.findByRole("heading", { level: 1, name: "Work" }, ROUTE_RENDER_WAIT);
			await waitFor(() => expect(testQueryClient().isFetching()).toBe(0));
			expect(screen.queryByText(OFF_NOTE)).toBeNull();
		});
	});
});
