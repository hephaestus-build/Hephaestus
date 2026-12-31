import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, assert, beforeEach, describe, expect, it, vi } from "vitest";
import { chartLevelId } from "@/areas/work/chart-level";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { listLevel } from "@/integrations/levels/level-kinds";
import { atlasWeek, atlasPage as allWork } from "@/stories/atlas-activity";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";

import {
	getActivityFacetsQueryKey,
	getSourceActivityInfiniteQueryKey,
	getActivityPeopleQueryKey,
	getActivityPersonWorkInfiniteQueryKey,
	getActivityWorkInfiniteQueryKey,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	ActivityPeople,
	ActivityWork,
	ActivityWorkList,
	CursorPageDtoActivityWork,
	OpenWork,
	ReviewContext,
	ReviewRequestOutcome,
	SetMemberHiddenRequest,
	Tool,
	WorkCounts,
	WorkDurations,
	WorkItem,
	WorkspaceMembership,
} from "@/api/types.gen";
import { ITEM_EVENT_REASON_SENTENCES } from "@/components/practice-vocabulary/item-event-defs";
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
import { switchWorkspace } from "@/test/workspace-switcher";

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
	repositories: [
		{
			id: 1,
			key: "acme/api",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "scm.repository",
				id: "1",
				title: "acme/api",
			}),
		},
		{
			id: 2,
			key: "acme/web",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "scm.repository",
				id: "2",
				title: "acme/web",
			}),
		},
	],
	teams: [
		{
			id: 5,
			key: "core",
			reference: exampleWireReference({ provider: "GITHUB", kind: "team", id: "5", title: "Core" }),
		},
		{
			id: 8,
			key: "backend",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "team",
				id: "8",
				title: "Backend",
			}),
			parentId: 5,
		},
	],
} satisfies Wire<ActivityPeople>;

/** The team picker once it shows `team`: its name is "Team", and the team it shows is its value. */
async function teamPicker(team: string, options?: { timeout: number }) {
	return waitFor(() => {
		const picker = screen.getByRole("combobox", { name: "Team" });
		expect(picker.textContent).toBe(team);
		return picker;
	}, options);
}

function peopleWithBobVisibility(hidden: boolean): Wire<ActivityPeople> {
	return {
		...people,
		people: people.people.filter(({ person }) => !hidden || person.login !== "bob"),
	};
}

/** Bob between Ada and Cem by name, until he is hidden and Cem moves up. */
function peopleAroundBob(hidden: boolean): Wire<ActivityPeople> {
	const shown = peopleWithBobVisibility(hidden);
	const [template] = people.people;
	assert(template);
	const cem = {
		...template,
		person: {
			...template.person,
			id: 9,
			login: "cem",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "person",
				id: "9",
				title: "Cem",
			}),
		},
	};
	return { ...shown, people: [...shown.people, cem] };
}

/** The same people, with Bob's first contribution in the range: the server names him only while it lists him. */
function peopleAroundNewBob(hidden: boolean): Wire<ActivityPeople> {
	return { ...peopleAroundBob(hidden), highlights: { firstContributors: hidden ? [] : [8] } };
}

function bobReviewsLink() {
	return within(screen.getByRole("row", { name: /Bob/u })).getByRole("link", {
		name: /9 pull requests reviewed/u,
	});
}

function servePeople(answers: readonly (Wire<ActivityPeople> | { status: number })[]) {
	const served: { path: string; status: number }[] = [];
	server.use(
		http.get("*/workspaces/:workspaceSlug/activity/people", ({ request }) => {
			const answer = answers[served.length];
			assert(answer, "People read exceeded the prepared responses");
			const status = "status" in answer ? answer.status : 200;
			served.push({ path: apiPathOf(request.url), status });
			return HttpResponse.json(answer, { status });
		}),
	);
	return served;
}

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

const nothing = { content: [], hasMore: false };
const openWork = {
	viewerId: 7,
	reviewRequests: nothing,
	teamReviewRequests: nothing,
	pullRequests: nothing,
	issues: nothing,
} satisfies OpenWork;
const workPage = { content: [] } satisfies CursorPageDtoActivityWork;

/** The complete table of people stands at its own address. */
async function showAllPeople(router: ReturnType<typeof renderRouteAtWithRouter>["router"]) {
	await act(async () => {
		await router.navigate({ to: ".", search: (previous) => ({ ...previous, list: "people" }) });
	});
}

function workItem(id: number): Wire<ActivityWork> {
	return {
		id: `work:${id}`,
		work: {
			id,
			type: "PULL_REQUEST",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "scm.pull_request",
				id: String(id),
				title: `Pull request ${id}`,
				nativeLabel: `#${id}`,
				url: `https://github.com/acme/app/pull/${id}`,
				state: { code: "MERGED", name: "Merged" },
			}),
			state: "MERGED",
			isDraft: false,
		},
		actions: [{ kind: "PULL_REQUEST_MERGED", count: 1 }],
		lastOccurredAt: "2026-09-27T09:00:00Z",
		occurrences: [],
		hasLinkedWork: false,
		people: [],
	};
}

/** A range's list as one response; one repository's history is still loading. */
function workList(content: Wire<ActivityWork>[]): Wire<ActivityWorkList> {
	return {
		from: people.from,
		to: people.to,
		coverage: { completeRepositories: 2, totalRepositories: 3 },
		tooLong: false,
		content,
	};
}

/** Four pieces of work over three pages: one on the first, two on the next, one on the last. */
function pagedWork(record: (request: Request) => void) {
	const pages: Record<string, Wire<CursorPageDtoActivityWork>> = {
		first: { content: [workItem(1)], nextCursor: "page-2" },
		"page-2": { content: [workItem(2), workItem(3)], nextCursor: "page-3" },
		"page-3": { content: [workItem(4)] },
	};
	return http.get(
		/\/workspaces\/[^/]+\/activity\/(?:(?:people\/\d+|me)\/)?work/u,
		({ request }) => {
			record(request);
			const cursor = new URL(request.url).searchParams.get("cursor") ?? "first";
			return HttpResponse.json(pages[cursor]);
		},
	);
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

/** Your own pull requests waiting for review are folded away until you open them. */
async function openWaitingWork(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: /^Waiting on others/u }, ROUTE_RENDER_WAIT),
	);
}

/** Signed in as `ada`, while the workspace's connected instance knows the same account as `ada-lrz`. */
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

const workSources = atlasWeek.sourceItems.map((item) => item.reference);
const codeSources = atlasWeek.items.map(({ work }) => work.reference);
const connectedWorkspace = workspaceListItem("acme", { activitySources: codeSources, workSources });

/** Two tools outside code of that workspace, the counts of both, and the workspace after the first left. */
function twoToolsOfWhichOneLeaves() {
	const [thread, document] = atlasWeek.sourceItems;
	assert(thread && document);
	const left = thread.reference.origin;
	const stays = document.reference.origin;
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
	const rows = sites.map((source, index) => {
		const { id, work } = workItem(70 + index);
		assert(work);
		return {
			id,
			type: "github.pull_request",
			reference: { ...work.reference, origin: source.origin },
			status: "merged",
			people: [],
			lastEventAt: "2026-09-27T09:00:00Z",
		};
	});
	return {
		keys,
		groups,
		rows,
		all: workspaceListItem("acme", { activitySources: sites }),
		without: workspaceListItem("acme", { activitySources: sites.slice(1) }),
	};
}

