import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, assert, beforeEach, describe, expect, it, vi } from "vitest";

import {
	getActivityFacetsQueryKey,
	getActivityPeopleQueryKey,
	getActivityWorkInfiniteQueryKey,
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

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme/work?view=yours",
			"/w/acme/work?view=workspace",
			"/w/acme/practices?view=yours",
			"/w/acme/people/manage",
			"/w/acme/admin/settings",
			"/settings",
		),
	ROUTE_RENDER_WAIT.timeout,
);

// The end of a list asks for the next page as it scrolls into view, which jsdom cannot report.
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get("*/workspaces/:workspaceSlug/reviewed-work", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/:workspaceSlug/people/open-work", () => HttpResponse.json([])),
	);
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
	from: "2026-09-01T00:00:00Z",
	to: "2026-10-01T00:00:00Z",
	// The server lists people by id, not by name: a tie must still read in name order.
	people: ["bob", "ada-lrz"].map((login) => ({
		person: {
			id: login === "bob" ? 8 : 7,
			login,
			name: login === "bob" ? "Bob" : "Ada",
			avatarUrl: "",
			htmlUrl: "",
		},
		kind: "PERSON",
		counts: { ...counts, pullRequestsReviewed: login === "bob" ? 9 : 3 },
		weeks: [{ start: "2026-09-21T00:00:00Z", contributions: counts.contributions }],
	})),
	automation: [],
	coverage: { completeRepositories: 1, totalRepositories: 1 },
	highlights: { firstContributors: [] },
	repositories: [
		{ id: 1, key: "acme/api", name: "api" },
		{ id: 2, key: "acme/web", name: "web" },
	],
	teams: [
		{ id: 5, key: "core", name: "Core" },
		{ id: 8, key: "backend", name: "Backend", parentId: 5 },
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
	from: people.from,
	to: people.to,
	comparisonAvailable: true,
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
	reviewRequests: nothing,
	teamReviewRequests: nothing,
	pullRequests: nothing,
	issues: nothing,
} satisfies OpenWork;
const workPage = { content: [] } satisfies CursorPageDtoActivityWork;