/** Answers what waits for the reader: the reviews that are asked of them, and their own work. */
function serveAttention(
	{ reviews = [], returned = [] }: { reviews?: unknown[]; returned?: unknown[] },
	record?: (request: Request) => void,
) {
	return http.get("*/workspaces/acme/work/items", ({ request }) => {
		record?.(request);
		const role = new URL(request.url).searchParams.get("role");
		return HttpResponse.json({ content: role === "reviewer" ? reviews : returned });
	});
}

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
			http.get("*/workspaces/:workspaceSlug/activity/people", ({ request }) => {
				record(request);
				return HttpResponse.json(people);
			}),
			http.get("*/workspaces/:workspaceSlug/activity/me", ({ request }) => {
				record(request);
				return HttpResponse.json(personDetail);
			}),
			http.get("*/workspaces/:workspaceSlug/activity/work", ({ request }) => {
				record(request);
				return HttpResponse.json(workPage);
			}),
			http.get("*/workspaces/:workspaceSlug/activity/me/work", ({ request }) => {
				record(request);
				return HttpResponse.json(workPage);
			}),
			http.get("*/workspaces/:workspaceSlug/activity/me/open-work", ({ request }) => {
				record(request);
				return HttpResponse.json(openWork);
			}),
		);
	});

	const readsOf = (path: string) => reads.filter((url) => apiPathOf(url).endsWith(path));

	it("shows connected tools in your timeline without a code account", async () => {
		const requests: URL[] = [];
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...connectedWorkspace, hasScmIdentity: false, ownActivitySources: [] }),
			),
			http.get("*/workspaces/acme/work/activity", ({ request }) => {
				requests.push(new URL(request.url));
				return HttpResponse.json({ content: atlasWeek.sourceItems });
			}),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await screen.findByText("Trail planning", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("No connected account")).toBeNull();
		expect(screen.queryByRole("tab", { name: "Open work" })).toBeNull();
		expect(screen.getByRole("button", { name: "Copy as text" })).not.toBeNull();
		expect(readsOf("/activity/me/work")).toHaveLength(0);
		expect(readsOf("/activity/me/open-work")).toHaveLength(0);
		expect(requests).toHaveLength(1);
		expect(requests[0]?.searchParams.get("own")).toBe("true");
		expect(requests[0]?.searchParams.get("range")).toBe("90d");
		expect(requests[0]?.searchParams.has("source")).toBe(false);
	});

	it("starts with what connected tools counted for you, without a code account", async () => {
		const [thread] = atlasWeek.sourceItems;
		assert(thread);
		const { origin } = thread.reference;
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...connectedWorkspace, hasScmIdentity: false, ownActivitySources: [] }),
			),
			http.get("*/workspaces/acme/work/activity", () => HttpResponse.json({ content: [] })),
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
		// No tool with code is the reader's: no table of open work, no tabs and no account prompt.
		expect(screen.queryByRole("table", { name: "Work" })).toBeNull();
		expect(screen.queryByRole("tab")).toBeNull();
		expect(screen.queryByText("No connected account")).toBeNull();
		expect(readsOf("/activity/me/open-work")).toHaveLength(0);
	});

	it("draws the last year of your own work", async () => {
		serveGitHubRequests();
		server.use(
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: true,
					ownActivitySources: ["17"],
				}),
			),
			http.get("*/workspaces/acme/work/counts", ({ request }) => {
				record(request);
				return HttpResponse.json(yearCountsOf(request));
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await user.click(
			await screen.findByRole("button", { name: "Show weeks as table" }, ROUTE_RENDER_WAIT),
		);
		screen.getByRole("table", { name: "Pull requests by week" });
		expect(yearReadsOf(readsOf("/work/counts"))).toStrictEqual([
			{ of: "activity", type: ["github.pull_request"], person: ["me"], by: "type" },
			{ of: "activity", type: ["github.pull_request"], person: ["me"], by: "day" },
		]);
	});

	it("drops what a tool counted for you when it left the workspace, and keeps the other tool", async () => {
		const { left, stays, answer, without } = twoToolsOfWhichOneLeaves();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...connectedWorkspace, hasScmIdentity: false, ownActivitySources: [] }),
			),
			http.get("*/workspaces/acme/work/activity", () => HttpResponse.json({ content: [] })),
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
		listSources(["17"]);
		server.use(
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: true,
					ownActivitySources: ["17"],
				}),
			),
			http.get("*/workspaces/acme/activity/me", () =>
				HttpResponse.json({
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
				}),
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
				.map((url) => url.searchParams.toString())
				.filter((query) => !query.includes("role=")),
		).toStrictEqual(["tool=github&person=me&of=activity&from=2026-09-01&to=2026-10-01&size=20"]);
	});

	it("copies a fresh page for the selected tool without a code account", async () => {
		const [thread] = atlasWeek.sourceItems;
		assert(thread);
		const source = thread.reference.origin.sourceKey;
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...connectedWorkspace, hasScmIdentity: false, ownActivitySources: [] }),
			),
			http.get("*/workspaces/acme/work/activity", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: [thread] });
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter(
			`/w/acme/work?view=yours&list=timeline&source=${encodeURIComponent(source)}&range=30d`,
		);
		await screen.findByText("Which map should we cache offline?", undefined, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: "Copy as text" }));
		await user.click(await screen.findByRole("button", { name: "Copy 1 item" }));
		await screen.findByText("Copied 1 item");
		const text = await navigator.clipboard.readText();
		expect(text).toContain("Which map should we cache offline?");
		expect(text).toContain("2 replies");
		expect(text).not.toContain("Sam Reed");
		expect(
			readsOf("/work/activity").map((url) => Object.fromEntries(url.searchParams)),
		).toStrictEqual(["30", "50"].map((size) => ({ source, range: "30d", own: "true", size })));
	});

	it("leaves no source history behind when the reader goes to settings", async () => {
		const [thread] = atlasWeek.sourceItems;
		assert(thread);
		const source = thread.reference.origin.sourceKey;
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme/work/activity", () => HttpResponse.json({ content: [thread] })),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			`/w/acme/work?view=yours&list=timeline&source=${encodeURIComponent(source)}`,
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		await screen.findByText("Which map should we cache offline?", undefined, ROUTE_RENDER_WAIT);
		const key = getSourceActivityInfiniteQueryKey({
			path: { workspaceSlug: "acme" },
			query: { range: "90d", own: true, source, size: 30 },
		});
		expect(queryClient.getQueryData(key)).toBeDefined();
		await act(async () => {
			await router.navigate({ to: "/settings" });
		});
		await waitFor(() => expect(queryClient.getQueryData(key)).toBeUndefined());
	});

	it("opens a board from a submission grant without a linked account", async () => {
		const board = atlasWeek.sourceItems[2];
		assert(board);
		const source = board.reference.origin.sourceKey;
		server.use(
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: false,
					ownActivitySources: [],
				}),
			),
			http.get("*/workspaces/acme/work/sources", () => HttpResponse.json([board.reference])),
			http.get("*/workspaces/acme/work/activity", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: [board] });
			}),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await screen.findByText("Trail planning", undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.search.source).toBeUndefined();
		expect(
			readsOf("/work/activity").map(({ searchParams }) => Object.fromEntries(searchParams)),
		).toStrictEqual([{ own: "true", range: "90d", source, size: "30" }]);
		expect(readsOf("/activity/me")).toHaveLength(0);
		expect(readsOf("/activity/me/work")).toHaveLength(0);
		expect(readsOf("/activity/me/open-work")).toHaveLength(0);
	});

	it("lists a linked source once alongside a separate submission grant", async () => {
		const [thread, , board] = atlasWeek.sourceItems;
		assert(thread);
		assert(board);
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { workSources: [thread.reference] })]),
			),
			http.get("*/workspaces/acme/work/sources", () =>
				HttpResponse.json([thread.reference, board.reference, { availability: "UNAVAILABLE" }]),
			),
			http.get("*/workspaces/acme/work/activity", () =>
				HttpResponse.json({ content: [thread, board] }),
			),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await screen.findByText("Trail planning", undefined, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await expect(screen.findAllByRole("option")).resolves.toHaveLength(3);
		screen.getByRole("option", { name: "All tools" });
		for (const { reference } of [thread, board]) {
			screen.getByRole("option", { name: new RegExp(reference.origin.name, "u") });
		}
	});

	it("does not fall back to another source after a refused grant lookup", async () => {
		server.use(
			http.get("*/workspaces/acme/work/sources", () => new HttpResponse(null, { status: 403 })),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await waitFor(() => expect(router.state.matches.at(-1)?.status).toBe("error"));
		expect(readsOf("/activity/me")).toHaveLength(0);
		expect(readsOf("/activity/me/work")).toHaveLength(0);
		expect(readsOf("/activity/me/open-work")).toHaveLength(0);
	});

	it("selects your source history when opening Work without a chosen view", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([{ ...connectedWorkspace, activitySources: [] }]),
			),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...connectedWorkspace, hasScmIdentity: false, ownActivitySources: [] }),
			),
			http.get("*/workspaces/acme/work/activity", () =>
				HttpResponse.json({ content: atlasWeek.sourceItems }),
			),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?list=timeline");
		await screen.findByText("Trail planning", undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.search.view).toBe("yours");
		expect(readsOf("/activity/me")).toHaveLength(0);
	});

	it.each(["source=missing", "source=", `source=${"a".repeat(129)}`, "repo=source:*"])(
		"does not resolve an unknown source against another connection (%#)",
		async (source) => {
			renderRouteAtWithRouter(`/w/acme/work?view=yours&list=timeline&${source}&repo=acme/api`);
			await screen.findByRole(
				"heading",
				{ name: "We could not find this page" },
				ROUTE_RENDER_WAIT,
			);
			expect(readsOf("/activity/me")).toHaveLength(0);
			expect(readsOf("/activity/me/open-work")).toHaveLength(0);
			expect(readsOf("/activity/me/work")).toHaveLength(0);
		},
	);

	it.each(["view=yours&", ""])(
		"keeps the selected connection on your totals, comparisons and work (%s)",
		async (view) => {
			server.use(
				http.get("*/workspaces/:workspaceSlug", () =>
					HttpResponse.json({
						...workspaceListItem("acme"),
						hasScmIdentity: false,
						ownActivitySources: ["17", "18"],
					}),
				),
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
								exampleReference({
									provider: "GITLAB",
									kind: "site",
									id: "2",
									host: "gitlab.test",
									sourceKey: "18",
								}),
							],
						}),
					]),
				),
			);
			renderRouteAtWithRouter(`/w/acme/work?${view}list=trends&source=18`);
			await screen.findByRole("link", { name: /^Merge requests/u }, ROUTE_RENDER_WAIT);
			await waitFor(() => expect(readsOf("/activity/me/work").length).toBeGreaterThan(0));
			await waitFor(() =>
				expect(readsOf("/activity/me/open-work").at(-1)?.searchParams.get("source")).toBe("18"),
			);
			for (const path of ["/activity/me", "/activity/me/work"]) {
				for (const read of readsOf(path)) {
					expect(read.searchParams.getAll("repo")).toStrictEqual(["source:18"]);
				}
			}
		},
	);

	it.each(["?view=yours&list=timeline", "?list=timeline"])(
		"does not use one account for a combined personal timeline (%s)",
		async (search) => {
			listSources(["17", "18"]);
			server.use(
				http.get("*/workspaces/acme", () =>
					HttpResponse.json({
						...workspaceListItem("acme"),
						hasScmIdentity: false,
						ownActivitySources: ["17", "18"],
					}),
				),
				http.get("*/workspaces/acme/activity/me/by-source", ({ request }) => {
					record(request);
					return HttpResponse.json([]);
				}),
				http.get("*/workspaces/acme/activity/me/work", ({ request }) => {
					record(request);
					return HttpResponse.json({ content: [workItem(1)] });
				}),
			);
			renderRouteAtWithRouter(`/w/acme/work${search}`);
			await screen.findByText("Pull request 1", undefined, ROUTE_RENDER_WAIT);
			expect(readsOf("/activity/me/work").length).toBeGreaterThan(0);
			for (const read of readsOf("/activity/me/work")) {
				expect(read.searchParams.getAll("repo")).toStrictEqual(["source:*"]);
			}
			await waitFor(() => expect(readsOf("/activity/me/by-source")).toHaveLength(1));
			expect(readsOf("/activity/me")).toHaveLength(0);
			expect(readsOf("/activity/me/open-work")).toHaveLength(0);
		},
	);

	it("checks open work only on connected personal accounts after an empty combined timeline", async () => {
		listSources(["17", "18"]);
		server.use(
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: true,
					ownActivitySources: ["18"],
				}),
			),
			http.get("*/workspaces/acme/activity/me/work", () => HttpResponse.json({ content: [] })),
			http.get("*/workspaces/acme/activity/me/by-source", ({ request }) => {
				record(request);
				return HttpResponse.json([]);
			}),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work");
		await waitFor(
			() => expect(router.state.location.search.view).toBe("workspace"),
			ROUTE_RENDER_WAIT,
		);
		await screen.findByRole("combobox", { name: "Tool" });
		expect(readsOf("/activity/me/open-work")).toHaveLength(0);
		expect(readsOf("/activity/me/by-source")).toHaveLength(1);
	});

	it("reads your Activity for the workspace identity", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");

		const user = userEvent.setup();
		await screen.findByRole("tab", { name: "By item", selected: true }, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("tab", { name: "Open work" }));
		await screen.findByRole("heading", { name: "Needs your attention" });
		expect(screen.queryByRole("radio", { name: "30 days" })).toBeNull();
		await user.click(screen.getByRole("tab", { name: "Trends" }));
		await screen.findByRole("link", { name: /^Reviews/u });
		await waitFor(() => expect(readsOf("/activity/me").length).toBeGreaterThan(0));
		expect(readsOf("/activity/me").every((url) => !url.searchParams.has("login"))).toBe(true);
		expect(readsOf("/activity/people")).toStrictEqual([]);
		expect(reads.filter((url) => apiPathOf(url).includes("/activity/people/"))).toStrictEqual([]);
		expect(readsOf("/activity/me").every((url) => !url.searchParams.has("membersOnly"))).toBe(true);
		expect(readsOf("/open-work").map((url) => apiPathOf(url))).toContain(
			"/workspaces/acme/activity/me/open-work",
		);
		expect(reads.some((url) => url.searchParams.get("login") === "ada")).toBe(false);
	});

	it("says a sync is running when your timeline is empty, and only then", async () => {
		const progress: string[] = [];
		const work = { content: [] as Wire<ActivityWork>[] };
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/me/work", () => HttpResponse.json(work)),
			http.get("*/workspaces/:workspaceSlug/sync/progress", ({ request }) => {
				progress.push(request.url);
				return HttpResponse.json({ syncing: true });
			}),
		);

		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await screen.findByText(/A sync is still running/u, undefined, ROUTE_RENDER_WAIT);
		screen.getByText("No activity in this period");
		expect(progress).toHaveLength(1);
	});

	it("does not ask about a sync while your timeline has work", async () => {
		const progress: string[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/me/work", () =>
				HttpResponse.json({ content: [workItem(1)] }),
			),
			http.get("*/workspaces/:workspaceSlug/sync/progress", ({ request }) => {
				progress.push(request.url);
				return HttpResponse.json({ syncing: true });
			}),
		);

		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await screen.findByText("Pull request 1", undefined, ROUTE_RENDER_WAIT);
		expect(progress).toStrictEqual([]);
		expect(screen.queryByText(/A sync is still running/u)).toBeNull();
	});

	it("pages your timeline by the server's cursor and asks the server for the period", async () => {
		server.use(pagedWork(record));
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");

		await user.click(
			await screen.findByRole("button", { name: "Show earlier activity" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() =>
			expect(readsOf("/activity/me/work").map((url) => url.searchParams.get("cursor"))).toContain(
				"page-2",
			),
		);
		// A preset is the server's to resolve, so no read names a start or an end of its own.
		for (const url of readsOf("/activity/me/work")) {
			expect(url.searchParams.get("range")).toBe("90d");
			expect(url.searchParams.has("from")).toBe(false);
		}
		// The one read with days of its own is the period before, which ends where this one begins.
		const earlier = readsOf("/activity/me").filter((url) => url.searchParams.has("to"));
		expect(earlier.map((url) => url.searchParams.get("to"))).toStrictEqual([
			"2026-09-01T00:00:00.000Z",
		]);
	});

	it("reads a custom period from local midnight of its first day to the night after its last", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline&from=2026-03-01&to=2026-03-31");

		await waitFor(
			() => expect(readsOf("/activity/me").length).toBeGreaterThan(0),
			ROUTE_RENDER_WAIT,
		);
		const [first] = readsOf("/activity/me");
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

	it("lists only a category's kinds when its level is open", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline&detail=activity:reviews");

		await waitFor(
			() =>
				expect(
					readsOf("/activity/me/work").some((url) => url.searchParams.getAll("kinds").length > 0),
				).toBe(true),
			ROUTE_RENDER_WAIT,
		);
		const filtered = readsOf("/activity/me/work").find(
			(url) => url.searchParams.getAll("kinds").length > 0,
		);
		expect(filtered?.searchParams.getAll("kinds")).toStrictEqual([
			"REVIEW_APPROVED",
			"REVIEW_CHANGES_REQUESTED",
			"REVIEW_COMMENTED",
		]);
	});

	it("shows the whole range as text in one read, and copies exactly that", async () => {
		server.use(
			http.get("*/workspaces/acme/activity/me/work", () =>
				HttpResponse.json({ content: [workItem(1)] }),
			),
			http.get("*/workspaces/acme/activity/me/work/list", ({ request }) => {
				record(request);
				return HttpResponse.json(workList([1, 2, 3, 4].map(workItem)));
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline&range=30d");

		const open = await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/me/work/list")).toHaveLength(0);
		await user.click(open);
		await user.click(await screen.findByRole("button", { name: "Copy 4 items" }));

		await screen.findByText("Copied 4 items", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		const lists = readsOf("/activity/me/work/list");
		expect(lists.map((url) => url.searchParams.get("range"))).toStrictEqual(["30d"]);
		const copied = await navigator.clipboard.readText();
		expect(copied).toContain("The history of 1 of 3 repositories is not complete yet");
		expect(copied.split("\n").filter((line) => line.startsWith("- "))).toStrictEqual(
			[1, 2, 3, 4].map(
				(id) =>
					`- [Pull request ${id} #${id} · GitHub](https://github.com/acme/app/pull/${id}) · merged`,
			),
		);
	});

	it("keeps the dialog open when the browser refuses the clipboard", async () => {
		server.use(
			http.get("*/workspaces/acme/activity/me/work", () =>
				HttpResponse.json({ content: [workItem(1)] }),
			),
			http.get("*/workspaces/acme/activity/me/work/list", () =>
				HttpResponse.json(workList([workItem(1)])),
			),
		);
		const user = userEvent.setup();
		vi.spyOn(navigator.clipboard, "write").mockRejectedValue(new Error("Refused"));
		vi.spyOn(navigator.clipboard, "writeText").mockRejectedValue(new Error("Refused"));
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");

		await user.click(
			await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("button", { name: "Copy 1 item" }));

		await screen.findByText(/could not copy/iu);
		expect(screen.getByRole("dialog", { name: "Copy as text" })).not.toBeNull();
	});

	it("opens a category without the text that Back left open, and reads the text again when asked", async () => {
		const second = deferred();
		server.use(
			http.get("*/workspaces/acme/activity/me/work", () =>
				HttpResponse.json({ content: [workItem(1)] }),
			),
			http.get(
				"*/workspaces/acme/activity/me/work/list",
				() => HttpResponse.json(workList([workItem(1)])),
				{ once: true },
			),
			http.get("*/workspaces/acme/activity/me/work/list", async () => {
				await second.promise;
				return HttpResponse.json(workList([workItem(1), workItem(2)]));
			}),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT);
		const openReviews = async () => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug: "acme" },
					search: { detail: ["activity:reviews"] },
				});
			});
			return screen.findByRole("dialog", { name: /Reviews/u });
		};
		const copyIn = async (level: HTMLElement) =>
			user.click(await within(level).findByRole("button", { name: "Copy as text" }));

		await copyIn(await openReviews());
		await screen.findByRole("button", { name: "Copy 1 item" });
		await act(async () => {
			router.history.back();
		});
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		const reopened = await openReviews();
		expect(screen.queryByRole("dialog", { name: "Copy as text" })).toBeNull();

		await copyIn(reopened);
		await screen.findByText("Loading the text…");
		expect(screen.queryByRole("button", { name: "Copy 1 item" })).toBeNull();
		second.resolve();
		await screen.findByRole("button", { name: "Copy 2 items" });
	});

	it("copies nothing from a range that holds too much, and asks for a shorter one", async () => {
		server.use(
			http.get("*/workspaces/acme/activity/me/work", () =>
				HttpResponse.json({ content: [workItem(1)] }),
			),
			http.get("*/workspaces/acme/activity/me/work/list", () =>
				HttpResponse.json({ ...workList([]), tooLong: true }),
			),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");

		await user.click(
			await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT),
		);
		const dialog = within(await screen.findByRole("dialog"));
		await dialog.findByText(/Choose a shorter period/u);
		expect(dialog.queryByRole("button", { name: /^Copy/u })).toBeNull();
	});

	it("does not use a linked account on another source for personal activity", async () => {
		listSources(["17", "18"]);
		server.use(
			http.get("*/workspaces/:workspaceSlug", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: true,
					ownActivitySources: ["17"],
				}),
			),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline&source=18");
		await screen.findByRole("heading", { name: "No connected account" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/me")).toStrictEqual([]);
		expect(readsOf("/activity/me/open-work")).toStrictEqual([]);
		expect(readsOf("/activity/me/work")).toStrictEqual([]);
		const user = userEvent.setup();
		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: /GitHub \(1\)/u }));
		await waitFor(() => expect(readsOf("/activity/me/work").length).toBeGreaterThan(0));
		expect(router.state.location.search.source).toBe("17");
		for (const read of readsOf("/activity/me/work")) {
			expect(read.searchParams.getAll("repo")).toStrictEqual(["source:17"]);
		}
		expect(screen.queryByRole("heading", { name: "No connected account" })).toBeNull();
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
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");

		await screen.findByRole("heading", { name: "No connected account" }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: "Connect an account" }).getAttribute("href")).toBe(
			"/settings/account#connected-accounts",
		);
		expect(readsOf("/activity/me")).toStrictEqual([]);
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
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");
		await screen.findByRole("heading", { name: "No code activity to show" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: "Connect an account" })).toBeNull();
		expect(reads.filter((url) => apiPathOf(url).includes("/activity/"))).toStrictEqual([]);
	});

	it("reads nobody's activity when the membership cannot be read, and says so", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json({ status: 500 }, { status: 500 }),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=timeline");

		await screen.findByText(
			"We could not load your membership in this workspace",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(reads.filter((url) => apiPathOf(url).includes("/activity/"))).toStrictEqual([]);
	});

	it("opens one category level per owner, stopping at a second", async () => {
		renderRouteAtWithRouter(
			"/w/acme/work?view=yours&list=timeline&detail=activity:reviews&detail=activity:issues",
		);

		await waitFor(
			() =>
				expect(
					readsOf("/activity/me/work").some((url) => url.searchParams.getAll("kinds").length > 0),
				).toBe(true),
			ROUTE_RENDER_WAIT,
		);
		await expect(screen.findAllByRole("dialog")).resolves.toHaveLength(1);
		expect(
			readsOf("/activity/me/work").flatMap((url) => url.searchParams.getAll("kinds")),
		).not.toContain("ISSUE_OPENED");
	});

	it("opens no level for a category it does not know", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=yours&list=open&detail=activity:bogus");

		await screen.findByRole("heading", { name: "Needs your attention" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	describe("Request review", () => {
		// The activity row's id is the provider work's; the review asks for the practice item, which
		// only the review context knows. Different on purpose, so a row id sent as the item fails.
		const ownUrl = "https://github.com/acme/app/pull/27";
		const assignedUrl = "https://github.com/acme/app/issues/31";
		const ownPullRequest = {
			id: 27_001,
			type: "PULL_REQUEST",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "scm.pull_request",
				id: "27001",
				sourceKey: "37",
				title: "Pull request 27",
				nativeLabel: "#27",
				url: ownUrl,
				state: { code: "OPEN", name: "Open" },
			}),
			state: "OPEN",
			isDraft: false,
			author: {
				id: 7,
				login: "ada-lrz",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "person",
					id: "7",
					title: "Ada",
				}),
			},
		} satisfies Wire<WorkItem>;
		const assignedIssue = {
			id: 31_001,
			type: "ISSUE",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "scm.issue",
				id: "31001",
				title: "Issue 31",
				nativeLabel: "#31",
				url: assignedUrl,
				state: { code: "OPEN", name: "Open" },
			}),
			state: "OPEN",
			isDraft: false,
			author: {
				id: 8,
				login: "bob",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "person",
					id: "8",
					title: "Bob",
				}),
			},
		} satisfies Wire<WorkItem>;
		const someoneElsesPullRequest = {
			id: 45_001,
			type: "PULL_REQUEST",
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "scm.pull_request",
				id: "45001",
				title: "Pull request 45",
				nativeLabel: "#45",
				url: "https://github.com/acme/app/pull/45",
				state: { code: "OPEN", name: "Open" },
			}),
			state: "OPEN",
			isDraft: false,
			author: {
				id: 8,
				login: "bob",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "person",
					id: "8",
					title: "Bob",
				}),
			},
		} satisfies Wire<WorkItem>;
		const ownOpenWork = {
			viewerId: 7,
			reviewRequests: { content: [someoneElsesPullRequest], hasMore: false },
			teamReviewRequests: nothing,
			pullRequests: { content: [ownPullRequest], hasMore: false },
			issues: { content: [assignedIssue], hasMore: false },
		} satisfies Wire<OpenWork>;
		const ITEM_OF_URL: Record<string, string> = {
			[ownUrl]: "item-pull-request-27",
			[assignedUrl]: "item-issue-31",
		};

		function reviewContext(url: string, requestAllowed = true): Wire<ReviewContext> {
			return {
				canInspectReviewDetails: true,
				item: {
					id: ITEM_OF_URL[url] ?? "item-unknown",
					kind: url === assignedUrl ? "scm.issue" : "scm.pull_request",
					reference: url === assignedUrl ? assignedIssue.reference : ownPullRequest.reference,
				},
				reasonDescription: requestAllowed ? undefined : "Reviews of this work are paused.",
				requestAllowed,
				workspaceId: "1",
				workspaceSlug: "acme",
			};
		}

		/**
		 * The page's own work, every review-context read by the address it names, and every review asked
		 * for by its body. A held step waits for its promise; the answers run in order.
		 */
		function serveReviewRequests({
			context = (url: string) => HttpResponse.json(reviewContext(url)),
			heldContext = Promise.resolve(),
			heldAsk = Promise.resolve(),
			answers = [{ status: "SUBMITTED", reviewId: "review-77" }],
		}: {
			context?: (url: string) => Response;
			heldContext?: Promise<void>;
			heldAsk?: Promise<void>;
			answers?: readonly (ReviewRequestOutcome | { problem: number })[];
		} = {}) {
			const contexts: { url: string | null; source: string | null }[] = [];
			const asks: unknown[] = [];
			/** Every lookup and ask as `METHOD path`, in the order they reached the server. */
			const requests: string[] = [];
			server.use(
				http.get("*/workspaces/:workspaceSlug/activity/me/open-work", () =>
					HttpResponse.json(ownOpenWork),
				),
				http.get("*/workspaces/:workspaceSlug/practices/review-context", async ({ request }) => {
					const { searchParams } = new URL(request.url);
					const url = searchParams.get("url");
					requests.push(`GET ${apiPathOf(request.url)}`);
					contexts.push({ url, source: searchParams.get("source") });
					await heldContext;
					return context(String(url));
				}),
				http.post("*/workspaces/:workspaceSlug/practices/review-requests", async ({ request }) => {
					const body: unknown = await request.json();
					requests.push(`POST ${apiPathOf(request.url)}`);
					asks.push(body);
					await heldAsk;
					const answer = answers[asks.length - 1];
					assert(answer, "Review request exceeded the prepared answers");
					return "problem" in answer
						? HttpResponse.json(
								{ status: answer.problem, title: "Unavailable", detail: "Reviews are paused." },
								{ status: answer.problem },
							)
						: HttpResponse.json(answer);
				}),
			);
			return { contexts, asks, requests };
		}

		it.each([
			{
				work: "your own pull request",
				reference: "Pull request 27 #27 · GitHub",
				other: "Issue 31 #31 · GitHub",
				url: ownUrl,
				source: ownPullRequest.reference.origin.sourceKey,
				itemId: "item-pull-request-27",
			},
			{
				work: "an issue assigned to you",
				reference: "Issue 31 #31 · GitHub",
				other: "Pull request 27 #27 · GitHub",
				url: assignedUrl,
				source: assignedIssue.reference.origin.sourceKey,
				itemId: "item-issue-31",
			},
		])(
			"asks a review of $work for its practice item, keeping only that row busy until the review exists",
			async ({ reference, other, url, source, itemId }) => {
				const resolved = deferred();
				const asked = deferred();
				const { contexts, asks } = serveReviewRequests({
					heldContext: resolved.promise,
					heldAsk: asked.promise,
				});
				const user = userEvent.setup();
				renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
				await openWaitingWork(user);
				try {
					await user.click(
						await screen.findByRole(
							"button",
							{ name: `Request review ${reference}` },
							ROUTE_RENDER_WAIT,
						),
					);

					// Busy while the work is looked up, and still while the review is asked for.
					await waitFor(() => expect(contexts).toStrictEqual([{ url, source }]));
					expect(
						screen
							.getByRole("button", { name: `Requesting review… ${reference}` })
							.getAttribute("aria-disabled"),
					).toBe("true");
					expect(
						screen.getByRole<HTMLButtonElement>("button", { name: `Request review ${other}` })
							.disabled,
					).toBe(false);
					resolved.resolve();
					await waitFor(() => expect(asks).toStrictEqual([{ itemId }]));
					expect(
						screen
							.getByRole("button", { name: `Requesting review… ${reference}` })
							.getAttribute("aria-disabled"),
					).toBe("true");
				} finally {
					resolved.resolve();
					asked.resolve();
				}

				const note = await screen.findByRole("note");
				const link = within(note).getByRole("link", { name: "View requested review" });
				const target = new URL(String(link.getAttribute("href")), "http://localhost");
				expect({
					path: target.pathname,
					detail: target.searchParams.getAll("detail"),
				}).toStrictEqual({ path: "/w/acme/reviews/review-77", detail: [] });
				// Accepted is not started: the new review's own level says whether it is queued or running.
				expect(note.textContent).not.toMatch(/started|running|queued/iu);
				expect(asks).toStrictEqual([{ itemId }]);
			},
		);

		it("follows the requested review to its own address, and Back returns without asking again", async () => {
			const { asks } = serveReviewRequests();
			const user = userEvent.setup();
			const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
			await openWaitingWork(user);

			await user.click(
				await screen.findByRole(
					"button",
					{ name: "Request review Pull request 27 #27 · GitHub" },
					ROUTE_RENDER_WAIT,
				),
			);
			const note = await screen.findByRole("note");
			await user.click(within(note).getByRole("link", { name: "View requested review" }));
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/reviews/review-77"));
			await act(async () => {
				router.history.back();
			});
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/work"));
			await screen.findByRole("heading", { name: "Needs your attention" }, ROUTE_RENDER_WAIT);
			expect(asks).toStrictEqual([{ itemId: "item-pull-request-27" }]);
		});

		it("keeps a review asked in one workspace out of the next workspace's Activity", async () => {
			// Beta's own work differs from acme's in row id, number, title, address and practice item.
			const betaIssue = {
				id: 52_001,
				type: "ISSUE",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "scm.issue",
					id: "52001",
					title: "Issue 52",
					nativeLabel: "#52",
					url: "https://github.com/beta/web/issues/52",
					state: { code: "OPEN", name: "Open" },
				}),
				state: "OPEN",
				isDraft: false,
				author: {
					id: 8,
					login: "bob",
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "person",
						id: "8",
						title: "Bob",
					}),
				},
			} satisfies Wire<WorkItem>;
			const betaContext = {
				canInspectReviewDetails: true,
				item: {
					id: "item-issue-52",
					kind: "scm.issue",
					reference: betaIssue.reference,
				},
				requestAllowed: true,
				workspaceId: "2",
				workspaceSlug: "beta",
			} satisfies Wire<ReviewContext>;
			const acmeLookup = deferred();
			const betaAnswer = deferred();
			const { asks, requests } = serveReviewRequests({ heldContext: acmeLookup.promise });
			const betaAsks: unknown[] = [];
			server.use(
				http.get("*/workspaces", () =>
					HttpResponse.json([
						workspaceListItem("acme", { practicesEnabled: true }),
						workspaceListItem("beta", { practicesEnabled: true }),
					]),
				),
				http.get("*/workspaces/beta", () =>
					HttpResponse.json({
						...workspaceListItem("beta"),
						hasScmIdentity: true,
						ownActivitySources: [],
					}),
				),
				http.get("*/workspaces/beta/activity/me/open-work", () =>
					HttpResponse.json({
						viewerId: 7,
						reviewRequests: nothing,
						teamReviewRequests: nothing,
						pullRequests: nothing,
						issues: { content: [betaIssue], hasMore: false },
					} satisfies Wire<OpenWork>),
				),
				http.get("*/workspaces/beta/practices/review-context", ({ request }) => {
					requests.push(`GET ${apiPathOf(request.url)}`);
					return HttpResponse.json(betaContext);
				}),
				http.post("*/workspaces/beta/practices/review-requests", async ({ request }) => {
					const body: unknown = await request.json();
					requests.push(`POST ${apiPathOf(request.url)}`);
					betaAsks.push(body);
					await betaAnswer.promise;
					return HttpResponse.json({
						status: "SUBMITTED",
						reviewId: "review-88",
					} satisfies ReviewRequestOutcome);
				}),
			);
			const user = userEvent.setup();
			const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
			await openWaitingWork(user);
			try {
				await user.click(
					await screen.findByRole(
						"button",
						{ name: "Request review Pull request 27 #27 · GitHub" },
						ROUTE_RENDER_WAIT,
					),
				);
				await waitFor(() =>
					expect(requests).toStrictEqual(["GET /workspaces/acme/practices/review-context"]),
				);

				// Acme's lookup is still out when the reader moves to beta's Activity.
				await act(async () => {
					await router.navigate({
						to: "/w/$workspaceSlug/work",
						params: { workspaceSlug: "beta" },
						search: { view: "yours", list: "open" },
					});
				});
				const betaRow = await screen.findByRole<HTMLButtonElement>(
					"button",
					{ name: "Request review Issue 52 #52 · GitHub" },
					ROUTE_RENDER_WAIT,
				);
				expect({
					usable: !betaRow.disabled,
					busy: screen.queryAllByRole("button", { name: /^Requesting review…/u }).length,
					acmeWork: screen.queryByRole("link", { name: /^Pull request 27/u }),
				}).toStrictEqual({ usable: true, busy: 0, acmeWork: null });

				// Beta's own ask is out too when acme's lookup answers.
				await user.click(betaRow);
				await waitFor(() => expect(betaAsks).toStrictEqual([{ itemId: "item-issue-52" }]));
				await act(async () => {
					acmeLookup.resolve();
				});
				await waitFor(() => expect(asks).toStrictEqual([{ itemId: "item-pull-request-27" }]));
				// Acme's ask is answered; its acceptance is acme's, never a note on beta's page.
				await waitFor(() =>
					expect(screen.getAllByText("Review requested").length).toBeGreaterThan(0),
				);
				expect({
					note: screen.queryByRole("note"),
					betaBusy: screen
						.getByRole("button", { name: "Requesting review… Issue 52 #52 · GitHub" })
						.getAttribute("aria-disabled"),
					requests,
				}).toStrictEqual({
					note: null,
					betaBusy: "true",
					requests: [
						"GET /workspaces/acme/practices/review-context",
						"GET /workspaces/beta/practices/review-context",
						"POST /workspaces/beta/practices/review-requests",
						"POST /workspaces/acme/practices/review-requests",
					],
				});

				await act(async () => {
					betaAnswer.resolve();
				});
				const note = await screen.findByRole("note");
				const link = within(note).getByRole("link", { name: "View requested review" });
				const target = new URL(String(link.getAttribute("href")), "http://localhost");
				expect({
					path: target.pathname,
					detail: target.searchParams.getAll("detail"),
					asks,
					betaAsks,
				}).toStrictEqual({
					path: "/w/beta/reviews/review-88",
					detail: [],
					asks: [{ itemId: "item-pull-request-27" }],
					betaAsks: [{ itemId: "item-issue-52" }],
				});
			} finally {
				acmeLookup.resolve();
				betaAnswer.resolve();
			}
		});

		it("starts with what waits for you, then your work of the period by type", async () => {
			const { rows } = threeConnectionsOfWhichOneLeaves();
			const [asked, returned] = rows;
			const items: string[] = [];
			const counted: string[] = [];
			server.use(
				serveAttention(
					{
						reviews: [{ ...asked, status: "review" }],
						returned: [{ ...returned, status: "failed" }],
					},
					(request) => {
						items.push(new URL(request.url).searchParams.toString());
					},
				),
				http.get("*/workspaces/acme/work/counts", ({ request }) => {
					counted.push(new URL(request.url).searchParams.toString());
					return HttpResponse.json({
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
					} satisfies Wire<WorkCounts>);
				}),
			);
			// The table had a group "by place". An address that still names it shows the first group.
			renderRouteAtWithRouter("/w/acme/work?view=yours&by=place&from=2026-09-01&to=2026-09-30");
			const waiting = within(
				await screen.findByRole("region", { name: "Needs your attention" }, ROUTE_RENDER_WAIT),
			);
			expect(screen.queryByRole("tab")).toBeNull();
			// The row is its tool's own row, and says why it waits in the words of its tool.
			expect(waiting.queryByRole("table")).toBeNull();
			await expect(waiting.findAllByText("Review requested")).resolves.toHaveLength(1);
			waiting.getByText("Pull request 71");
			const table = within(await screen.findByRole("table", { name: "Work" }));
			table.getByRole("button", { name: "Pull requests" });
			table.getByRole("columnheader", { name: "Type" });
			expect(items).toStrictEqual([
				"person=me&role=reviewer&status=review&size=10",
				"person=me&role=author&status=changes&status=failed&size=10",
			]);
			expect(counted.filter((query) => query.includes("by=type"))).toStrictEqual([
				"person=me&of=activity&from=2026-09-01&to=2026-10-01&by=type",
			]);
		});

		it("offers no review of someone else's pull request that asks for your review", async () => {
			serveReviewRequests();
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
			await openWaitingWork(user);

			await screen.findByRole(
				"button",
				{ name: "Request review Pull request 27 #27 · GitHub" },
				ROUTE_RENDER_WAIT,
			);
			screen.getByRole("link", { name: /^Pull request 45/u });
			expect(
				screen.queryByRole("button", { name: /^Request review Pull request 45 #45 · GitHub/u }),
			).toBeNull();
		});

		it("says why a review was declined, and asks again on the next press", async () => {
			const { asks } = serveReviewRequests({
				answers: [
					{ status: "REFUSED", reason: "COOLDOWN_ACTIVE" },
					{ status: "SUBMITTED", reviewId: "review-78" },
				],
			});
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
			await openWaitingWork(user);

			await user.click(
				await screen.findByRole(
					"button",
					{ name: "Request review Pull request 27 #27 · GitHub" },
					ROUTE_RENDER_WAIT,
				),
			);
			await screen.findByText(ITEM_EVENT_REASON_SENTENCES.COOLDOWN_ACTIVE);
			expect(screen.queryByRole("note")).toBeNull();

			await user.click(
				screen.getByRole("button", { name: "Request review Pull request 27 #27 · GitHub" }),
			);
			await screen.findByRole("note");
			expect(asks).toStrictEqual([
				{ itemId: "item-pull-request-27" },
				{ itemId: "item-pull-request-27" },
			]);
		});

		it("says a review request failed, and asks again on the next press", async () => {
			const { asks } = serveReviewRequests({
				answers: [{ problem: 503 }, { status: "SUBMITTED", reviewId: "review-79" }],
			});
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
			await openWaitingWork(user);

			await user.click(
				await screen.findByRole(
					"button",
					{ name: "Request review Pull request 27 #27 · GitHub" },
					ROUTE_RENDER_WAIT,
				),
			);
			await screen.findByText("Reviews are paused.");

			await user.click(
				screen.getByRole("button", { name: "Request review Pull request 27 #27 · GitHub" }),
			);
			await screen.findByRole("note");
			expect(asks).toStrictEqual([
				{ itemId: "item-pull-request-27" },
				{ itemId: "item-pull-request-27" },
			]);
		});

		it.each([
			{
				answer: "does not allow a request",
				context: (url: string) => HttpResponse.json(reviewContext(url, false)),
				shown: "Reviews of this work are paused.",
			},
			{
				answer: "finds no reviewed work at the address",
				context: () =>
					HttpResponse.json(
						{
							status: 404,
							title: "Not Found",
							detail: "This workspace has no reviewed work at this address.",
						},
						{ status: 404 },
					),
				shown: "This workspace has no reviewed work at this address.",
			},
			{
				answer: "names the same work from another import",
				context: (url: string) => {
					const { reference } = ownPullRequest;
					return HttpResponse.json({
						...reviewContext(url),
						item: {
							id: "other-import",
							kind: reference.kind,
							reference: { ...reference, origin: { ...reference.origin, sourceKey: "38" } },
						},
					} satisfies Wire<ReviewContext>);
				},
				shown: "You cannot request a review of this work.",
			},
			{
				answer: "names no practice item",
				context: (url: string) => HttpResponse.json({ ...reviewContext(url), item: undefined }),
				shown: "You cannot request a review of this work.",
			},
		])(
			"asks for no review when the work's review context $answer, and says why",
			async ({ context, shown }) => {
				const { contexts, asks } = serveReviewRequests({ context });
				const user = userEvent.setup();
				renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
				await openWaitingWork(user);

				await user.click(
					await screen.findByRole(
						"button",
						{ name: "Request review Pull request 27 #27 · GitHub" },
						ROUTE_RENDER_WAIT,
					),
				);
				await screen.findByText(shown);
				await waitFor(() =>
					expect(
						screen.getByRole<HTMLButtonElement>("button", {
							name: "Request review Pull request 27 #27 · GitHub",
						}).disabled,
					).toBe(false),
				);
				expect({ contexts, asks, note: screen.queryByRole("note") }).toStrictEqual({
					contexts: [{ url: ownUrl, source: ownPullRequest.reference.origin.sourceKey }],
					asks: [],
					note: null,
				});
			},
		);

		it.each([
			{
				when: "the workspace reviews no practices",
				arrange: () =>
					server.use(
						http.get("*/workspaces", () =>
							HttpResponse.json([workspaceListItem("acme", { practicesEnabled: false })]),
						),
					),
			},
		])("offers no review request when $when", async ({ arrange }) => {
			const { contexts, asks } = serveReviewRequests();
			arrange();
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/work?view=yours&list=open");
			await openWaitingWork(user);

			await screen.findByRole("link", { name: /^Pull request 27/u }, ROUTE_RENDER_WAIT);
			screen.getByRole("link", { name: /^Issue 31/u });
			expect({
				requests: screen.queryAllByRole("button", { name: /^Request review/u }).length,
				contexts,
				asks,
			}).toStrictEqual({ requests: 0, contexts: [], asks: [] });
		});
	});
});

/** The names, in the order the table shows them. */
function peopleNames(): (string | null)[] {
	return within(screen.getByRole("table", { name: "People" }))
		.getAllByRole("row")
		.slice(1)
		.map(
			(row) =>
				within(row)
					.getByRole("link", { name: /\b(?:Ada|Bob)\b/u })
					.querySelector("bdi")?.textContent ?? null,
		);
}

/** The people at once for the first read; every later read waits until `held` settles. */
function firstAtOnce(held: Promise<void>) {
	let answered = false;
	return async () => {
		if (answered) {
			await held;
		}
		answered = true;
		return HttpResponse.json(people);
	};
}

/** The people for every scope but one that names a repository, which the server does not know. */
function unknownRepository(request: Request) {
	return new URL(request.url).searchParams.has("repo")
		? HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 })
		: HttpResponse.json(people);
}

type WorkAnswer = { status: 200; page: Wire<CursorPageDtoActivityWork> } | { status: 403 | 503 };

const earlierWork: WorkAnswer = { status: 200, page: { content: [workItem(101)] } };
const laterWork: WorkAnswer = { status: 200, page: { content: [workItem(202)] } };

/** Each answer once, in order, and the last for every read after it; `served` records each status. */
function workAnswers(path: string, served: number[], answers: readonly WorkAnswer[]) {
	return answers.map((answer, index) =>
		http.get(
			path,
			() => {
				served.push(answer.status);
				return answer.status === 200
					? HttpResponse.json(answer.page)
					: HttpResponse.json(
							{ status: answer.status, title: "Not now" },
							{ status: answer.status },
						);
			},
			{ once: index < answers.length - 1 },
		),
	);
}