function workItem(id: number): Wire<ActivityWork> {
	return {
		id: `work:${id}`,
		work: {
			id,
			type: "PULL_REQUEST",
			number: id,
			title: `Pull request ${id}`,
			state: "MERGED",
			isDraft: false,
			htmlUrl: `https://github.com/acme/app/pull/${id}`,
		},
		actions: [{ kind: "PULL_REQUEST_MERGED", count: 1 }],
		lastOccurredAt: "2026-09-27T09:00:00Z",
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
	identities: WorkspaceMembership["account"]["identities"] = [
		{ provider: "GITHUB", login: "ada-lrz", displayName: "Ada" },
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
		publicActivityAnswered: null,
		aiChoice: null,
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
			http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspaceListItem("acme"))),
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

	it("reads your Activity for the workspace identity", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=yours");

		await screen.findByRole("heading", { name: "Needs your attention" }, ROUTE_RENDER_WAIT);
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

		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await screen.findByText(/Sync in progress/u, undefined, ROUTE_RENDER_WAIT);
		screen.getByText("No project activity in this range");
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

		renderRouteAtWithRouter("/w/acme/work?view=yours");
		await userEvent
			.setup()
			.click(await screen.findByRole("button", { name: "Show earlier" }, ROUTE_RENDER_WAIT));
		await screen.findByText("Pull request 1", undefined, ROUTE_RENDER_WAIT);
		expect(progress).toStrictEqual([]);
		expect(screen.queryByText(/Sync in progress/u)).toBeNull();
	});

	it("pages your timeline by the server's cursor and asks the server for the period", async () => {
		server.use(pagedWork(record));
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=yours");

		await user.click(
			await screen.findByRole("button", { name: "Show earlier" }, ROUTE_RENDER_WAIT),
		);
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

	it("reads a custom range from local midnight of its first day to the night after its last", async () => {
		renderRouteAtWithRouter("/w/acme/work?view=yours&from=2026-03-01&to=2026-03-31");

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
			await screen.findByRole("button", { name: /custom range/u }, ROUTE_RENDER_WAIT),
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
			await screen.findByRole("button", { name: /custom range/u }, ROUTE_RENDER_WAIT),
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
		renderRouteAtWithRouter("/w/acme/work?view=yours&detail=activity:reviews");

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

	it("keeps the period while the available charts select the same clipped UTC week", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&range=30d");
		const charts = await screen.findByRole("group", { name: "Work by week" }, ROUTE_RENDER_WAIT);
		const reviews = within(charts).getByRole("group", { name: "Code reviews by week" });
		const [firstWeek] = within(reviews).getAllByRole("button");
		assert(firstWeek);
		await user.click(firstWeek);
		await waitFor(() => {
			expect(
				readsOf("/activity/me/work").map(({ searchParams }) => Object.fromEntries(searchParams)),
			).toStrictEqual(
				expect.arrayContaining([
					expect.objectContaining({
						range: "custom",
						from: "2026-09-01T00:00:00.000Z",
						to: "2026-09-07T00:00:00.000Z",
					}),
				]),
			);
		});
		expect(within(charts).getAllByRole("button", { pressed: true })).toHaveLength(3);
		expect(router.state.location.search).toMatchObject({ range: "30d", week: "2026-08-31" });
		await user.click(screen.getByRole("button", { name: "Clear week" }));
		expect(within(charts).queryByRole("button", { pressed: true })).toBeNull();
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
		renderRouteAtWithRouter("/w/acme/work?view=yours&range=30d");

		const open = await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/me/work/list")).toHaveLength(0);
		await user.click(open);
		await user.click(await screen.findByRole("button", { name: "Copy 4 items" }));

		await screen.findByText("Copied 4 items", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		const lists = readsOf("/activity/me/work/list");
		expect(lists.map((url) => url.searchParams.get("range"))).toStrictEqual(["30d"]);
		const copied = await navigator.clipboard.readText();
		expect(copied).toContain("History is incomplete for 1 of 3 repositories");
		expect(copied.split("\n").filter((line) => line.startsWith("- "))).toStrictEqual(
			[1, 2, 3, 4].map(
				(id) => `- [Pull request ${id}](https://github.com/acme/app/pull/${id}) · #${id} · merged`,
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
		renderRouteAtWithRouter("/w/acme/work?view=yours");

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
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours");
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
		await screen.findByText("Preparing text…");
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
		renderRouteAtWithRouter("/w/acme/work?view=yours");

		await user.click(
			await screen.findByRole("button", { name: "Copy as text" }, ROUTE_RENDER_WAIT),
		);
		const dialog = within(await screen.findByRole("dialog"));
		await dialog.findByText(/Choose a shorter period/u);
		expect(dialog.queryByRole("button", { name: /^Copy/u })).toBeNull();
	});

	it("tells a member with no connected account in the workspace how to connect one", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(adaMembership("MEMBER", [{ provider: "SLACK", displayName: "Ada" }])),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours");

		await screen.findByRole("heading", { name: "No connected account" }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: "Connect an account" }).getAttribute("href")).toBe(
			"/settings#connected-accounts",
		);
		expect(readsOf("/activity/me")).toStrictEqual([]);
	});

	it("reads nobody's activity when the membership cannot be read, and says so", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json({ status: 500 }, { status: 500 }),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=yours");

		await screen.findByText(
			"Couldn’t load your membership in this workspace",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(reads.filter((url) => apiPathOf(url).includes("/activity/"))).toStrictEqual([]);
	});

	it("opens one category level per owner, stopping at a second", async () => {
		renderRouteAtWithRouter(
			"/w/acme/work?view=yours&detail=activity:reviews&detail=activity:issues",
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
		renderRouteAtWithRouter("/w/acme/work?view=yours&detail=activity:bogus");

		await screen.findByRole("heading", { name: "Needs your attention" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	describe("Request review", () => {
		// The activity row's id is the provider work's; the review asks for the practice item, which
		// only the review context knows. Different on purpose, so a row id sent as the item fails.
		const ownPullRequest = {
			id: 27_001,
			type: "PULL_REQUEST",
			number: 27,
			title: "Pull request 27",
			state: "OPEN",
			isDraft: false,
			htmlUrl: "https://github.com/acme/app/pull/27",
			author: { id: 7, login: "ada-lrz", name: "Ada", avatarUrl: "", htmlUrl: "" },
		} satisfies Wire<WorkItem>;
		const assignedIssue = {
			id: 31_001,
			type: "ISSUE",
			number: 31,
			title: "Issue 31",
			state: "OPEN",
			isDraft: false,
			htmlUrl: "https://github.com/acme/app/issues/31",
			author: { id: 8, login: "bob", name: "Bob", avatarUrl: "", htmlUrl: "" },
		} satisfies Wire<WorkItem>;
		const someoneElsesPullRequest = {
			id: 45_001,
			type: "PULL_REQUEST",
			number: 45,
			title: "Pull request 45",
			state: "OPEN",
			isDraft: false,
			htmlUrl: "https://github.com/acme/app/pull/45",
			author: { id: 8, login: "bob", name: "Bob", avatarUrl: "", htmlUrl: "" },
		} satisfies Wire<WorkItem>;
		const ownOpenWork = {
			reviewRequests: { content: [someoneElsesPullRequest], hasMore: false },
			teamReviewRequests: nothing,
			pullRequests: { content: [ownPullRequest], hasMore: false },
			issues: { content: [assignedIssue], hasMore: false },
		} satisfies Wire<OpenWork>;
		const ITEM_OF_URL: Record<string, string> = {
			[ownPullRequest.htmlUrl]: "item-pull-request-27",
			[assignedIssue.htmlUrl]: "item-issue-31",
		};

		function reviewContext(url: string, requestAllowed = true): Wire<ReviewContext> {
			return {
				canInspectReviewDetails: true,
				item: {
					id: ITEM_OF_URL[url] ?? "item-unknown",
					kind: "PULL_REQUEST",
					label: "#27",
					container: "acme/app",
					provider: "GITHUB",
					url,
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
			const contexts: (string | null)[] = [];
			const asks: unknown[] = [];
			/** Every lookup and ask as `METHOD path`, in the order they reached the server. */
			const requests: string[] = [];
			server.use(
				http.get("*/workspaces/:workspaceSlug/activity/me/open-work", () =>
					HttpResponse.json(ownOpenWork),
				),
				http.get("*/workspaces/:workspaceSlug/practices/review-context", async ({ request }) => {
					const url = new URL(request.url).searchParams.get("url");
					requests.push(`GET ${apiPathOf(request.url)}`);
					contexts.push(url);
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
				reference: "#27",
				other: "#31",
				url: ownPullRequest.htmlUrl,
				itemId: "item-pull-request-27",
			},
			{
				work: "an issue assigned to you",
				reference: "#31",
				other: "#27",
				url: assignedIssue.htmlUrl,
				itemId: "item-issue-31",
			},
		])(
			"asks a review of $work for its practice item, keeping only that row busy until the review exists",
			async ({ reference, other, url, itemId }) => {
				const resolved = deferred();
				const asked = deferred();
				const { contexts, asks } = serveReviewRequests({
					heldContext: resolved.promise,
					heldAsk: asked.promise,
				});
				const user = userEvent.setup();
				renderRouteAtWithRouter("/w/acme/work?view=yours");
				await openWaitingWork(user);
				try {
					await user.click(
						await screen.findByRole(
							"button",
							{ name: `Request review: ${reference}` },
							ROUTE_RENDER_WAIT,
						),
					);

					// Busy while the work is looked up, and still while the review is asked for.
					await waitFor(() => expect(contexts).toStrictEqual([url]));
					expect(
						screen
							.getByRole("button", { name: `Requesting review…: ${reference}` })
							.getAttribute("aria-disabled"),
					).toBe("true");
					expect(
						screen.getByRole<HTMLButtonElement>("button", { name: `Request review: ${other}` })
							.disabled,
					).toBe(false);
					resolved.resolve();
					await waitFor(() => expect(asks).toStrictEqual([{ itemId }]));
					expect(
						screen
							.getByRole("button", { name: `Requesting review…: ${reference}` })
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
				}).toStrictEqual({ path: "/w/acme/practices", detail: ["review:review-77"] });
				// Accepted is not started: the new review's own level says whether it is queued or running.
				expect(note.textContent).not.toMatch(/started|running|queued/iu);
				expect(asks).toStrictEqual([{ itemId }]);
			},
		);

		it("follows the requested review to your practice profile, and Back returns without asking again", async () => {
			const { asks } = serveReviewRequests();
			const user = userEvent.setup();
			const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours");
			await openWaitingWork(user);

			await user.click(
				await screen.findByRole("button", { name: "Request review: #27" }, ROUTE_RENDER_WAIT),
			);
			const note = await screen.findByRole("note");
			await user.click(within(note).getByRole("link", { name: "View requested review" }));
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/practices"));
			expect(new URLSearchParams(router.state.location.searchStr).getAll("detail")).toStrictEqual([
				"review:review-77",
			]);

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
				number: 52,
				title: "Issue 52",
				state: "OPEN",
				isDraft: false,
				htmlUrl: "https://github.com/beta/web/issues/52",
				author: { id: 8, login: "bob", name: "Bob", avatarUrl: "", htmlUrl: "" },
			} satisfies Wire<WorkItem>;
			const betaContext = {
				canInspectReviewDetails: true,
				item: {
					id: "item-issue-52",
					kind: "ISSUE",
					label: "#52",
					container: "beta/web",
					provider: "GITHUB",
					url: betaIssue.htmlUrl,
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
				http.get("*/workspaces/beta", () => HttpResponse.json(workspaceListItem("beta"))),
				http.get("*/workspaces/beta/activity/me/open-work", () =>
					HttpResponse.json({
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
			const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours");
			await openWaitingWork(user);
			try {
				await user.click(
					await screen.findByRole("button", { name: "Request review: #27" }, ROUTE_RENDER_WAIT),
				);
				await waitFor(() =>
					expect(requests).toStrictEqual(["GET /workspaces/acme/practices/review-context"]),
				);

				// Acme's lookup is still out when the reader moves to beta's Activity.
				await act(async () => {
					await router.navigate({
						to: "/w/$workspaceSlug/work",
						params: { workspaceSlug: "beta" },
					});
				});
				const betaRow = await screen.findByRole<HTMLButtonElement>(
					"button",
					{ name: "Request review: #52" },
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
						.getByRole("button", { name: "Requesting review…: #52" })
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
					path: "/w/beta/practices",
					detail: ["review:review-88"],
					asks: [{ itemId: "item-pull-request-27" }],
					betaAsks: [{ itemId: "item-issue-52" }],
				});
			} finally {
				acmeLookup.resolve();
				betaAnswer.resolve();
			}
		});

		it("offers no review of someone else's pull request that asks for your review", async () => {
			serveReviewRequests();
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/work?view=yours");
			await openWaitingWork(user);

			await screen.findByRole("button", { name: "Request review: #27" }, ROUTE_RENDER_WAIT);
			screen.getByRole("link", { name: /^Pull request 45/u });
			expect(screen.queryByRole("button", { name: /^Request review: #45/u })).toBeNull();
		});

		it("says why a review was declined, and asks again on the next press", async () => {
			const { asks } = serveReviewRequests({
				answers: [
					{ status: "REFUSED", reason: "COOLDOWN_ACTIVE" },
					{ status: "SUBMITTED", reviewId: "review-78" },
				],
			});
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/work?view=yours");
			await openWaitingWork(user);

			await user.click(
				await screen.findByRole("button", { name: "Request review: #27" }, ROUTE_RENDER_WAIT),
			);
			await screen.findByText(ITEM_EVENT_REASON_SENTENCES.COOLDOWN_ACTIVE);
			expect(screen.queryByRole("note")).toBeNull();

			await user.click(screen.getByRole("button", { name: "Request review: #27" }));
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
			renderRouteAtWithRouter("/w/acme/work?view=yours");
			await openWaitingWork(user);

			await user.click(
				await screen.findByRole("button", { name: "Request review: #27" }, ROUTE_RENDER_WAIT),
			);
			await screen.findByText("Reviews are paused.");

			await user.click(screen.getByRole("button", { name: "Request review: #27" }));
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
				answer: "names no practice item",
				context: (url: string) => HttpResponse.json({ ...reviewContext(url), item: undefined }),
				shown: "You cannot request a review of this work.",
			},
		])(
			"asks for no review when the work's review context $answer, and says why",
			async ({ context, shown }) => {
				const { contexts, asks } = serveReviewRequests({ context });
				const user = userEvent.setup();
				renderRouteAtWithRouter("/w/acme/work?view=yours");
				await openWaitingWork(user);

				await user.click(
					await screen.findByRole("button", { name: "Request review: #27" }, ROUTE_RENDER_WAIT),
				);
				await screen.findByText(shown);
				await waitFor(() =>
					expect(
						screen.getByRole<HTMLButtonElement>("button", { name: "Request review: #27" }).disabled,
					).toBe(false),
				);
				expect({ contexts, asks, note: screen.queryByRole("note") }).toStrictEqual({
					contexts: [ownPullRequest.htmlUrl],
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
			renderRouteAtWithRouter("/w/acme/work?view=yours");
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
		.map((row) => within(row).getByRole("link").textContent);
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
] as const;

/** The team picker's options, read with the picker open and closed again after. */
async function teamOptions(user: ReturnType<typeof userEvent.setup>) {
	await user.click(screen.getByRole("combobox", { name: "Team" }));
	const options = await screen.findAllByRole("option");
	const names = options.map((option) => option.textContent);
	await user.keyboard("{Escape}");
	await waitFor(() => expect(screen.queryByRole("option")).toBeNull());
	return names;
}

describe("Workspace activity", () => {
	let reads: URL[] = [];
	let role: WorkspaceMembership["role"] = "MEMBER";
	const record = (request: Request) => {
		reads.push(new URL(request.url));
	};
	const readsOf = (path: string) => reads.filter((url) => apiPathOf(url).endsWith(path));
	beforeEach(() => {
		reads = [];
		role = "MEMBER";
		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, username: "ada" })),
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
			http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspaceListItem("acme"))),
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
			http.get("*/workspaces/:workspaceSlug/activity/summary", () =>
				HttpResponse.json({
					from: people.from,
					to: people.to,
					coverage: people.coverage,
					total: {
						pullRequestsOpened: 0,
						pullRequestsMerged: 0,
						pullRequestsReviewed: 0,
						issuesOpened: 0,
						comments: 0,
						breakdown: {
							pullRequestsClosed: 0,
							approvals: 0,
							changeRequests: 0,
							commentReviews: 0,
							discussionComments: 0,
							codeComments: 0,
							issuesClosed: 0,
						},
					},
					weeks: [],
				}),
			),
			http.get(
				"*/workspaces/:workspaceSlug/teams/:teamId",
				() => new HttpResponse(null, { status: 404 }),
			),
			http.get("*/workspaces/:workspaceSlug/activity/people/:userId", ({ request }) => {
				record(request);
				return HttpResponse.json(personDetail);
			}),
			http.get(/\/workspaces\/[^/]+\/activity\/(?:(?:people\/\d+|me)\/)?work/u, ({ request }) => {
				record(request);
				return HttpResponse.json(workPage);
			}),
		);
	});

	it("reads everyone in the last 90 days and keeps the defaults out of the address", async () => {
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(readsOf("/activity/people").length).toBeGreaterThan(0));
		const [first] = readsOf("/activity/people");
		expect(first?.search).toBe("?range=90d");
		// The newest work above the people is the first page of the timeline.
		await waitFor(() => expect(readsOf("/activity/work")).toHaveLength(1));
		expect(router.state.location.href).toBe("/w/acme/work?view=workspace");
	});

	it("opens the ordered events for the shared work in the current scope", async () => {
		const user = userEvent.setup();
		const participants = people.people.map(({ person }) => person);
		const [bob, ada] = participants;
		assert(bob);
		assert(ada);
		server.use(
			http.get("*/workspaces/acme/activity/work/21/events", ({ request }) => {
				record(request);
				return HttpResponse.json({
					content: [
						{
							id: "40000000-0000-4000-8000-000000000001",
							person: ada,
							kind: "PULL_REQUEST_OPENED",
							occurredAt: "2026-09-25T09:00:00Z",
						},
						{
							id: "40000000-0000-4000-8000-000000000002",
							person: bob,
							kind: "REVIEW_APPROVED",
							occurredAt: "2026-09-27T09:00:00Z",
						},
					],
				});
			}),
			http.get("*/workspaces/acme/activity/work", () =>
				HttpResponse.json({ content: [{ ...workItem(21), people: participants }] }),
			),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace&team=5&repo=acme%2Fapi");
		const heading = await screen.findByRole(
			"heading",
			{ name: "Latest activity" },
			ROUTE_RENDER_WAIT,
		);
		const section = heading.closest("section");
		assert(section);
		await user.click(await within(section).findByRole("button", { name: /^Events for .*#21$/u }));
		await within(section).findByText("Approved");
		const log = await within(section).findByRole("list", { name: /^Events for .*#21$/u });
		const [opened, approved] = within(log).getAllByRole("listitem");
		expect(opened?.textContent).toContain("Ada");
		expect(approved?.textContent).toContain("Bob");
		expect(
			readsOf("/activity/work/21/events").map(({ searchParams }) =>
				Object.fromEntries(searchParams),
			),
		).toStrictEqual([{ range: "90d", team: "5", repo: "acme/api" }]);
	});

	it("shows only the reader's reviews when the workspace has no code host", async () => {
		const seminar = workspaceListItem("acme", {
			providerType: undefined,
			displayName: "Thesis Seminar",
		});
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([seminar])),
			http.get("*/workspaces/acme/reviewed-work", ({ request }) => {
				record(request);
				return HttpResponse.json({
					content: [
						{
							reviewId: "10000000-0000-4000-8000-000000003001",
							itemId: "4001",
							item: { id: "4001", label: "Method: comparing two archives", kind: "docs.document" },
							status: "COMPLETE",
							createdAt: "2026-09-25T09:00:00Z",
							attempts: 1,
							feedback: [],
							results: [
								{ id: "20001", practice: "Explain why you chose the method", outcome: "MET" },
							],
						},
					],
				});
			}),
		);
		renderRouteAtWithRouter("/w/acme/work?view=workspace");
		await screen.findByRole("heading", { name: "Hephaestus reviews" }, ROUTE_RENDER_WAIT);
		const review = await screen.findByRole("link", { name: "Method: comparing two archives" });
		expect(review.getAttribute("href")).toContain("/w/acme/my-reviews?review=");
		expect(screen.queryByRole("tab", { name: "Workspace" })).toBeNull();
		expect(screen.getByRole("list", { name: "Practice outcomes" }).textContent).toContain("met");
		expect(readsOf("/reviewed-work")).toHaveLength(1);
		expect(screen.queryByRole("combobox", { name: "Repository" })).toBeNull();
		expect(screen.queryByRole("table", { name: "People" })).toBeNull();
		expect(readsOf("/activity/people")).toHaveLength(0);
		expect(readsOf("/activity/work")).toHaveLength(0);
	});

	it("refreshes the filtered people after hiding and showing a member in Manage people", async () => {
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
					identities: [{ provider: "GITHUB", login: "bob", displayName: "Bob" }],
				},
			});
		const beta = workspaceListItem("beta", { id: 2 });
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme"), beta])),
			http.get("*/workspaces/beta", () => HttpResponse.json(beta)),
			http.get("*/workspaces/acme/teams", () => HttpResponse.json([])),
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
			"/w/beta/work?view=workspace&team=core",
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		const openPeople = async (workspaceSlug: string) => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/work",
					params: { workspaceSlug },
					search: { view: "workspace", team: "core" },
				});
			});
		};
		const openMembers = async () => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/people/manage",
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
		expect(
			within(screen.getByRole("table", { name: "People" })).getByRole("link", { name: "Bob" }),
		).not.toBeNull();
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
		expect(
			within(screen.getByRole("table", { name: "People" })).getByRole("link", { name: "Bob" }),
		).not.toBeNull();

		const betaPeopleKey = getActivityPeopleQueryKey({
			path: { workspaceSlug: "beta" },
			query: { range: "90d", team: "core" },
		});
		expect(queryClient.getQueryState(betaPeopleKey)?.isInvalidated).toBe(false);
		await openPeople("beta");
		await screen.findByText("2 people", undefined, ROUTE_RENDER_WAIT);
		expect(readsOf("/beta/activity/people")).toHaveLength(1);
	});

	describe("People read recovery", () => {
		const recoveredPeople = {
			...people,
			people: people.people.slice(0, 1).map((entry) => ({
				...entry,
				person: { ...entry.person, id: 19, login: "grace", name: "Grace" },
			})),
		};
		const queryKey = getActivityPeopleQueryKey({
			path: { workspaceSlug: "acme" },
			query: { range: "90d" },
		});

		it("keeps the same workspace's people through a failed refresh and retries the warning", async () => {
			const user = userEvent.setup();
			const served = servePeople([people, { status: 503 }, recoveredPeople]);
			const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
			await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
			await act(async () => {
				await queryClient.invalidateQueries({ queryKey, exact: true });
			});

			const warning = await within(screen.getByRole("main")).findByRole("alert");
			expect(served.map(({ status }) => status)).toStrictEqual([200, 503]);
			expect(screen.queryByRole("table", { name: "People" })).not.toBeNull();
			expect(screen.queryByRole("link", { name: "Bob" })).not.toBeNull();
			await user.click(within(warning).getByRole("button", { name: "Retry" }));

			await screen.findByRole("link", { name: "Grace" });
			expect(served.map(({ status }) => status)).toStrictEqual([200, 503, 200]);
			expect(screen.queryByRole("link", { name: "Bob" })).toBeNull();
			expect(within(screen.getByRole("main")).queryByRole("alert")).toBeNull();
		});

		it("does not call a failed first People read empty and retries it", async () => {
			const user = userEvent.setup();
			const served = servePeople([{ status: 503 }, recoveredPeople]);
			renderRouteAtWithRouter("/w/acme/work?view=workspace");
			const warning = await within(
				await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT),
			).findByRole("alert", undefined, ROUTE_RENDER_WAIT);

			expect(screen.queryByRole("table", { name: "People" })).toBeNull();
			expect(screen.queryByText(/^No activity/u)).toBeNull();
			await user.click(within(warning).getByRole("button", { name: "Retry" }));
			await screen.findByRole("link", { name: "Grace" });
			expect(served.map(({ status }) => status)).toStrictEqual([503, 200]);
		});

		it("keeps refused people hidden through a later outage until an authorized read", async () => {
			const served = servePeople([people, { status: 403 }, { status: 503 }, recoveredPeople]);
			const { queryClient } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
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
			expect(screen.queryByRole("link", { name: "Bob" })).toBeNull();
			await refresh();

			await screen.findByRole("link", { name: "Grace" });
			expect(served.map(({ status }) => status)).toStrictEqual([200, 403, 503, 200]);
			expect(screen.queryByRole("link", { name: "Bob" })).toBeNull();
		});

		it("shows none of the previous workspace's people when the next workspace read fails", async () => {
			const user = userEvent.setup();
			const served = servePeople([people, { status: 503 }, recoveredPeople]);
			server.use(
				http.get("*/workspaces", () =>
					HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
				),
				http.get("*/workspaces/other", () => HttpResponse.json(workspaceListItem("other"))),
			);
			const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
			await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
			await router.navigate({
				to: "/w/$workspaceSlug/work",
				params: { workspaceSlug: "other" },
				search: { view: "workspace" },
			});
			const warning = await within(screen.getByRole("main")).findByRole("alert");

			expect(screen.queryByRole("table", { name: "People" })).toBeNull();
			expect(screen.queryByRole("link", { name: "Bob" })).toBeNull();
			await user.click(within(warning).getByRole("button", { name: "Retry" }));
			await screen.findByRole("link", { name: "Grace" });
			expect(served).toStrictEqual([
				{ path: "/workspaces/acme/activity/people", status: 200 },
				{ path: "/workspaces/other/activity/people", status: 503 },
				{ path: "/workspaces/other/activity/people", status: 200 },
			]);
		});
	});

	it("opens the timeline independently and retains the scope and sort when switching views", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&range=30d&team=core&repo=acme/api&sort=name&dir=desc",
		);
		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("tab", { name: "Timeline" }));
		await screen.findByRole("heading", { name: "Timeline" });
		await waitFor(() => expect(readsOf("/activity/work")).toHaveLength(1));
		expect(readsOf("/activity/work")[0]?.searchParams.get("range")).toBe("30d");
		expect(readsOf("/activity/work")[0]?.searchParams.get("team")).toBe("core");
		expect(readsOf("/activity/work")[0]?.searchParams.getAll("repo")).toStrictEqual(["acme/api"]);
		// The people already read hold the pickers' options.
		expect(readsOf("/activity/facets")).toStrictEqual([]);
		expect(router.state.location.search.list).toBe("timeline");
		await user.click(screen.getByRole("tab", { name: "Overview" }));
		await waitFor(() =>
			expect(router.state.location.href).toBe(
				"/w/acme/work?view=workspace&range=30d&team=core&repo=acme/api&sort=name&dir=desc",
			),
		);
		expect(screen.getByRole("columnheader", { name: "Person" }).getAttribute("aria-sort")).toBe(
			"descending",
		);
	});

	it("counts nobody for a timeline opened by address, and reads its pickers' options once", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&list=timeline");

		await user.click(await teamPicker("Everyone", ROUTE_RENDER_WAIT));
		await user.click(await screen.findByRole("option", { name: "Core / Backend" }));
		await waitFor(() =>
			expect(readsOf("/activity/work").map((url) => url.searchParams.get("team"))).toContain("8"),
		);
		expect(router.state.location.search.team).toBe("8");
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
		await screen.findByText("Couldn’t load activity filters", undefined, ROUTE_RENDER_WAIT);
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
		expect(screen.queryByText("Couldn’t load activity filters")).toBeNull();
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
			http.get("*/workspaces/other", () => HttpResponse.json(workspaceListItem("other"))),
			http.get("*/workspaces/other/activity/facets", ({ request }) => {
				record(request);
				return HttpResponse.json({
					repositories: [{ id: 99, key: "other/api", name: "other-api" }],
					teams: [{ id: 99, key: "other", name: "Other team" }],
				});
			}),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");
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
			teams: [{ id: 30, key: "platform", name: "Platform" }],
			repositories: [
				{ id: 30, key: "acme/platform", name: "platform" },
				{ id: 31, key: "acme/docs", name: "docs" },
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
			expect(screen.queryByText("Couldn’t load activity filters")).toBeNull();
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

			await screen.findByText("Couldn’t load activity filters");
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
			await waitFor(() => expect(screen.queryByText("Couldn’t load activity filters")).toBeNull());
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
			// The chosen repository is only the address's own key, and can still be cleared.
			expect(screen.queryByRole("combobox", { name: "Repository" })).toBeNull();
			screen.getByRole("button", { name: "Reset" });
			expect(readsOf("/activity/people")).toHaveLength(0);
		});
	});

	it("reads the scope a readable address names, by slug and path", async () => {
		const address =
			"/w/acme/work?view=workspace&range=1y&team=core&repo=acme/api&repo=acme/web&sort=name&dir=desc";
		const { router } = renderRouteAtWithRouter(address);

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(readsOf("/activity/people").length).toBeGreaterThan(0));
		const [first] = readsOf("/activity/people");
		expect(first?.searchParams.get("range")).toBe("1y");
		expect(first?.searchParams.get("team")).toBe("core");
		expect(first?.searchParams.getAll("repo")).toStrictEqual(["acme/api", "acme/web"]);
		expect(router.state.location.href).toBe(address);
		expect(screen.getByRole("columnheader", { name: "Person" }).getAttribute("aria-sort")).toBe(
			"descending",
		);
	});

	it("falls back to the defaults for values it does not know", async () => {
		renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&range=5y&sort=score&dir=up&from=2026-13-01",
		);

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(readsOf("/activity/people").length).toBeGreaterThan(0));
		expect(readsOf("/activity/people")[0]?.search).toBe("?range=90d");
		expect(screen.getByRole("columnheader", { name: "Last work" }).getAttribute("aria-sort")).toBe(
			"descending",
		);
	});

	it("writes a sort to the address and drops it again at the default", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");

		await user.click(await screen.findByRole("button", { name: "Person" }, ROUTE_RENDER_WAIT));
		await waitFor(() => expect(router.state.location.searchStr).toBe("?view=workspace&sort=name"));
		expect(peopleNames()).toStrictEqual(["Ada", "Bob"]);
		await user.click(screen.getByRole("button", { name: "Last work" }));
		await waitFor(() => expect(router.state.location.href).toBe("/w/acme/work?view=workspace"));
		// Neither has a last work here, and a tie stays in name order.
		expect(peopleNames()).toStrictEqual(["Ada", "Bob"]);
	});

	it("flips a name sort to Z first", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");

		await user.click(await screen.findByRole("button", { name: "Person" }, ROUTE_RENDER_WAIT));
		await user.click(screen.getByRole("button", { name: "Person" }));

		await waitFor(() =>
			expect(router.state.location.searchStr).toBe("?view=workspace&sort=name&dir=desc"),
		);
		expect(peopleNames()).toStrictEqual(["Bob", "Ada"]);
	});

	it("writes each repository as its own key, and Reset clears them and keeps focus in the filters", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");

		await user.click(
			await screen.findByRole("combobox", { name: "Repository" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "acme/api" }));
		await user.click(await screen.findByRole("option", { name: "acme/web" }));

		await waitFor(() =>
			expect(router.state.location.searchStr).toBe("?view=workspace&repo=acme/api&repo=acme/web"),
		);
		await waitFor(() =>
			expect(readsOf("/activity/people").at(-1)?.searchParams.getAll("repo")).toStrictEqual([
				"acme/api",
				"acme/web",
			]),
		);
		await user.keyboard("{Escape}");
		const reset = screen.getByRole("button", { name: "Reset" });
		act(() => reset.focus());
		await user.keyboard("{Enter}");
		await waitFor(() => expect(router.state.location.href).toBe("/w/acme/work?view=workspace"));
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
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace&repo=acme/old");

		await within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT)).findByRole(
			"alert",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await user.click(screen.getByRole("button", { name: "Reset" }));

		await waitFor(() => expect(router.state.location.href).toBe("/w/acme/work?view=workspace"));
		await screen.findByRole("table", { name: "People" });
	});

	it("writes a preset over a custom range and drops the custom days", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&from=2026-03-01&to=2026-03-31",
		);
		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/people")[0]?.searchParams.get("range")).toBe("custom");

		await user.click(screen.getByRole("radio", { name: "12 months" }));

		await waitFor(() =>
			expect(router.state.location.href).toBe("/w/acme/work?view=workspace&range=1y"),
		);
	});

	it.each([
		["a last day after today", "from=2026-01-01&to=2999-12-31"],
		["a first day before any history", "from=1970-01-01&to=2026-01-31"],
	])("drops a custom range with %s", async (_case, days) => {
		renderRouteAtWithRouter(`/w/acme/work?view=workspace&${days}`);

		await screen.findByRole("table", { name: "People" }, ROUTE_RENDER_WAIT);
		expect(readsOf("/activity/people")[0]?.search).toBe("?range=90d");
	});

	it("keeps the pickers' options while another team's people load", async () => {
		const held = deferred();
		server.use(http.get("*/workspaces/:workspaceSlug/activity/people", firstAtOnce(held.promise)));
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/work?view=workspace");

		await user.click(await teamPicker("Everyone", ROUTE_RENDER_WAIT));
		await user.click(await screen.findByRole("option", { name: "Core" }));
		await waitFor(() =>
			expect(screen.getByRole("table", { name: "People" }).getAttribute("aria-busy")).toBe("true"),
		);

		expect(screen.getByRole("combobox", { name: "Team" }).textContent).toBe("Core");
		await user.click(screen.getByRole("combobox", { name: "Repository" }));
		const options = await screen.findAllByRole("option");
		expect(options.map((option) => option.textContent)).toStrictEqual(["acme/api", "acme/web"]);
		held.resolve();
	});

	it("writes the selected team id", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=workspace");

		await user.click(await teamPicker("Everyone", ROUTE_RENDER_WAIT));
		const options = await screen.findAllByRole("option");
		expect(options.map((option) => option.textContent)).toStrictEqual([
			"Everyone",
			"Core",
			"Core / Backend",
		]);
		await user.click(screen.getByRole("option", { name: "Core / Backend" }));
		await waitFor(() => expect(router.state.location.search.team).toBe("8"));
		await waitFor(() =>
			expect(readsOf("/activity/people").map((url) => url.searchParams.get("team"))).toContain("8"),
		);
	});

	it("carries the period, and only the period, to your own Activity", async () => {
		const { router } = renderRouteAtWithRouter(
			"/w/acme/work?view=workspace&from=2026-03-01&to=2026-03-31&team=core",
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

	it("shows an address from before 1.0 as not found instead of sending it on", async () => {
		const { router } = renderRouteAtWithRouter("/w/acme/user/bob");

		await screen.findByText(/^It may have been deleted or moved/u, undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/acme/user/bob");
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

			await within(region).findByText("Couldn’t refresh activity");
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