/** Both timelines one hook reads: everyone's on the page, and one person's on their level. */
const TIMELINES = [
	[
		"everyone's timeline",
		"/w/acme/work?view=workspace&list=timeline",
		"*/workspaces/acme/activity/work",
		() =>
			getActivityWorkInfiniteQueryKey({
				path: { workspaceSlug: "acme" },
				query: { range: "90d", size: 30 },
			}),
		async () => document.body,
	],
	[
		"a person's timeline",
		"/w/acme/work?view=workspace&detail=person:bob",
		"*/workspaces/acme/activity/people/8/work",
		() =>
			getActivityPersonWorkInfiniteQueryKey({
				path: { workspaceSlug: "acme", userId: 8 },
				query: { range: "90d", size: 30 },
			}),
		async () => screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT),
	],
] as const;

/** Confirms Hide on the person level in front, and waits for the confirmation to close. */
async function confirmHide(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: "Hide from activity" }, ROUTE_RENDER_WAIT),
	);
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Hide" }),
	);
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

/** Closes the person level in front and opens Ada from the people table, as an admin would. */
async function openAdaInstead(
	user: ReturnType<typeof userEvent.setup>,
	router: ReturnType<typeof renderRouteAtWithRouter>["router"],
) {
	await user.keyboard("{Escape}");
	await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
	await user.click(
		within(screen.getByRole("table", { name: "People" })).getByRole("link", { name: /\bAda\b/u }),
	);
	await screen.findByRole("dialog", { name: /\bAda\b/u }, ROUTE_RENDER_WAIT);
	expect(router.state.location.search.detail).toBe("person:ada-lrz");
}

/** The team picker's options, read with the picker open and closed again after. */
async function teamOptions(user: ReturnType<typeof userEvent.setup>) {
	await user.click(screen.getByRole("combobox", { name: "Team" }));
	const options = await screen.findAllByRole("option");
	const names = options.map((option) => option.textContent);
	await user.keyboard("{Escape}");
	await waitFor(() => expect(screen.queryByRole("option")).toBeNull());
	return names;
}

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
}

const NO_COUNT = {
	asOf: "2026-12-30T10:00:00Z",
	groups: [],
	incomplete: [],
	moreGroups: false,
} satisfies Wire<WorkCounts>;

/** GitHub as the read of the tools gives it: its pull requests, with its order and its words of their statuses. */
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
	types: GITHUB_TOOL.types.map((type) => ({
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

/** What the calendars asked, without their days, which follow the clock. The table names no type. */
const yearReadsOf = (reads: readonly URL[]) =>
	reads
		.filter(({ searchParams }) => searchParams.has("type") && searchParams.has("of"))
		.map(({ searchParams }) => ({
			of: searchParams.get("of"),
			type: searchParams.getAll("type"),
			person: searchParams.getAll("person"),
			by: searchParams.get("by"),
		}));

describe("Workspace activity", () => {
	let reads: URL[] = [];
	let automation: URL[] = [];
	let visibility: URL[] = [];
	let role: WorkspaceMembership["role"] = "MEMBER";
	const record = (request: Request) => {
		reads.push(new URL(request.url));
	};
	const readsOf = (path: string) => reads.filter((url) => apiPathOf(url).endsWith(path));
	beforeEach(() => {
		reads = [];
		automation = [];
		visibility = [];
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
			// Ada is the only member; Bob contributes without a membership.
			http.get("*/workspaces/:workspaceSlug/users", () =>
				HttpResponse.json([{ id: 7, login: "ada-lrz", name: "Ada", teams: [], url: "" }]),
			),
			http.get("*/workspaces/:workspaceSlug/activity/people", ({ request }) => {
				record(request);
				return HttpResponse.json(people);
			}),
			http.get("*/workspaces/:workspaceSlug/activity/facets", ({ request }) => {
				record(request);
				return HttpResponse.json({ repositories: people.repositories, teams: people.teams });
			}),
			http.get("*/workspaces/:workspaceSlug/activity/people/:userId", ({ request }) => {
				record(request);
				return HttpResponse.json(personDetail);
			}),
			http.get(/\/workspaces\/[^/]+\/activity\/(?:(?:people\/\d+|me)\/)?work/u, ({ request }) => {
				record(request);
				return HttpResponse.json(workPage);
			}),
			// The Overview reads what waits for the reader and what the other tools counted.
			http.get("*/workspaces/:workspaceSlug/activity/me/open-work", ({ request }) => {
				record(request);
				return HttpResponse.json(openWork);
			}),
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
			http.patch(
				"*/workspaces/:workspaceSlug/activity/people/:userId/public-visibility",
				({ request }) => {
					visibility.push(new URL(request.url));
					return new HttpResponse(null, { status: 204 });
				},
			),
			http.patch(
				"*/workspaces/:workspaceSlug/activity/people/:userId/automation",
				({ request }) => {
					automation.push(new URL(request.url));
					return new HttpResponse(null, { status: 204 });
				},
			),
		);
	});

	it.each(["detail=person:bob", "team=core", "source=17&repo=source:18", "repo=source:*"])(
		"refuses an ambiguous or reserved activity filter before any read (%s)",
		async (filter) => {
			listSources(["17", "18"]);
			renderRouteAtWithRouter(`/w/acme/work?view=workspace&${filter}`);
			await screen.findByRole(
				"heading",
				{ name: "We could not find this page" },
				ROUTE_RENDER_WAIT,
			);
			expect(reads).toHaveLength(0);
		},
	);

	it("drops the filter of one tool from an address of all tools, and reads nothing with it", async () => {
		listSources(["17", "18"]);
		server.use(
			http.get("*/workspaces/acme/activity/by-source", ({ request }) => {
				record(request);
				return HttpResponse.json([]);
			}),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&repo=acme/api");
		const tool = await screen.findByRole("combobox", { name: "Tool" }, ROUTE_RENDER_WAIT);
		expect(tool.textContent).toContain("All tools");
		await waitFor(() => expect(readsOf("/activity/by-source")).toHaveLength(1));
		expect(router.state.location.search.repo).toBeUndefined();
		expect(router.state.location.search.source).toBeUndefined();
		expect(reads.flatMap((url) => url.searchParams.getAll("repo"))).not.toContain("acme/api");
		expect(screen.queryByRole("combobox", { name: "Repository" })).toBeNull();
	});

	it("has the filter of a tool under the word of that tool, and only while the tool is chosen", async () => {
		const sites = [
			{ provider: "GITHUB", host: "github.com", sourceKey: "17" },
			{ provider: "GITLAB", host: "gitlab.test", sourceKey: "18" },
		].map((site) => exampleReference({ ...site, kind: "site", id: site.sourceKey }));
		const projects = ["acme/api", "acme/web"].map((key, index) => ({
			id: index + 1,
			key,
			reference: exampleWireReference({
				provider: "GITLAB",
				kind: "scm.repository",
				id: String(index + 1),
				sourceKey: "18",
				title: key,
			}),
		}));
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { activitySources: sites })]),
			),
			// The read of the people names what the filter offers.
			http.get("*/workspaces/acme/activity/people", () =>
				HttpResponse.json({ ...people, teams: [], repositories: projects }),
			),
			http.get("*/workspaces/acme/activity/by-source", () => HttpResponse.json([])),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&source=18&repo=acme/api",
		);
		// GitLab is chosen, so the filter has GitLab's word for what GitHub calls a repository.
		await screen.findByRole("combobox", { name: "Project" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("combobox", { name: "Repository" })).toBeNull();

		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: /GitHub/u }));
		await waitFor(() => expect(router.state.location.search.source).toBe("17"));
		expect(router.state.location.search.repo).toBeUndefined();
		await waitFor(() => expect(screen.queryByRole("combobox", { name: "Project" })).toBeNull());

		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: /GitLab/u }));
		await screen.findByRole("combobox", { name: "Project" });
		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: "All tools" }));
		await waitFor(() => expect(router.state.location.search.source).toBeUndefined());
		expect(router.state.location.search.repo).toBeUndefined();
		await waitFor(() => expect(screen.queryByRole("combobox", { name: "Project" })).toBeNull());
		expect(screen.queryByRole("combobox", { name: "Repository" })).toBeNull();
	});

	it("reads no list of all connections under a team, which the read cannot combine", async () => {
		listSources(["17", "18"]);
		const { queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=timeline&team=team:12",
		);
		await screen.findByRole("combobox", { name: "Tool" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(readsOf("/activity/work")).toHaveLength(0);
		// The page does not wait for a list that it does not read.
		expect(screen.getByRole("main").querySelector('[data-slot="skeleton"]')).toBeNull();
		expect(screen.queryByRole("button", { name: "Copy as text" })).toBeNull();
	});

	it("pins the only connection before sharing a filtered work address", async () => {
		listSources(["17"]);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&repo=acme/api");
		await waitFor(() => expect(readsOf("/activity/work").length).toBeGreaterThan(0));
		expect(router.state.location.search.source).toBe("17");
		expect(readsOf("/activity/work")[0]?.searchParams.getAll("repo")).toStrictEqual([
			"source:17",
			"acme/api",
		]);
	});

	it("keeps names without a person key as text when accounts share a login", async () => {
		const sources = ["17", "18"];
		const content = sources.map((sourceKey, index) => {
			const row = workItem(index + 1);
			assert(row.work);
			const actor = {
				id: index + 6,
				login: "ada-lrz",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "person",
					id: String(index + 6),
					sourceKey,
					title: "Ada",
				}),
			};
			row.work.reference = exampleWireReference({
				provider: "GITHUB",
				kind: "scm.pull_request",
				id: String(index + 1),
				sourceKey,
				title: `Pull request ${index + 1}`,
			});
			row.people = [actor];
			row.actions = [{ kind: "COMMENTED", count: 1 }];
			row.occurrences = [{ kind: "COMMENTED", actorId: actor.id, occurredAt: row.lastOccurredAt }];
			return row;
		});
		listSources(sources);
		server.use(
			http.get("*/workspaces/acme/activity/work", ({ request }) => {
				record(request);
				return HttpResponse.json({ content });
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline");
		await user.click(
			await screen.findByRole("button", { name: /Events for.*Pull request 2/u }, ROUTE_RENDER_WAIT),
		);
		expect(readsOf("/activity/work")[0]?.searchParams.get("repo")).toBe("source:*");
		expect(screen.queryByRole("link", { name: /Ada/u })).toBeNull();
		expect(screen.getAllByText(/Ada/u).length).toBeGreaterThan(0);
	});

	it("removes both histories after a refused source page and keeps them hidden through a later outage", async () => {
		const requests: URL[] = [];
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme/activity/work", () =>
				HttpResponse.json({ content: atlasWeek.items }),
			),
			http.get(
				"*/workspaces/acme/work/activity",
				({ request }) => {
					requests.push(new URL(request.url));
					return HttpResponse.json({ content: allWork, nextCursor: "next-source" });
				},
				{ once: true },
			),
			http.get(
				"*/workspaces/acme/work/activity",
				({ request }) => {
					requests.push(new URL(request.url));
					return HttpResponse.json({ status: 403, title: "Access denied" }, { status: 403 });
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/work/activity", () =>
				HttpResponse.json({ status: 503, title: "Not now" }, { status: 503 }),
			),
		);
		const user = userEvent.setup();
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline");
		await screen.findByText("Trail planning", undefined, ROUTE_RENDER_WAIT);
		screen.getByText("Keep routes offline");
		await user.click(screen.getByRole("button", { name: "Show earlier activity" }));
		await screen.findByText(/Ask a workspace admin or instance admin for access/u);
		expect(requests[1]?.searchParams.get("cursor")).toBe("next-source");
		expect(screen.queryByText("Keep routes offline")).toBeNull();
		expect(screen.queryByText("Trail planning")).toBeNull();
		expect(screen.queryByRole("button", { name: "Copy as text" })).toBeNull();
		await act(async () => {
			await queryClient.invalidateQueries({
				queryKey: getSourceActivityInfiniteQueryKey({
					path: { workspaceSlug: "acme" },
					query: { range: "90d", own: false, size: 30 },
				}),
				exact: true,
			});
		});
		await screen.findByRole("button", { name: /^Retry$/u });
		expect(screen.queryByText("Trail planning")).toBeNull();
		expect(screen.queryByText("Keep routes offline")).toBeNull();
	});

	it("copies the first 50 workspace items in server order with each omission", async () => {
		const [thread] = atlasWeek.sourceItems;
		assert(thread);
		const firstPage = [
			{ ...thread, omitted: 3 },
			...allWork.slice(1),
			...Array.from({ length: 50 - allWork.length }, (_, i) => ({
				...thread,
				itemId: String(800 + i),
				reference: { ...thread.reference, id: String(800 + i), title: `Route ${i}` },
			})),
		];
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get(
				"*/workspaces/acme/work/activity",
				({ request }) => {
					record(request);
					return HttpResponse.json({ content: allWork, nextCursor: "earlier" });
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/work/activity", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: firstPage, nextCursor: "earlier" });
			}),
			http.get("*/workspaces/acme/activity/work/list", ({ request }) => {
				record(request);
				return HttpResponse.json(workList([]));
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=timeline&team=team%3A7&from=2026-12-07&to=2026-12-13",
		);
		await screen.findByText("Trail planning", undefined, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: "Copy as text" }));
		const button = await screen.findByRole("button", { name: "Copy first 50 items" });
		const preview = screen.getByLabelText("Text to copy").textContent;
		await user.click(button);
		await screen.findByText("Copied first 50 items");
		const text = await navigator.clipboard.readText();
		expect(text).toBe(preview);
		expect(text).toContain("First 50 items");
		const rows = text.split("\n").filter((line) => line.startsWith("- "));
		expect(rows).toHaveLength(50);
		expect(rows[0]).toContain("3 events omitted");
		expect(rows[0]).toContain("Sam Reed");
		expect(rows[1]).toContain("Test a route without a signal");
		expect(rows[2]).toContain("Trail planning");
		expect(rows[3]).toContain("Keep routes offline");
		expect(rows.at(-1)).toContain("Route 41");
		expect(readsOf("/activity/work/list")).toHaveLength(0);
		const requests = readsOf("/work/activity").map((url) => Object.fromEntries(url.searchParams));
		expect(requests).toHaveLength(2);
		expect(requests[0]).toMatchObject({
			own: "false",
			team: "team:7",
			range: "custom",
			size: "30",
		});
		expect(requests[1]).toStrictEqual({ ...requests[0], size: "50" });
	});

	it("combines all connected tools, then removes the code rows for a selected conversation source", async () => {
		const requests: URL[] = [];
		const [discussion] = atlasWeek.sourceItems;
		assert(discussion);
		const { origin } = discussion.reference;
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme/activity/work", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: atlasWeek.items });
			}),
			http.get(
				"*/workspaces/acme/work/activity",
				({ request }) => {
					requests.push(new URL(request.url));
					return HttpResponse.json({ content: allWork });
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/work/activity", ({ request }) => {
				requests.push(new URL(request.url));
				return HttpResponse.json({ content: [discussion] });
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline");
		await screen.findByText("Trail planning", undefined, ROUTE_RENDER_WAIT);
		screen.getByText("Which map should we cache offline?");
		screen.getByText("Keep routes offline");
		expect(requests[0]?.searchParams.get("own")).toBe("false");
		expect(requests[0]?.searchParams.has("source")).toBe(false);
		expect(readsOf("/activity/work")).toHaveLength(0);
		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: new RegExp(origin.name, "u") }));
		await waitFor(() => expect(requests.at(-1)?.searchParams.get("source")).toBe(origin.sourceKey));
		await screen.findByText("Which map should we cache offline?");
		expect(screen.queryByText("Keep routes offline")).toBeNull();
		expect(screen.queryByText("Trail planning")).toBeNull();
		// A source without code has no trends.
		expect(screen.queryByRole("heading", { name: "Trends" })).toBeNull();
		expect(readsOf("/activity/work")).toHaveLength(0);
	});

	it("scopes a workspace path to one connection and resets it on switch", async () => {
		server.use(
			http.get("*/workspaces/acme/activity/by-source", ({ request }) => {
				record(request);
				return HttpResponse.json([]);
			}),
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
							exampleReference({
								provider: "GITLAB",
								kind: "site",
								id: "2",
								host: "gitlab.test",
								sourceKey: "18",
							}),
						],
					}),
				]),
			),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&source=18&repo=acme/api",
		);
		const picker = await screen.findByRole("combobox", { name: "Tool" }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(readsOf("/activity/people").at(-1)?.searchParams.getAll("repo")).toStrictEqual([
				"source:18",
				"acme/api",
			]),
		);
		await user.click(picker);
		await user.click(await screen.findByRole("option", { name: /GitHub/u }));
		for (const path of ["/activity/people", "/activity/work"]) {
			await waitFor(() =>
				expect(readsOf(path).at(-1)?.searchParams.getAll("repo")).toStrictEqual(["source:17"]),
			);
		}
		await act(async () => {
			await router.navigate({
				to: ".",
				search: (previous) => ({ ...previous, list: "timeline" }),
			});
		});
		await user.click(screen.getByRole("combobox", { name: "Tool" }));
		await user.click(await screen.findByRole("option", { name: "All tools" }));
		await waitFor(() =>
			expect(readsOf("/activity/work").at(-1)?.searchParams.getAll("repo")).toStrictEqual([
				"source:*",
			]),
		);
		expect(screen.queryByRole("combobox", { name: "Team" })).toBeNull();
		expect(router.state.location.search.source).toBeUndefined();
		await act(async () => {
			await router.navigate({
				to: ".",
				search: (previous) => ({ ...previous, list: undefined }),
			});
		});
		await waitFor(() => expect(readsOf("/activity/by-source")).toHaveLength(1));
		expect(screen.getByRole("combobox", { name: "Tool" }).textContent).toContain("All tools");
		expect(router.state.location.search.source).toBeUndefined();
		expect(readsOf("/activity/people").every((read) => read.searchParams.has("repo"))).toBe(true);
	});

	/**
	 * People and automation as the server classifies them, by workspace: a classification moves the
	 * account between the two lists. Returns the classified accounts, `workspace/userId`, for a test
	 * that holds a reply to record the change itself.
	 */
	function serveClassification(): Set<string> {
		const automated = new Set<string>();
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people", ({ request, params }) => {
				record(request);
				const moved = (id: number) => automated.has(`${String(params.workspaceSlug)}/${id}`);
				return HttpResponse.json({
					...people,
					people: people.people.filter(({ person }) => !moved(person.id)),
					automation: people.people
						.filter(({ person }) => moved(person.id))
						.map((entry) => ({ ...entry, kind: "AUTOMATION" })),
				});
			}),
			http.patch(
				"*/workspaces/:workspaceSlug/activity/people/:userId/automation",
				({ request, params }) => {
					const url = new URL(request.url);
					automation.push(url);
					const account = `${String(params.workspaceSlug)}/${String(params.userId)}`;
					if (url.searchParams.get("treatAsAutomation") === "true") {
						automated.add(account);
					} else {
						automated.delete(account);
					}
					return new HttpResponse(null, { status: 204 });
				},
			),
		);
		return automated;
	}

	it("reads everyone on People for the last 90 days and omits the default period", async () => {
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(readsOf("/activity/people").length).toBeGreaterThan(0));
		const [first] = readsOf("/activity/people");
		expect(first?.search).toBe("?range=90d");
		// The newest work above the people is the first page of the timeline.
		await waitFor(() => expect(readsOf("/activity/work")).toHaveLength(1));
		expect(router.state.location.href).toBe("/w/acme/work?view=workspace&list=people");
	});

	it("refreshes the filtered people after hiding and showing a member in Members", async () => {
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
		const beta = workspaceListItem("beta", { id: 2 });
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme"), beta])),
			http.get("*/workspaces/beta", () => HttpResponse.json(beta)),
			http.get("*/workspaces/acme/members", () =>
				HttpResponse.json({ content: [bob()], page: 0, size: 10, totalElements: 1, totalPages: 1 }),
			),
			http.patch<never, SetMemberHiddenRequest>(
				"*/workspaces/acme/members/80/hidden",
				async ({ request }) => {
					({ hidden } = await request.json());
					return HttpResponse.json(bob());
				},
			),
			http.get("*/workspaces/acme/activity/people", ({ request }) => {
				record(request);
				return HttpResponse.json(peopleWithBobVisibility(hidden));
			}),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/beta/work?view=workspace&list=people&team=core",
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		const openPeople = async (workspaceSlug: string) => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug },
					search: { view: "workspace", list: "people", team: "core" },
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

		await screen.findByText("2 people", undefined, ROUTE_RENDER_WAIT);
		expect(
			readsOf("/beta/activity/people").map((url) => url.searchParams.get("team")),
		).toStrictEqual(["core"]);
		await openPeople("acme");
		await screen.findByText("2 people", undefined, ROUTE_RENDER_WAIT);
		bobReviewsLink();
		expect(
			readsOf("/acme/activity/people").map((url) => url.searchParams.get("team")),
		).toStrictEqual(["core"]);

		await openMembers();
		await user.click(await screen.findByRole("button", hide, ROUTE_RENDER_WAIT));
		await screen.findByRole("button", show, ROUTE_RENDER_WAIT);
		await openPeople("acme");
		await screen.findByText("1 person", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("row", { name: /Bob/u })).toBeNull();

		await openMembers();
		await user.click(await screen.findByRole("button", show, ROUTE_RENDER_WAIT));
		await screen.findByRole("button", hide, ROUTE_RENDER_WAIT);
		await openPeople("acme");
		await screen.findByText("2 people", undefined, ROUTE_RENDER_WAIT);
		bobReviewsLink();

		const betaPeopleKey = getActivityPeopleQueryKey({
			path: { workspaceSlug: "beta" },
			query: { range: "90d", team: "core" },
		});
		expect(queryClient.getQueryState(betaPeopleKey)?.isInvalidated).toBe(false);
		await openPeople("beta");
		await screen.findByText("2 people", undefined, ROUTE_RENDER_WAIT);
		expect(readsOf("/beta/activity/people")).toHaveLength(1);
	});

	it("switches between the workspace's work and your own with one control and keeps the period", async () => {
		const user = userEvent.setup();
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/me", () => HttpResponse.json(personDetail)),
			http.get("*/workspaces/:workspaceSlug/activity/me/open-work", () =>
				HttpResponse.json(openWork),
			),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&range=30d&team=core");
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
		expect(router.state.location.search.team).toBeUndefined();
		await waitFor(() =>
			expect(
				within(screen.getByRole("radiogroup", { name: "Whose work" }))
					.getByRole("radio", { name: "Yours" })
					.getAttribute("aria-checked"),
			).toBe("true"),
		);
		expect(window.localStorage.getItem("hephaestus:page-view:acme:activity")).toBe("yours");
	});

	describe("People read recovery", () => {
		const recoveredPeople = {
			...people,
			people: people.people.slice(0, 1).map((entry) => ({
				...entry,
				person: {
					...entry.person,
					id: 19,
					login: "grace",
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "person",
						id: "19",
						title: "Grace",
					}),
				},
			})),
		};
		const queryKey = getActivityPeopleQueryKey({
			path: { workspaceSlug: "acme" },
			query: { range: "90d" },
		});

		it("keeps the same workspace's people through a failed refresh and retries the warning", async () => {
			const user = userEvent.setup();
			const served = servePeople([people, { status: 503 }, recoveredPeople]);
			const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
			await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
			await act(async () => {
				await queryClient.invalidateQueries({ queryKey, exact: true });
			});

			const warning = await within(screen.getByRole("main")).findByRole("alert");
			expect(served.map(({ status }) => status)).toStrictEqual([200, 503]);
			expect(screen.queryByRole("table", { name: "People" })).not.toBeNull();
			expect(screen.queryByRole("link", { name: /\bBob\b/u })).not.toBeNull();
			await user.click(within(warning).getByRole("button", { name: "Retry" }));

			await screen.findByRole("link", { name: /\bGrace\b/u });
			expect(served.map(({ status }) => status)).toStrictEqual([200, 503, 200]);
			expect(screen.queryByRole("link", { name: /\bBob\b/u })).toBeNull();
			expect(within(screen.getByRole("main")).queryByRole("alert")).toBeNull();
		});

		it("does not call a failed first People read empty and retries it", async () => {
			const user = userEvent.setup();
			const served = servePeople([{ status: 503 }, recoveredPeople]);
			renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
			const warning = await within(
				await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT),
			).findByRole("alert", undefined, ROUTE_RENDER_WAIT);

			expect(screen.queryByRole("table", { name: "People" })).toBeNull();
			expect(screen.queryByText(/^No activity/u)).toBeNull();
			await user.click(within(warning).getByRole("button", { name: "Retry" }));
			await screen.findByRole("link", { name: /\bGrace\b/u });
			expect(served.map(({ status }) => status)).toStrictEqual([503, 200]);
		});

		it("keeps refused people hidden through a later outage until an authorized read", async () => {
			const served = servePeople([people, { status: 403 }, { status: 503 }, recoveredPeople]);
			const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
			await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
			const refresh = async () => {
				await act(async () => {
					await queryClient.invalidateQueries({ queryKey, exact: true });
				});
			};

			await refresh();
			await screen.findByText("Ask a workspace admin or instance admin for access.");
			expect(screen.queryByRole("table", { name: "People" })).toBeNull();
			await refresh();
			await screen.findByRole("button", { name: "Retry" });
			expect(screen.queryByRole("table", { name: "People" })).toBeNull();
			expect(screen.queryByRole("link", { name: /\bBob\b/u })).toBeNull();
			await refresh();

			await screen.findByRole("link", { name: /\bGrace\b/u });
			expect(served.map(({ status }) => status)).toStrictEqual([200, 403, 503, 200]);
			expect(screen.queryByRole("link", { name: /\bBob\b/u })).toBeNull();
		});

		it("shows none of the previous workspace's people when the next workspace read fails", async () => {
			const user = userEvent.setup();
			const served = servePeople([people, { status: 503 }, recoveredPeople]);
			server.use(
				http.get("*/workspaces", () =>
					HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
				),
				http.get("*/workspaces/other", () =>
					HttpResponse.json({
						...workspaceListItem("other"),
						hasScmIdentity: true,
						ownActivitySources: [],
					}),
				),
			);
			const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
			await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
			await router.navigate({
				to: "/w/$workspaceSlug/work",
				params: { workspaceSlug: "other" },
				search: { view: "workspace", list: "people" },
			});
			const warning = await within(screen.getByRole("main")).findByRole("alert");

			expect(screen.queryByRole("table", { name: "People" })).toBeNull();
			expect(screen.queryByRole("link", { name: /\bBob\b/u })).toBeNull();
			await user.click(within(warning).getByRole("button", { name: "Retry" }));
			await screen.findByRole("link", { name: /\bGrace\b/u });
			expect(served).toStrictEqual([
				{ path: "/workspaces/acme/activity/people", status: 200 },
				{ path: "/workspaces/other/activity/people", status: 503 },
				{ path: "/workspaces/other/activity/people", status: 200 },
			]);
		});
	});

	it("shows all work at its address and retains the scope and sort on the way back", async () => {
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&range=30d&team=core&repo=acme/api&sort=name&list=people",
		);
		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await act(async () => {
			await router.navigate({
				to: ".",
				search: (previous) => ({ ...previous, list: "timeline" }),
			});
		});
		await waitFor(() => expect(readsOf("/activity/work")).toHaveLength(1));
		expect(screen.queryByRole("table", { name: "People" })).toBeNull();
		expect(readsOf("/activity/work")[0]?.searchParams.get("range")).toBe("30d");
		expect(readsOf("/activity/work")[0]?.searchParams.get("team")).toBe("core");
		expect(readsOf("/activity/work")[0]?.searchParams.getAll("repo")).toStrictEqual(["acme/api"]);
		// The people already read hold the pickers' options.
		expect(readsOf("/activity/facets")).toStrictEqual([]);
		act(() => {
			router.history.back();
		});
		await waitFor(() =>
			expect(router.state.location.href).toBe(
				"/w/acme/work?view=workspace&range=30d&team=core&repo=acme/api&sort=name&list=people",
			),
		);
		expect(screen.getByRole("button", { name: "Name" }).getAttribute("aria-pressed")).toBe("true");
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
		expect(listTargetOf(screen.getByRole("link", { name: "Show all pull requests" }))).toBe(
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
				return HttpResponse.json(yearCountsOf(request));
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
			{ of: "activity", type: ["github.pull_request"], person: [], by: "type" },
			{ of: "activity", type: ["github.pull_request"], person: [], by: "day" },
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
				return HttpResponse.json(mergedCountsOf(request));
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
		await waitFor(() => expect(readsOf("/activity/people")).toHaveLength(1), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		// The table under the charts counts by type and names none.
		expect(
			readsOf("/work/counts").filter(({ searchParams }) => searchParams.has("type")),
		).toStrictEqual([]);
		expect(readsOf("/work/durations")).toStrictEqual([]);
	});

	it("asks for no time to merge of all of the history, which has no days", async () => {
		serveGitHubRequests();
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace&range=all");
		await waitFor(() => expect(readsOf("/activity/people")).toHaveLength(1), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(readsOf("/work/durations")).toStrictEqual([]);
		expect(screen.queryByRole("table", { name: "Time to merge" })).toBeNull();
	});

	it.each(["team=core", "repo=acme%2Fapi"])(
		"counts no open work under a filter that the count cannot take (%s)",
		async (filter) => {
			serveGitHubRequests();
			const { queryClient } = renderRouteAtWithRouter(`/w/acme/work?view=workspace&${filter}`);
			await waitFor(() => expect(readsOf("/activity/people")).toHaveLength(1), ROUTE_RENDER_WAIT);
			await waitFor(() => expect(queryClient.isFetching()).toBe(0));
			expect(
				readsOf("/work/counts").filter(({ searchParams }) => searchParams.has("type")),
			).toStrictEqual([]);
			expect(readsOf("/work/durations")).toStrictEqual([]);
			expect(screen.queryByRole("list", { name: "Open pull requests" })).toBeNull();
		},
	);

	it("reads nobody's open work and nothing outside code for one tool with code", async () => {
		const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
		await waitFor(() => expect(readsOf("/activity/people")).toHaveLength(1), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(readsOf("/activity/me/open-work")).toStrictEqual([]);
		expect(readsOf("/work/activity/summary")).toStrictEqual([]);
	});

	it("drops the counts of a tool that left the workspace while its address stays", async () => {
		const [thread] = atlasWeek.sourceItems;
		assert(thread);
		const { origin } = thread.reference;
		assert(origin.sourceKey);
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([connectedWorkspace])),
			http.get("*/workspaces/acme/work/activity", () => HttpResponse.json({ content: [] })),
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
		const { queryClient } = renderRouteAtWithRouter(
			`/w/acme/work?view=workspace&source=${encodeURIComponent(origin.sourceKey)}`,
		);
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
		);
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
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
			http.get("*/workspaces/acme/work/activity", () => HttpResponse.json({ content: [] })),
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
	it("opens by item without counting people and reads its filter options once", async () => {
		const user = userEvent.setup();
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=timeline",
		);
		await waitFor(() => expect(readsOf("/activity/work")).toHaveLength(1), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(screen.getByRole("main").querySelector('[data-slot="skeleton"]')).toBeNull();
		await user.click(await teamPicker("Everyone", ROUTE_RENDER_WAIT));
		await user.click(await screen.findByRole("option", { name: "Core / Backend" }));
		await waitFor(() =>
			expect(readsOf("/activity/work").map((url) => url.searchParams.get("team"))).toContain(
				"backend",
			),
		);
		expect(router.state.location.search.team).toBe("backend");
		expect(readsOf("/activity/facets").map(({ search }) => search)).toStrictEqual([""]);
		expect(readsOf("/activity/people")).toStrictEqual([]);
	});

	it("keeps a filtered timeline visible when its pickers fail, and retries only the pickers", async () => {
		server.use(
			http.get(
				"*/workspaces/acme/activity/facets",
				({ request }) => {
					record(request);
					return HttpResponse.json({ status: 500 }, { status: 500 });
				},
				{ once: true },
			),
		);
		server.use(
			http.get("*/workspaces/acme/activity/work", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: [workItem(1)] });
			}),
			http.get("*/workspaces/acme/activity/work/list", () =>
				HttpResponse.json(workList([workItem(1)])),
			),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=timeline&team=backend",
		);
		await screen.findByText("We could not load activity filters", undefined, ROUTE_RENDER_WAIT);
		await screen.findByText("Pull request 1");
		expect(screen.getByRole("combobox", { name: "Team" }).textContent).toBe("backend");
		await user.click(screen.getByRole("button", { name: "Copy as text" }));
		await user.click(await screen.findByRole("button", { name: "Copy 1 item" }));
		await screen.findByText("Copied 1 item");
		await expect(navigator.clipboard.readText()).resolves.toContain("## backend,");
		const response = deferred<Response>();
		server.use(
			http.get("*/workspaces/acme/activity/facets", async ({ request }) => {
				record(request);
				return response.promise;
			}),
		);
		const retry = screen.getByRole("button", { name: "Retry" });
		try {
			await user.click(retry);
			await waitFor(() => expect(readsOf("/activity/facets")).toHaveLength(2));
			await expect(screen.findByRole("button", { name: "Retrying…" })).resolves.toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
			expect(document.activeElement).toBe(retry);
			expect(screen.getByText("Pull request 1")).not.toBeNull();
			expect(screen.getByRole("button", { name: "Copy as text" })).not.toBeNull();
			expect(screen.getByRole("combobox", { name: "Team" }).textContent).toBe("backend");
		} finally {
			response.resolve(
				HttpResponse.json({ teams: people.teams, repositories: people.repositories }),
			);
		}
		await teamPicker("Core / Backend");
		expect(screen.queryByText("We could not load activity filters")).toBeNull();
		expect(router.state.location.search.team).toBe("backend");
		expect(readsOf("/activity/facets")).toHaveLength(2);
		expect(readsOf("/activity/work")).toHaveLength(1);
		expect(readsOf("/activity/people")).toHaveLength(0);
	});

	it("does not carry the pickers' options into another workspace's timeline", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
			),
			http.get("*/workspaces/other", () =>
				HttpResponse.json({
					...workspaceListItem("other"),
					hasScmIdentity: true,
					ownActivitySources: [],
				}),
			),
			http.get("*/workspaces/other/activity/facets", ({ request }) => {
				record(request);
				return HttpResponse.json({
					repositories: [
						{
							id: 99,
							key: "other/api",
							reference: exampleWireReference({
								provider: "GITHUB",
								kind: "scm.repository",
								id: "99",
								title: "other/api",
							}),
						},
					],
					teams: [
						{
							id: 99,
							key: "other",
							reference: exampleWireReference({
								provider: "GITHUB",
								kind: "team",
								id: "99",
								title: "Other team",
							}),
						},
					],
				});
			}),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await router.navigate({
			to: "/w/$workspaceSlug/work",
			params: { workspaceSlug: "other" },
			search: { view: "workspace", list: "timeline" },
		});
		await waitFor(() =>
			expect(readsOf("/activity/facets").map((url) => apiPathOf(url))).toContain(
				"/workspaces/other/activity/facets",
			),
		);
		await user.click(await teamPicker("Everyone"));
		await expect(screen.findByRole("option", { name: "Other team" })).resolves.not.toBeNull();
		expect(screen.queryByRole("option", { name: "Core" })).toBeNull();
		expect(screen.queryByRole("option", { name: "Core / Backend" })).toBeNull();
		expect(readsOf("/activity/people").every(({ pathname }) => pathname.includes("/acme/"))).toBe(
			true,
		);
	});

	/** The timeline's filter reads answer in turn; its work read always answers. */
	function serveFacets(
		answers: readonly ({ teams: unknown[]; repositories: unknown[] } | { status: number })[],
	) {
		const served: number[] = [];
		server.use(
			http.get("*/workspaces/acme/activity/facets", ({ request }) => {
				record(request);
				const answer = answers[served.length];
				assert(answer, "Filter read exceeded the prepared responses");
				const status = "status" in answer ? answer.status : 200;
				served.push(status);
				return HttpResponse.json(answer, { status });
			}),
			http.get("*/workspaces/acme/activity/work", ({ request }) => {
				record(request);
				return HttpResponse.json({ content: [workItem(1)] });
			}),
		);
		return served;
	}

	describe("Timeline filter read recovery", () => {
		const freshFacets = {
			teams: [
				{
					id: 30,
					key: "platform",
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "team",
						id: "30",
						title: "Platform",
					}),
				},
			],
			repositories: [
				{
					id: 30,
					key: "acme/platform",
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "scm.repository",
						id: "30",
						title: "acme/platform",
					}),
				},
				{
					id: 31,
					key: "acme/docs",
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "scm.repository",
						id: "31",
						title: "acme/docs",
					}),
				},
			],
		};
		const facetsKey = getActivityFacetsQueryKey({ path: { workspaceSlug: "acme" } });

		it("hides refused filter options from a timeline, keeps them hidden through an outage, and shows only a fresh read", async () => {
			const served = serveFacets([
				{ teams: people.teams, repositories: people.repositories },
				{ status: 403 },
				{ status: 503 },
				freshFacets,
			]);
			const user = userEvent.setup();
			const { router, queryClient } = renderRouteAtWithRouter(
				"/w/acme/work?view=workspace&list=timeline&team=backend",
			);
			await teamPicker("Core / Backend", ROUTE_RENDER_WAIT);
			await screen.findByText("Pull request 1");
			await expect(teamOptions(user)).resolves.toStrictEqual([
				"Everyone",
				"Core",
				"Core / Backend",
			]);
			screen.getByRole("combobox", { name: "Repository" });
			const reread = async () => {
				await act(async () => {
					await queryClient.invalidateQueries({ queryKey: facetsKey, exact: true });
				});
			};

			await reread();
			await screen.findByText("Ask a workspace admin or instance admin for access.");
			expect(served).toStrictEqual([200, 403]);
			await expect(teamOptions(user)).resolves.toStrictEqual(["Everyone"]);
			expect(screen.queryByRole("combobox", { name: "Repository" })).toBeNull();
			// The chosen team stays as the address names it, so the filter can still be cleared.
			expect(screen.getByRole("combobox", { name: "Team" }).textContent).toBe("backend");
			expect(screen.queryByRole("button", { name: /^Retry/u })).toBeNull();

			await reread();
			await screen.findByRole("button", { name: /^Retry$/u });
			expect(served).toStrictEqual([200, 403, 503]);
			await expect(teamOptions(user)).resolves.toStrictEqual(["Everyone"]);
			expect(screen.queryByRole("combobox", { name: "Repository" })).toBeNull();

			await user.click(screen.getByRole("button", { name: /^Retry$/u }));
			await screen.findByRole("combobox", { name: "Repository" });
			expect(served).toStrictEqual([200, 403, 503, 200]);
			await expect(teamOptions(user)).resolves.toStrictEqual(["Everyone", "Platform"]);
			expect(screen.queryByText("We could not load activity filters")).toBeNull();
			expect(screen.getByText("Pull request 1")).not.toBeNull();
			expect(screen.getByRole("button", { name: "Copy as text" })).not.toBeNull();
			expect(router.state.location.search.team).toBe("backend");
			expect(readsOf("/activity/work")).toHaveLength(1);
			expect(readsOf("/activity/people")).toHaveLength(0);
		});

		it("keeps a timeline's filter options through an outage beside the failure, and retries it", async () => {
			const served = serveFacets([
				{ teams: people.teams, repositories: people.repositories },
				{ status: 503 },
			]);
			const user = userEvent.setup();
			const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline");
			await teamPicker("Everyone", ROUTE_RENDER_WAIT);
			await screen.findByText("Pull request 1");
			await act(async () => {
				await queryClient.invalidateQueries({ queryKey: facetsKey, exact: true });
			});

			await screen.findByText("We could not load activity filters");
			expect(served).toStrictEqual([200, 503]);
			await expect(teamOptions(user)).resolves.toStrictEqual([
				"Everyone",
				"Core",
				"Core / Backend",
			]);
			screen.getByRole("combobox", { name: "Repository" });

			const response = deferred<Response>();
			server.use(
				http.get("*/workspaces/acme/activity/facets", async ({ request }) => {
					record(request);
					return response.promise;
				}),
			);
			await user.click(screen.getByRole("button", { name: /^Retry$/u }));
			try {
				const retrying = await screen.findByRole("button", { name: "Retrying…" });
				expect(retrying.getAttribute("aria-disabled")).toBe("true");
			} finally {
				response.resolve(HttpResponse.json(freshFacets));
			}
			await waitFor(() =>
				expect(screen.queryByText("We could not load activity filters")).toBeNull(),
			);
			await expect(teamOptions(user)).resolves.toStrictEqual(["Everyone", "Platform"]);
			expect(readsOf("/activity/facets")).toHaveLength(3);
			expect(readsOf("/activity/people")).toHaveLength(0);
		});

		it("offers no filter options and no retry when a timeline's first filter read is refused", async () => {
			const served = serveFacets([{ status: 403 }]);
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline&repo=acme/api");
			await screen.findByText(
				"Ask a workspace admin or instance admin for access.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			await screen.findByText("Pull request 1");
			expect(served).toStrictEqual([403]);
			await expect(teamOptions(user)).resolves.toStrictEqual(["Everyone"]);
			expect(screen.queryByRole("button", { name: /^Retry/u })).toBeNull();
			// The address can be cleared without revealing a name after a refused read.
			const filter = screen.getByRole("combobox", { name: "Repository" });
			expect(filter.textContent).not.toContain("acme/api");
			screen.getByRole("button", { name: "Clear" });
			expect(readsOf("/activity/people")).toHaveLength(0);
		});
	});

	it("reads the scope a readable address names, by slug and path", async () => {
		const address =
			"/w/acme/work?view=workspace&list=people&range=1y&team=core&repo=acme/api&repo=acme/web&sort=name";
		const { router } = renderRouteAtWithRouter(address);

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(readsOf("/activity/people").length).toBeGreaterThan(0));
		const [first] = readsOf("/activity/people");
		expect(first?.searchParams.get("range")).toBe("1y");
		expect(first?.searchParams.get("team")).toBe("core");
		expect(first?.searchParams.getAll("repo")).toStrictEqual(["acme/api", "acme/web"]);
		expect(router.state.location.href).toBe(address);
		expect(screen.getByRole("button", { name: "Name" }).getAttribute("aria-pressed")).toBe("true");
	});

	it("falls back to the defaults for values it does not know", async () => {
		renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&range=5y&sort=score&dir=up&from=2026-13-01",
		);

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(readsOf("/activity/people").length).toBeGreaterThan(0));
		expect(readsOf("/activity/people")[0]?.search).toBe("?range=90d");
		expect(screen.getByRole("button", { name: "Name" }).getAttribute("aria-pressed")).toBe("false");
	});

	it("keeps name order in the address and clears it for latest activity", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
		const toggle = await screen.findByRole("button", { name: "Name" }, ROUTE_RENDER_WAIT);
		await user.click(toggle);
		await waitFor(() =>
			expect(router.state.location.searchStr).toBe("?view=workspace&list=people&sort=name"),
		);
		expect(peopleNames()).toStrictEqual(["Ada", "Bob"]);
		await user.click(toggle);
		await waitFor(() =>
			expect(router.state.location.searchStr).toBe("?view=workspace&list=people"),
		);
		expect(peopleNames()).toStrictEqual(["Ada", "Bob"]);
	});

	it("opens the review count in the person's own category", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
		const table = await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await user.click(within(table).getByRole("link", { name: /9 .*reviewed/iu }));
		await waitFor(() =>
			expect(router.state.location.search.detail).toStrictEqual(["person:bob", "activity:reviews"]),
		);
		await waitFor(() =>
			expect(
				readsOf("/activity/people/8/work").some((url) =>
					url.searchParams.getAll("kinds").includes("REVIEW_APPROVED"),
				),
			).toBe(true),
		);
	});

	it("writes each repository as its own key, and Clear removes them and keeps focus in the filters", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");

		await user.click(
			await screen.findByRole("combobox", { name: "Repository" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "acme/api · GitHub" }));
		await user.click(await screen.findByRole("option", { name: "acme/web · GitHub" }));

		await waitFor(() =>
			expect(router.state.location.searchStr).toBe(
				"?view=workspace&list=people&repo=acme/api&repo=acme/web",
			),
		);
		await waitFor(() =>
			expect(readsOf("/activity/people").at(-1)?.searchParams.getAll("repo")).toStrictEqual([
				"acme/api",
				"acme/web",
			]),
		);
		await user.keyboard("{Escape}");
		const reset = screen.getByRole("button", { name: "Clear" });
		act(() => reset.focus());
		await user.keyboard("{Enter}");
		await waitFor(() =>
			expect(router.state.location.href).toBe("/w/acme/work?view=workspace&list=people"),
		);
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("group", { name: "Filters" })),
		);
	});

	it("keeps a repository the server does not know clearable", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people", ({ request }) =>
				unknownRepository(request),
			),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&repo=acme/old",
		);

		await within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT)).findByRole(
			"alert",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await user.click(screen.getByRole("button", { name: "Clear" }));

		await waitFor(() =>
			expect(router.state.location.href).toBe("/w/acme/work?view=workspace&list=people"),
		);
		await screen.findByRole("table", { name: "People" });
	});

	it("writes a preset over a custom period and drops the custom days", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&from=2026-03-01&to=2026-03-31",
		);
		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/people")[0]?.searchParams.get("range")).toBe("custom");

		await user.click(screen.getByRole("radio", { name: "12 months" }));

		await waitFor(() =>
			expect(router.state.location.href).toBe("/w/acme/work?view=workspace&list=people&range=1y"),
		);
	});

	it.each([
		["a last day after today", "from=2026-01-01&to=2999-12-31"],
		["a first day before any history", "from=1970-01-01&to=2026-01-31"],
	])("drops a custom period with %s", async (_case, days) => {
		renderRouteAtWithRouter(`/w/acme/work?view=workspace&list=people&${days}`);

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/people")[0]?.search).toBe("?range=90d");
	});

	it("keeps the pickers' options while another team's people load", async () => {
		const held = deferred();
		server.use(http.get("*/workspaces/:workspaceSlug/activity/people", firstAtOnce(held.promise)));
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");

		await user.click(await teamPicker("Everyone", ROUTE_RENDER_WAIT));
		await user.click(await screen.findByRole("option", { name: "Core" }));
		await screen.findByRole("table", { name: "Loading people", busy: true }, ROUTE_RENDER_WAIT);

		expect(screen.getByRole("combobox", { name: "Team" }).textContent).toBe("Core");
		await user.click(screen.getByRole("combobox", { name: "Repository" }));
		const options = await screen.findAllByRole("option");
		expect(options.map((option) => option.textContent)).toStrictEqual([
			"acme/api · GitHub",
			"acme/web · GitHub",
		]);
		held.resolve();
	});

	it("lists none of everyone's work as a person's before the people say who they are", async () => {
		const held = deferred();
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people", async () => {
				await held.promise;
				return HttpResponse.json(people);
			}),
			http.get(/\/workspaces\/[^/]+\/activity\/(?:(?:people\/\d+|me)\/)?work/u, () =>
				HttpResponse.json({ content: [workItem(1)] }),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline&detail=person:bob");

		const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		// The page's own timeline has the work; the level, whose person is not known yet, does not.
		await waitFor(() => expect(screen.getAllByText("Pull request 1")).toHaveLength(1));
		expect(within(level).queryByText("Pull request 1")).toBeNull();
		expect(within(level).queryByRole("button", { name: /Copy as text/u })).toBeNull();
		held.resolve();
	});

	it("writes a team by its slug, never its id", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");

		await user.click(await teamPicker("Everyone", ROUTE_RENDER_WAIT));
		const options = await screen.findAllByRole("option");
		expect(options.map((option) => option.textContent)).toStrictEqual([
			"Everyone",
			"Core",
			"Core / Backend",
		]);
		await user.click(screen.getByRole("option", { name: "Core / Backend" }));
		await waitFor(() =>
			expect(router.state.location.href).toBe(
				"/w/acme/work?view=workspace&list=people&team=backend",
			),
		);
		await waitFor(() =>
			expect(readsOf("/activity/people").map((url) => url.searchParams.get("team"))).toContain(
				"backend",
			),
		);
	});

	it("carries the period, and only the period, to your own Activity", async () => {
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&from=2026-03-01&to=2026-03-31&team=core",
		);
		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);

		await router.navigate({
			to: "/w/$workspaceSlug/work",
			params: { workspaceSlug: "acme" },
			search: { view: "yours" },
		});

		expect(router.state.location.href).toBe(
			"/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31",
		);
	});

	it("reads a person opened by login in the page's scope", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people&team=core&detail=person:bob");

		await waitFor(
			() => expect(readsOf("/activity/people/8").length).toBeGreaterThan(0),
			ROUTE_RENDER_WAIT,
		);
		expect(readsOf("/activity/people/8")[0]?.searchParams.get("team")).toBe("core");
		expect(readsOf("/activity/people/8/work")[0]?.searchParams.get("team")).toBe("core");
	});

	it("marks retained repository counts until the newly selected range arrives", async () => {
		const held = deferred();
		const api = {
			repository: {
				id: 1,
				key: "acme/api",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "scm.repository",
					id: "1",
					title: "acme/api",
				}),
			},
			counts: {
				...counts,
				contributions: 3,
				pullRequestsOpened: 1,
				pullRequestsReviewed: 2,
				comments: 2,
			},
		};
		const web = {
			repository: {
				id: 2,
				key: "acme/web",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "scm.repository",
					id: "2",
					title: "acme/web",
				}),
			},
			counts: {
				...counts,
				contributions: 2,
				pullRequestsOpened: 1,
				pullRequestsMerged: 0,
				pullRequestsReviewed: 1,
				comments: 2,
			},
		};
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people/:userId", () =>
				HttpResponse.json({ ...personDetail, repositories: [api, web] }),
			),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&detail=person:ada-lrz");
		try {
			const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
			const region = await within(level).findByRole("region", { name: "Repositories" });
			expect(region.getAttribute("aria-busy")).not.toBe("true");
			within(region).getByRole("cell", { name: "3" });
			server.use(
				http.get("*/workspaces/:workspaceSlug/activity/people/:userId", async () => {
					await held.promise;
					return HttpResponse.json({
						...personDetail,
						counts: { ...counts, contributions: 9, pullRequestsOpened: 6 },
						weeks: personDetail.weeks.map((week) => ({
							...week,
							counts: { ...counts, contributions: 9, pullRequestsOpened: 6 },
						})),
						repositories: [
							{ ...api, counts: { ...api.counts, contributions: 7, pullRequestsOpened: 5 } },
							web,
						],
					});
				}),
			);
			await router.navigate({
				to: "/w/$workspaceSlug/work",
				params: { workspaceSlug: "acme" },
				search: { view: "workspace", detail: ["person:ada-lrz"], range: "30d" },
			});
			await waitFor(() => expect(region.getAttribute("aria-busy")).toBe("true"));
			within(region).getByRole("cell", { name: "3" });
			expect(within(region).getByRole("paragraph").textContent).toBe("Updating repository counts…");
			held.resolve();
			await waitFor(() => expect(region.getAttribute("aria-busy")).not.toBe("true"));
			expect(within(region).queryByRole("cell", { name: "3" })).toBeNull();
			expect(within(region).queryByText("Updating repository counts…")).toBeNull();
			within(region).getByRole("cell", { name: "7" });
			within(region).getByRole("cell", { name: /acme\/api/u });
		} finally {
			held.resolve();
		}
	});

	it("reads a category stacked over a person as that person's", async () => {
		renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&detail=person:bob&detail=activity:reviews",
		);

		await waitFor(
			() =>
				expect(
					readsOf("/activity/people/8/work").map((url) =>
						url.searchParams.getAll("kinds").join(","),
					),
				).toContain("REVIEW_APPROVED,REVIEW_CHANGES_REQUESTED,REVIEW_COMMENTED"),
			ROUTE_RENDER_WAIT,
		);
	});

	it("opens no category without a person to own it", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people&detail=activity:reviews");

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	it.each(["duplicate", "unavailable"])(
		"does not open a person when their identity is %s",
		async (reason) => {
			role = "ADMIN";
			serveAmbiguousPerson(reason);
			renderRouteAtWithRouter("/w/acme/work?view=workspace&detail=person:bob");
			const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
			await within(level).findByText("Person unavailable");
			expect(reads.filter((url) => /\/people\/\d+/u.test(apiPathOf(url)))).toStrictEqual([]);
			expect(
				within(level).queryByRole("button", { name: /^Hide|Treat as automation/u }),
			).toBeNull();
		},
	);

	it("says a person opened by address did nothing in the period", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=workspace&detail=person:carol");

		const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		await within(level).findByText("No activity in this period");
		expect(reads.filter((url) => /\/people\/\d+/u.test(apiPathOf(url)))).toStrictEqual([]);
	});

	it("says a category of a person who did nothing has nothing, rather than loading", async () => {
		renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&detail=person:carol&detail=activity:reviews",
		);

		const heading = await screen.findByRole("heading", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		const level = heading.closest<HTMLElement>('[role="dialog"]');
		assert(level);
		await within(level).findByText("No activity in this period");
	});

	it("lets an admin treat a person as automation, and nobody else", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		serveClassification();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=timeline&detail=person:bob",
		);

		const action = await screen.findByRole(
			"button",
			{ name: "Treat as automation" },
			ROUTE_RENDER_WAIT,
		);
		const readsBefore = readsOf("/activity/people").length;
		const everyonesWork = () =>
			readsOf("/activity/work").filter(({ search }) => search === "?range=90d&size=30");
		await waitFor(() => expect(everyonesWork()).toHaveLength(1));
		await user.click(action);

		await waitFor(() =>
			expect(automation.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
				"/workspaces/acme/activity/people/8/automation?treatAsAutomation=true",
			]),
		);
		// An automation alone moves no work, so its work leaves the list.
		await waitFor(() => expect(everyonesWork()).toHaveLength(2));
		// The people are read again, so the account moves between the lists at once.
		await waitFor(() => expect(readsOf("/activity/people").length).toBeGreaterThan(readsBefore));
		await screen.findByText("Bob is treated as automation");
		screen.getByText("In workspace acme.");
		// The account stays open, with the way back.
		await user.click(
			await screen.findByRole("button", { name: "Count as a person" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("Bob counts as a person");
		await screen.findByRole("button", { name: "Treat as automation" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.search.detail).toBe("person:bob");
		expect(automation.map((url) => url.search)).toStrictEqual([
			"?treatAsAutomation=true",
			"?treatAsAutomation=false",
		]);
	});

	it("says a failed classification for its own account and workspace, and leaves the other workspace alone", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		serveClassification();
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme"), workspaceListItem("beta", { id: 2 })]),
			),
			http.get("*/workspaces/beta", () =>
				HttpResponse.json({
					...workspaceListItem("beta", { id: 2 }),
					hasScmIdentity: true,
					ownActivitySources: [],
				}),
			),
			http.patch(
				"*/workspaces/acme/activity/people/8/automation",
				async ({ request }) => {
					automation.push(new URL(request.url));
					return response.promise;
				},
				{ once: true },
			),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&detail=person:bob",
		);
		try {
			await user.click(
				await screen.findByRole("button", { name: "Treat as automation" }, ROUTE_RENDER_WAIT),
			);
			await screen.findByRole("button", { name: "Saving…" });
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug: "beta" },
					search: { view: "workspace", detail: ["person:bob"] },
				});
			});
			// Beta's Bob has the same account id, and acme's change does not hold his action.
			const level = await screen.findByRole("dialog", { name: /\bBob\b/u }, ROUTE_RENDER_WAIT);
			const betaAction = await within(level).findByRole("button", { name: "Treat as automation" });
			expect(betaAction.getAttribute("aria-disabled")).not.toBe("true");

			await act(async () => {
				response.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
			});
			await screen.findByText("We could not change how Bob counts");
			screen.getByText(/In workspace acme\.$/u);
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(screen.queryByText(/is treated as automation/u)).toBeNull();
			expect(router.state.location.pathname).toBe("/w/beta/work");
			expect(router.state.location.search.detail).toBe("person:bob");
			within(screen.getByRole("dialog", { name: /\bBob\b/u })).getByRole("button", {
				name: "Treat as automation",
			});
			expect(automation.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
				"/workspaces/acme/activity/people/8/automation?treatAsAutomation=true",
			]);
		} finally {
			response.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
		}
	});

	it("keeps an account busy while its own change is out, after another account's change finished", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		const automated = serveClassification();
		server.use(
			http.patch(
				"*/workspaces/acme/activity/people/8/automation",
				async ({ request }) => {
					automation.push(new URL(request.url));
					return response.promise;
				},
				{ once: true },
			),
		);
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);
		try {
			await user.click(
				await screen.findByRole("button", { name: "Treat as automation" }, ROUTE_RENDER_WAIT),
			);
			await screen.findByRole("button", { name: "Saving…" });
			await user.keyboard("{Escape}");
			await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
			await user.click(
				within(screen.getByRole("table", { name: "People" })).getByRole("link", {
					name: /\bAda\b/u,
				}),
			);
			const ada = await screen.findByRole("dialog", { name: /\bAda\b/u }, ROUTE_RENDER_WAIT);
			// Another account can be classified while Bob's change is out, and finishes first.
			await user.click(await within(ada).findByRole("button", { name: "Treat as automation" }));
			await screen.findByText("Ada is treated as automation");

			await user.keyboard("{Escape}");
			await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
			await user.click(
				within(screen.getByRole("table", { name: "People" })).getByRole("link", {
					name: /\bBob\b/u,
				}),
			);
			const bob = await screen.findByRole("dialog", { name: /\bBob\b/u }, ROUTE_RENDER_WAIT);
			expect(
				within(bob).getByRole("button", { name: "Saving…" }).getAttribute("aria-disabled"),
			).toBe("true");

			automated.add("acme/8");
			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
			});
			await screen.findByText("Bob is treated as automation");
			await within(bob).findByRole("button", { name: "Count as a person" });
			expect(automation.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
				"/workspaces/acme/activity/people/8/automation?treatAsAutomation=true",
				"/workspaces/acme/activity/people/7/automation?treatAsAutomation=true",
			]);
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("refreshes the submitted workspace after an automation reply arrives in another workspace", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		let acmePeople: Wire<ActivityPeople> = people;
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme"), workspaceListItem("beta", { id: 2 })]),
			),
			http.get("*/workspaces/beta", () =>
				HttpResponse.json({
					...workspaceListItem("beta", { id: 2 }),
					hasScmIdentity: true,
					ownActivitySources: [],
				}),
			),
			http.get("*/workspaces/acme/activity/people", ({ request }) => {
				record(request);
				return HttpResponse.json(acmePeople);
			}),
			http.get("*/workspaces/beta/activity/people", ({ request }) => {
				record(request);
				return HttpResponse.json(people);
			}),
			http.patch("*/workspaces/acme/activity/people/8/automation", async ({ request }) => {
				automation.push(new URL(request.url));
				return response.promise;
			}),
		);
		const client = testQueryClient();
		client.setDefaultOptions({
			...client.getDefaultOptions(),
			queries: { ...client.getDefaultOptions().queries, staleTime: QUERY_STALE_TIME_MS },
		});
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
			client,
		);
		const acmeKey = getActivityPeopleQueryKey({
			path: { workspaceSlug: "acme" },
			query: { range: "90d" },
		});
		try {
			await user.click(
				await screen.findByRole("button", { name: "Treat as automation" }, ROUTE_RENDER_WAIT),
			);
			await waitFor(() =>
				expect(automation.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
					"/workspaces/acme/activity/people/8/automation?treatAsAutomation=true",
				]),
			);
			await user.keyboard("{Escape}");
			await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
			await switchWorkspace(user, "acme", "beta");
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/beta/work"));
			await showAllPeople(router);
			await user.click(
				within(await screen.findByRole("table", { name: "People" })).getByRole("link", {
					name: /\bAda\b/u,
				}),
			);
			await screen.findByRole("dialog", { name: /\bAda\b/u }, ROUTE_RENDER_WAIT);
			const bob = people.people.find(({ person }) => person.id === 8);
			assert(bob);
			acmePeople = {
				...people,
				people: people.people.filter(({ person }) => person.id !== 8),
				automation: [{ ...bob, kind: "AUTOMATION" }],
			};
			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
			});
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(router.state.location.pathname).toBe("/w/beta/work");
			expect(router.state.location.search.detail).toBe("person:ada-lrz");
			const ownership = JSON.stringify({
				acmeInvalidatedBeforeReturn: queryClient.getQueryState(acmeKey)?.isInvalidated,
				peopleReads: readsOf("/activity/people").map((url) => apiPathOf(url)),
				productionStaleTime: QUERY_STALE_TIME_MS,
			});
			await user.keyboard("{Escape}");
			await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
			await switchWorkspace(user, "beta", "acme");
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/work"));
			await showAllPeople(router);
			await waitFor(() => expect(queryClient.getQueryState(acmeKey)?.fetchStatus).toBe("idle"));
			await waitFor(() => expect(screen.queryByText("Automation · 1"), ownership).not.toBeNull());
			expect(
				within(screen.getByRole("table", { name: "People" })).queryByRole("link", {
					name: /\bBob\b/u,
				}),
			).toBeNull();
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("lets an admin hide a person from the activity pages, and take it back", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);

		// A scope that is no longer on screen cannot refresh when the person is hidden.
		const otherRange = getActivityPeopleQueryKey({
			path: { workspaceSlug: "acme" },
			query: { range: "30d", team: "map" },
		});
		queryClient.setQueryData(otherRange, people);
		await user.click(
			await screen.findByRole("button", { name: "Hide from activity" }, ROUTE_RENDER_WAIT),
		);
		const confirm = await screen.findByRole("alertdialog");
		expect(visibility).toStrictEqual([]);
		await user.click(within(confirm).getByRole("button", { name: "Hide" }));

		await waitFor(() =>
			expect(visibility.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
				"/workspaces/acme/activity/people/8/public-visibility?hidden=true",
			]),
		);
		// The person has left the list, so the level over it closes.
		await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
		await screen.findByText("Bob is hidden from activity");
		expect(queryClient.getQueryData(otherRange)).toBeUndefined();
		screen.getByText("In workspace acme.");
		await user.click(await screen.findByRole("button", { name: "Undo" }));
		await waitFor(() =>
			expect(visibility.map((url) => url.search)).toStrictEqual(["?hidden=true", "?hidden=false"]),
		);
		await screen.findByText("Bob is shown in activity again");
	});

	it("gives focus to the heading once the hidden person's row has left the list", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people", ({ request }) => {
				record(request);
				return HttpResponse.json(peopleAroundBob(visibility.length > 0));
			}),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
		const table = await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await user.click(await within(table).findByRole("link", { name: /\bBob\b/u }));
		await confirmHide(user);

		await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Work", level: 1 })),
		);
		within(screen.getByRole("table", { name: "People" })).getByRole("link", { name: /\bAda\b/u });
		expect(screen.queryByRole("link", { name: /\bBob\b/u })).toBeNull();
	});

	/** Opens Bob from his row, hides him, and closes his level before the server answers. */
	async function closeDuringHide(served = peopleAroundBob) {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred();
		let hidden = false;
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people", () =>
				HttpResponse.json(served(hidden)),
			),
			http.patch("*/workspaces/acme/activity/people/8/public-visibility", async () => {
				await response.promise;
				hidden = true;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people");
		const table = within(await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT));
		const bob = await table.findByRole("link", { name: /\bBob\b/u });
		await user.click(bob);
		await confirmHide(user);
		await user.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await waitFor(() => expect(document.activeElement).toBe(bob));
		const finish = async () => {
			await act(async () => response.resolve());
			await waitFor(() => expect(table.queryByRole("link", { name: /\bBob\b/u })).toBeNull());
		};
		return { table, finish };
	}

	it("gives focus to the heading when the hidden person's row leaves after their level closed", async () => {
		const { finish } = await closeDuringHide();
		await finish();
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Work", level: 1 })),
		);
	});

	it("keeps focus on the next person's link when the list reloads without the hidden person", async () => {
		const { table, finish } = await closeDuringHide();
		const cem = table.getByRole("link", { name: /\bCem\b/u });
		act(() => cem.focus());
		await finish();
		expect(table.getByRole("link", { name: /\bCem\b/u })).toBe(cem);
		expect(document.activeElement).toBe(cem);
	});

	it("keeps focus on another person's link when the hidden person was the first contributor", async () => {
		const { table, finish } = await closeDuringHide(peopleAroundNewBob);
		table.getByRole("img", { name: "First contribution in this period" });
		const cem = table.getByRole("link", { name: /\bCem\b/u });
		act(() => cem.focus());
		await finish();
		expect(table.queryByRole("img", { name: "First contribution in this period" })).toBeNull();
		expect(table.getByRole("link", { name: /\bCem\b/u })).toBe(cem);
		expect(document.activeElement).toBe(cem);
	});

	async function startHeldUndo() {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		server.use(
			http.patch("*/workspaces/acme/activity/people/8/public-visibility", async ({ request }) => {
				visibility.push(new URL(request.url));
				if (visibility.length === 2) {
					return response.promise;
				}
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people&detail=person:bob");
		await confirmHide(user);

		const messages = within(await screen.findByRole("region", { name: "Notifications" }));
		const hidden = messages.getByRole("listitem", { name: "Bob is hidden from activity" });
		const undo = within(hidden).getByRole("button", { name: "Undo" });
		return { user, response, messages, hidden, undo };
	}

	it("holds Undo until the server restores visibility", async () => {
		const { user, response, messages, hidden, undo } = await startHeldUndo();
		try {
			await user.click(undo);
			await waitFor(() =>
				expect(visibility.map((url) => url.search)).toStrictEqual([
					"?hidden=true",
					"?hidden=false",
				]),
			);
			expect(within(hidden).getByRole("button", { name: "Undoing…" })).toBe(undo);
			expect(undo.getAttribute("aria-busy")).toBe("true");
			await user.click(undo);
			expect(messages.queryByText("Bob is shown in activity again")).toBeNull();

			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
			});

			await messages.findByText("Bob is shown in activity again");
			await waitFor(() => expect(hidden.isConnected).toBe(false));
			expect(visibility.map((url) => url.search)).toStrictEqual(["?hidden=true", "?hidden=false"]);
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("keeps the failed Undo in place and lets the reader retry it", async () => {
		const { user, response, messages, hidden, undo } = await startHeldUndo();
		try {
			await user.click(undo);
			expect(within(hidden).getByRole("button", { name: "Undoing…" })).toBe(undo);
			await act(async () => {
				response.resolve(
					HttpResponse.json(
						{ status: 503, detail: "The workspace is unavailable." },
						{ status: 503 },
					),
				);
			});

			const failure = await messages.findByRole("listitem", {
				name: "We could not show Bob in activity again",
			});
			expect(failure).toBe(hidden);
			within(failure).getByText("The workspace is unavailable. In workspace acme.");
			const retry = await within(failure).findByRole("button", { name: "Retry" });
			expect(retry).toBe(undo);
			await user.click(retry);

			await messages.findByText("Bob is shown in activity again");
			await waitFor(() => expect(hidden.isConnected).toBe(false));
			expect(visibility.map((url) => url.search)).toStrictEqual([
				"?hidden=true",
				"?hidden=false",
				"?hidden=false",
			]);
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("reports a failed restore after the reader closes its pending Undo", async () => {
		const { user, response, hidden, undo } = await startHeldUndo();
		try {
			await user.click(undo);
			expect(within(hidden).getByRole("button", { name: "Undoing…" })).toBe(undo);
			await user.click(within(hidden).getByRole("button", { name: "Close message" }));
			await waitFor(() => expect(hidden.isConnected).toBe(false));

			await act(async () => {
				response.resolve(
					HttpResponse.json(
						{ status: 503, detail: "The workspace is unavailable." },
						{ status: 503 },
					),
				);
			});

			const messages = within(await screen.findByRole("region", { name: "Notifications" }));
			const failure = await messages.findByRole("listitem", {
				name: "We could not show Bob in activity again",
			});
			within(failure).getByText("The workspace is unavailable. In workspace acme.");
			expect(visibility.map((url) => url.search)).toStrictEqual(["?hidden=true", "?hidden=false"]);
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("keeps another person's drawer open when an earlier hide finishes", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		let visiblePeople = people;
		server.use(
			http.get("*/workspaces/acme/activity/people", () => HttpResponse.json(visiblePeople)),
			// The hide is held; its Undo shows Bob on the server again.
			http.patch(
				"*/workspaces/acme/activity/people/8/public-visibility",
				async ({ request }) => {
					visibility.push(new URL(request.url));
					return response.promise;
				},
				{ once: true },
			),
			http.patch("*/workspaces/acme/activity/people/8/public-visibility", ({ request }) => {
				visibility.push(new URL(request.url));
				visiblePeople = people;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);
		try {
			await user.click(
				await screen.findByRole("button", { name: "Hide from activity" }, ROUTE_RENDER_WAIT),
			);
			await user.click(
				within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Hide" }),
			);
			await waitFor(() =>
				expect(visibility.map((url) => url.search)).toStrictEqual(["?hidden=true"]),
			);
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
			await user.keyboard("{Escape}");
			await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
			await user.click(
				within(screen.getByRole("table", { name: "People" })).getByRole("link", {
					name: /\bAda\b/u,
				}),
			);
			await screen.findByRole("dialog", { name: /\bAda\b/u }, ROUTE_RENDER_WAIT);
			expect(router.state.location.search.detail).toBe("person:ada-lrz");
			visiblePeople = { ...people, people: people.people.filter(({ person }) => person.id !== 8) };
			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
			});
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(router.state.location.search.detail).toBe("person:ada-lrz");
			screen.getByRole("dialog", { name: /\bAda\b/u });
			await screen.findByText("Bob is hidden from activity");
			await user.click(screen.getByRole("button", { name: "Undo" }));
			await waitFor(() =>
				expect(visibility.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
					"/workspaces/acme/activity/people/8/public-visibility?hidden=true",
					"/workspaces/acme/activity/people/8/public-visibility?hidden=false",
				]),
			);
			expect(router.state.location.search.detail).toBe("person:ada-lrz");
			await screen.findByText("Bob is shown in activity again");
			// Bob is listed again once Ada's level is closed.
			await user.keyboard("{Escape}");
			await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
			await within(screen.getByRole("table", { name: "People" })).findByRole("link", {
				name: /\bBob\b/u,
			});
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("says a failed hide was for its own person, and leaves the one opened since alone", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		server.use(
			http.patch("*/workspaces/acme/activity/people/8/public-visibility", async ({ request }) => {
				visibility.push(new URL(request.url));
				return response.promise;
			}),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);
		try {
			await confirmHide(user);
			await openAdaInstead(user, router);
			await act(async () => {
				response.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
			});
			await screen.findByText("We could not hide Bob from activity");
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(screen.queryByText("Bob is hidden from activity")).toBeNull();
			expect(router.state.location.search.detail).toBe("person:ada-lrz");
			screen.getByRole("dialog", { name: /\bAda\b/u });
			expect(visibility.map((url) => url.search)).toStrictEqual(["?hidden=true"]);
		} finally {
			response.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
		}
	});

	it("leaves the same person open in another workspace when a hide in the first finishes", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme"), workspaceListItem("beta", { id: 2 })]),
			),
			http.get("*/workspaces/beta", () =>
				HttpResponse.json({
					...workspaceListItem("beta", { id: 2 }),
					hasScmIdentity: true,
					ownActivitySources: [],
				}),
			),
			http.patch(
				"*/workspaces/acme/activity/people/8/public-visibility",
				async ({ request }) => {
					visibility.push(new URL(request.url));
					return response.promise;
				},
				{ once: true },
			),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);
		try {
			await confirmHide(user);
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug: "beta" },
					search: { view: "workspace", detail: ["person:bob"] },
				});
			});
			const level = await screen.findByRole("dialog", { name: /\bBob\b/u }, ROUTE_RENDER_WAIT);
			// Beta's own Bob can be hidden while acme's request is out.
			const betaHide = await within(level).findByRole("button", { name: "Hide from activity" });
			expect(betaHide.getAttribute("aria-disabled")).not.toBe("true");

			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
			});
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			await screen.findByText("Bob is hidden from activity");
			screen.getByText("In workspace acme.");
			expect(router.state.location.pathname).toBe("/w/beta/work");
			expect(router.state.location.search.detail).toBe("person:bob");
			await user.click(screen.getByRole("button", { name: "Undo" }));
			await waitFor(() =>
				expect(visibility.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
					"/workspaces/acme/activity/people/8/public-visibility?hidden=true",
					"/workspaces/acme/activity/people/8/public-visibility?hidden=false",
				]),
			);
			expect(router.state.location.search.detail).toBe("person:bob");
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("preserves the destination person while a workspace navigation is waiting for membership", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		const membership = deferred<Response>();
		let membershipRequested = false;
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme"), workspaceListItem("beta", { id: 2 })]),
			),
			http.get("*/workspaces/beta", () =>
				HttpResponse.json({
					...workspaceListItem("beta", { id: 2 }),
					hasScmIdentity: true,
					ownActivitySources: [],
				}),
			),
			http.get("*/workspaces/beta/members/me", async () => {
				membershipRequested = true;
				return membership.promise;
			}),
			http.patch("*/workspaces/acme/activity/people/8/public-visibility", async ({ request }) => {
				visibility.push(new URL(request.url));
				return response.promise;
			}),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);
		let navigation: ReturnType<typeof router.navigate> | undefined;
		try {
			await confirmHide(user);
			await act(async () => {
				navigation = router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug: "beta" },
					search: { view: "workspace", detail: ["person:bob"] },
				});
			});
			await waitFor(() => expect(membershipRequested).toBe(true));
			expect(router.state.location.pathname).toBe("/w/beta/work");
			expect(router.state.location.search.detail).toBe("person:bob");
			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
			});
			await screen.findByText("Bob is hidden from activity");
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(router.state.location.pathname).toBe("/w/beta/work");
			expect(router.state.location.search.detail).toBe("person:bob");
			await act(async () => {
				membership.resolve(
					HttpResponse.json(
						ownMembership("ADMIN", {
							account: {
								id: "7",
								status: "ACTIVE",
								displayName: "Ada",
								identities: [
									{
										reference: exampleWireReference({
											provider: "GITLAB",
											kind: "identity",
											id: "ada-lrz",
											nativeLabel: "ada-lrz",
											title: "Ada",
										}),
									},
								],
							},
						}),
					),
				);
				await navigation;
			});
			await screen.findByRole("dialog", { name: /\bBob\b/u }, ROUTE_RENDER_WAIT);
			expect(router.state.location.search.detail).toBe("person:bob");
		} finally {
			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
				membership.resolve(
					HttpResponse.json(
						ownMembership("ADMIN", {
							account: {
								id: "7",
								status: "ACTIVE",
								displayName: "Ada",
								identities: [
									{
										reference: exampleWireReference({
											provider: "GITLAB",
											kind: "identity",
											id: "ada-lrz",
											nativeLabel: "ada-lrz",
											title: "Ada",
										}),
									},
								],
							},
						}),
					),
				);
				await navigation;
			});
		}
	});

	it("decides whom a hide closes only once the people are read again", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const reread = deferred<Response>();
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);
		await screen.findByRole("button", { name: "Hide from activity" }, ROUTE_RENDER_WAIT);
		// The hide answers at once; the reads after it are held while the admin moves to Ada.
		server.use(http.get("*/workspaces/acme/activity/people", async () => reread.promise));
		try {
			await confirmHide(user);
			await waitFor(() =>
				expect(visibility.map((url) => url.search)).toStrictEqual(["?hidden=true"]),
			);
			await waitFor(() => expect(screen.queryByRole("link", { name: /\bAda\b/u })).toBeNull());
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug: "acme" },
					search: { view: "workspace", list: "people", detail: ["person:ada-lrz"] },
				});
			});
			expect(router.state.location.search.detail).toBe("person:ada-lrz");
			await act(async () => {
				reread.resolve(HttpResponse.json(people));
			});
			await screen.findByText("Bob is hidden from activity");
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(router.state.location.search.detail).toBe("person:ada-lrz");
			await screen.findByRole("dialog", { name: /\bAda\b/u }, ROUTE_RENDER_WAIT);
		} finally {
			reread.resolve(HttpResponse.json(people));
		}
	});

	it("closes a category opened over the hidden person together with the person", async () => {
		role = "ADMIN";
		const user = userEvent.setup();
		const response = deferred<Response>();
		server.use(
			http.patch("*/workspaces/acme/activity/people/8/public-visibility", async ({ request }) => {
				visibility.push(new URL(request.url));
				return response.promise;
			}),
		);
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&list=people&detail=person:bob",
		);
		try {
			await confirmHide(user);
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug: "acme" },
					search: { view: "workspace", detail: ["person:bob", "activity:reviews"] },
				});
			});
			await screen.findByRole("dialog", { name: "Reviews" }, ROUTE_RENDER_WAIT);
			await act(async () => {
				response.resolve(new HttpResponse(null, { status: 204 }));
			});
			await waitFor(() => expect(router.state.location.search.detail).toBeUndefined());
		} finally {
			response.resolve(new HttpResponse(null, { status: 204 }));
		}
	});

	it("leaves a member to be hidden under Members, not from their activity page", async () => {
		role = "ADMIN";
		server.use(
			http.get("*/workspaces/:workspaceSlug/users", () =>
				HttpResponse.json([{ id: 8, login: "bob", name: "Bob", teams: [], url: "" }]),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people&detail=person:bob");

		const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		await within(level).findByRole("button", { name: "Treat as automation" });
		expect(within(level).queryByRole("heading", { name: "Needs your attention" })).toBeNull();
		expect(within(level).queryByRole("button", { name: "Hide from activity" })).toBeNull();
	});

	it("offers a member no way to hide a person", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=people&detail=person:bob");

		const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		await within(level).findByRole("heading", { name: /\bBob\b/u });
		expect(within(level).queryByRole("button", { name: "Hide from activity" })).toBeNull();
	});

	it("lets an admin count an account treated as automation as a person again", async () => {
		role = "ADMIN";
		const [bob, ada] = people.people;
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people", () =>
				HttpResponse.json({
					...people,
					people: [ada],
					automation: [{ ...bob, kind: "AUTOMATION" }],
				}),
			),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline&detail=person:bob");

		await user.click(
			await screen.findByRole("button", { name: "Count as a person" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() =>
			expect(automation.map((url) => `${apiPathOf(url)}${url.search}`)).toStrictEqual([
				"/workspaces/acme/activity/people/8/automation?treatAsAutomation=false",
			]),
		);
	});

	it("offers no action for a provider's bot account", async () => {
		role = "ADMIN";
		const [bob, ada] = people.people;
		server.use(
			http.get("*/workspaces/:workspaceSlug/activity/people", () =>
				HttpResponse.json({ ...people, people: [ada], automation: [{ ...bob, kind: "BOT" }] }),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline&detail=person:bob");

		const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		await within(level).findByRole("heading", { name: /\bBob\b/u });
		expect(within(level).queryByRole("button", { name: /automation|as a person/u })).toBeNull();
	});

	it("offers a member no automation action", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline&detail=person:bob");

		const level = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		await within(level).findByRole("heading", { name: /\bBob\b/u });
		expect(within(level).queryByRole("button", { name: "Treat as automation" })).toBeNull();
	});

	it("shows an address from before 1.0 as not found instead of sending it on", async () => {
		const { router } = renderRouteAtWithRouter("/w/acme/user/bob");

		await screen.findByText(/^It may have been deleted or moved/u, undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/acme/user/bob");
	});

	it("keeps a reader's review out of another person's history", async () => {
		const item = workItem(101);
		server.use(
			http.get("*/workspaces/acme/activity/people/8/work", () =>
				HttpResponse.json({
					content: [
						{
							...item,
							outcome: {
								reviewId: "review",
								recordedAt: item.lastOccurredAt,
								counts: { NOT_MET: 2 },
								resultIds: ["a", "b"],
							},
						},
					],
				}),
			),
		);
		const { queryClient } = renderRouteAtWithRouter(TIMELINES[1][1]);
		const dialog = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		await within(dialog).findByText("Pull request 101", undefined, ROUTE_RENDER_WAIT);
		const cached = queryClient.getQueryData(TIMELINES[1][3]());
		expect(cached).toMatchObject({ pages: [{ content: [{ id: "work:101" }] }] });
		expect(cached).not.toMatchObject({
			pages: [{ content: [{ outcome: { reviewId: "review" } }] }],
		});
	});

	describe.each(TIMELINES)("%s", (_timeline, address, path, queryKeyOf, regionOf) => {
		async function openWithAnswers(answers: readonly WorkAnswer[]) {
			const served: number[] = [];
			server.use(...workAnswers(path, served, answers));
			const { queryClient } = renderRouteAtWithRouter(address);
			const region = await regionOf();
			await within(region).findByText("Pull request 101", undefined, ROUTE_RENDER_WAIT);
			const refresh = async () => {
				await act(async () => {
					await queryClient.invalidateQueries({ queryKey: queryKeyOf(), exact: true });
				});
			};
			return { served, region, refresh, stateOf: () => queryClient.getQueryState(queryKeyOf()) };
		}

		it("keeps refused work hidden through a later failure, until an authorized read", async () => {
			const { served, region, refresh } = await openWithAnswers([
				earlierWork,
				{ status: 403 },
				{ status: 503 },
				laterWork,
			]);
			const refusal = /Ask a workspace admin or instance admin for access/u;
			expect(served).toStrictEqual([200]);

			await refresh();
			expect(served).toStrictEqual([200, 403]);
			await within(region).findByText(refusal);
			expect(within(region).queryByText("Pull request 101")).toBeNull();

			await refresh();
			expect(served).toStrictEqual([200, 403, 503]);
			// The query settles before its observers hear of it, so the screen has caught up once the
			// refusal it was showing is gone.
			await waitFor(() => expect(within(region).queryByText(refusal)).toBeNull());
			expect(within(region).queryByText("Pull request 101")).toBeNull();
			expect(within(region).queryByRole("button", { name: /Copy as text/u })).toBeNull();

			await refresh();
			expect(served).toStrictEqual([200, 403, 503, 200]);
			await within(region).findByText("Pull request 202");
			expect(within(region).queryByText("Pull request 101")).toBeNull();
		});

		it("keeps its work through a failed refresh and retries the visible warning", async () => {
			const user = userEvent.setup();
			const { served, region, refresh, stateOf } = await openWithAnswers([
				earlierWork,
				{ status: 503 },
				laterWork,
			]);
			expect(served).toStrictEqual([200]);

			await refresh();
			expect(served).toStrictEqual([200, 503]);
			expect(stateOf()?.status).toBe("error");
			expect(within(region).queryByText("Pull request 101")).not.toBeNull();
			expect(within(region).queryByRole("button", { name: /Copy as text/u })).not.toBeNull();

			await within(region).findByText("We could not refresh activity");
			await user.click(within(region).getByRole("button", { name: "Retry" }));
			expect(served).toStrictEqual([200, 503, 200]);
			await within(region).findByText("Pull request 202");
			expect(within(region).queryByText("Pull request 101")).toBeNull();
		});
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

function serveAmbiguousPerson(reason: string) {
	const [bob] = people.people;
	assert(bob);
	servePeople([
		{
			...people,
			people:
				reason === "unavailable"
					? [{ ...bob, person: { ...bob.person, reference: { availability: "UNAVAILABLE" } } }]
					: [
							bob,
							{
								...bob,
								person: {
									id: 99,
									login: "bob",
									reference: exampleWireReference({
										provider: "GITLAB",
										kind: "person",
										id: "99",
										title: "Robert",
									}),
								},
							},
						],
		},
	]);
}
