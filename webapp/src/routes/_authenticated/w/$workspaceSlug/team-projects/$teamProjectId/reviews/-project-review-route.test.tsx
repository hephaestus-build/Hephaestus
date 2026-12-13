import { focusManager } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import {
	getTeamDiscussionInfiniteQueryKey,
	getTeamReviewQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	ReviewAnchor,
	ReviewComparison,
	ReviewDetail,
	ReviewFileCoverage,
	ReviewProblem,
	ReviewResult,
	ReviewSummary,
	TeamDiscussion,
	TeamEntry,
	Workspace,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

const TEAM = "7a000000-0000-4000-8000-000000000001";
const OTHER_TEAM = "7a000000-0000-4000-8000-000000000002";
const FIRST = "9e000000-0000-4000-8000-000000000001";
const SECOND = "9e000000-0000-4000-8000-000000000002";
const OPEN = "9e000000-0000-4000-8000-000000000003";
const PAGE = `/w/acme/team-projects/${TEAM}/reviews`;
const COVERAGE_PAGE = `${PAGE}/${SECOND}/coverage`;

beforeAll(
	async () => loadRouteCode(PAGE, `${PAGE}/${SECOND}`, COVERAGE_PAGE),
	ROUTE_RENDER_WAIT.timeout,
);

const NO_COUNTS = {
	awaitingApproval: 0,
	delivered: 0,
	failed: 0,
	ready: 0,
	rejected: 0,
	replaced: 0,
	unconfirmed: 0,
	withheld: 0,
};

function summary(
	id: string,
	version: number,
	sealedAt: string | null,
	overrides: Partial<Wire<ReviewSummary>> = {},
): Wire<ReviewSummary> {
	return {
		activeJobCount: 0,
		audience: { kind: "TEAM", teamProjectId: TEAM },
		batchId: null,
		change: null,
		completedAt: sealedAt,
		contentState: "SHOWN",
		coverage: [],
		createdAt: "2026-11-30T09:00:00Z",
		feedback: NO_COUNTS,
		id,
		item: { id: "501", kind: "team.work", label: "team.work/501", title: "Journey map" },
		itemVersion: null,
		jobCount: 1,
		kind: "ITEM",
		model: null,
		orderedAt: "2026-11-30T09:00:00Z",
		origin: "REQUESTED",
		practices: [],
		progress: null,
		results: null,
		reviewedVersion: { kind: "SUBMITTED_VERSION", number: version, versionId: `v-${version}` },
		sealedAt,
		setup: null,
		startedBy: null,
		status: sealedAt === null ? "RUNNING" : "COMPLETED",
		stopReason: null,
		versionKind: "SUBMITTED_VERSION",
		...overrides,
	};
}

function detail(review: Wire<ReviewSummary>): Wire<ReviewDetail> {
	return {
		...review,
		evidence: [],
		generatedPaths: null,
		runtime: null,
		usage: {
			attempts: [],
			calls: 0,
			costUsd: null,
			includesUpperBound: false,
			inputTokens: 0,
			outputTokens: 0,
			priced: false,
		},
	};
}

const first = summary(FIRST, 1, "2026-11-30T10:00:00Z");
const second = summary(SECOND, 2, "2026-12-02T10:00:00Z");
const open = summary(OPEN, 3, null);

const observation = {
	acceptedAt: null,
	anchors: [],
	capturedAt: "2026-12-02T09:59:00Z",
	currentness: "CURRENT",
	feedback: NO_COUNTS,
	id: "0b000000-0000-4000-8000-000000000001",
	item: first.item,
	markedIncorrectAt: null,
	origin: "REQUESTED",
	outcome: "NOT_MET",
	practiceName: "Name the people the journey serves",
	practiceSlug: "name-people",
	problemCount: 1,
	problems: [
		{
			id: "0c000000-0000-4000-8000-000000000001",
			severity: "MAJOR",
			summary: "The caregiver has no lane.",
		},
	],
	recordedAt: "2026-12-02T10:00:00Z",
	reviewId: SECOND,
	severity: "MAJOR",
	summary: "The map names one persona of two.",
	unverifiableReason: null,
	withheld: false,
} satisfies Wire<ReviewResult>;

const laterObservation = {
	...observation,
	id: "0b000000-0000-4000-8000-000000000002",
	practiceName: "Back each pain point with evidence",
	practiceSlug: "cite-evidence",
	problemCount: 0,
	problems: [],
	summary: "Every pain point cites an interview note.",
} satisfies Wire<ReviewResult>;

const fileCoverage = {
	reviewId: SECOND,
	status: "COMPLETED",
	contentState: "SHOWN",
	practices: [
		{
			counts: { listed: 0, notReviewed: 0, reused: 0, reviewed: 1, withheld: 0 },
			level: "ITEM",
			practiceName: laterObservation.practiceName,
			practiceSlug: laterObservation.practiceSlug,
			item: {
				practiceSlug: laterObservation.practiceSlug,
				status: "JUDGED",
				reason: null,
				resultId: laterObservation.id,
			},
		},
	],
	files: [],
	fileCount: 0,
	truncated: false,
	excluded: [],
	excludedCount: 0,
	excludedTruncated: false,
} satisfies ReviewFileCoverage;

const NEW_PROBLEM = {
	acceptedAt: null,
	capturedAt: "2026-12-02T09:59:00Z",
	currentness: "CURRENT",
	disagreedAt: null,
	endLine: null,
	evidenceHidden: false,
	group: null,
	id: "0c000000-0000-4000-8000-000000000001",
	item: first.item,
	markedIncorrectAt: null,
	path: null,
	practiceName: "Name the people the journey serves",
	practiceSlug: "name-people",
	recordedAt: "2026-12-02T10:00:00Z",
	resultId: observation.id,
	reviewId: SECOND,
	severity: "MAJOR",
	side: null,
	sourceKind: null,
	startLine: null,
	summary: "The caregiver has no lane.",
	unverifiableReason: null,
} satisfies Wire<ReviewProblem>;

function comparison(kind: string, problems: Wire<ReviewComparison>["problems"] = []) {
	return {
		baselineReviewId: kind === "FIRST_REVIEW" ? null : FIRST,
		comparison: kind,
		problems,
		reviewId: SECOND,
	};
}

function discussion(
	entries: Wire<TeamEntry>[],
	overrides: Partial<Wire<TeamDiscussion>> & { nextCursor?: string } = {},
): Wire<TeamDiscussion> {
	const { nextCursor, ...rest } = overrides;
	return {
		entries: { content: entries, ...(nextCursor === undefined ? {} : { nextCursor }) },
		threadId: "7b000000-0000-4000-8000-000000000001",
		...rest,
	};
}

const AT = (minute: number) => `2026-12-02T10:${String(minute).padStart(2, "0")}:00Z`;

function memberEntry(
	seq: number,
	text: string,
	author: NonNullable<Wire<TeamEntry>["member"]>["author"],
): Wire<TeamEntry> {
	return {
		id: `7c000000-0000-4000-8000-${String(seq).padStart(12, "0")}`,
		seq,
		kind: "MEMBER",
		createdAt: AT(seq),
		member: { author, deleted: false, text },
	};
}

function mentorEntry(
	seq: number,
	kind: "REVIEW_FEEDBACK" | "ANSWER",
	mentor: Partial<NonNullable<Wire<TeamEntry>["mentor"]>> = {},
): Wire<TeamEntry> {
	return {
		id: `7c000000-0000-4000-8000-${String(seq).padStart(12, "0")}`,
		seq,
		kind,
		createdAt: AT(seq),
		mentor: {
			answerUse: { decisions: 0, messages: 0, observations: 0 },
			body: "Hephaestus wrote this.",
			citations: [],
			revisits: [],
			status: "COMPOSED",
			...mentor,
		},
	};
}

const TURING = { accountId: 2, displayName: "Alan Turing", former: false, you: false };

const workspace = (teamMentorEnabled: boolean) =>
	({
		id: 1,
		workspaceSlug: "acme",
		workspaceAddress: "https://hephaestus.build/w/acme",
		displayName: "acme",
		accountLogin: "acme",
		providerType: "GITHUB",
		createdAt: "2026-01-01T00:00:00Z",
		updatedAt: "2026-01-01T00:00:00Z",
		status: "ACTIVE",
		practicesEnabled: true,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		publicActivityEnabled: false,
		teamMentorEnabled,
		gitlabWebhookRegistered: false,
		hasPersonalAccessToken: false,
		hasSlackToken: false,
	}) satisfies Wire<Workspace>;

const notFound = () =>
	HttpResponse.json(
		{ type: "about:blank", title: "Not Found", status: 404 },
		{ status: 404, headers: { "Content-Type": "application/problem+json" } },
	);

const REVIEWS = "*/workspaces/:workspaceSlug/team-projects/:teamProjectId/reviews";
const REVIEW = "*/workspaces/:workspaceSlug/reviews/:reviewId";
const COVERAGE = `${REVIEWS}/:reviewId/coverage`;
const COVERAGE_READ = `/api/workspaces/acme/team-projects/${TEAM}/reviews/${SECOND}/coverage`;
const COMPARE = `${REVIEW}/compare`;
const DISCUSSION = `${REVIEW}/discussion`;

let reads: string[] = [];

beforeEach(() => {
	reads = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace(true))),
		// No conversation yet: the header's conversation entry reads it on a workspace page.
		http.get("*/workspaces/:workspaceSlug/conversation", notFound),
		http.get(REVIEWS, ({ request }) => {
			reads.push(new URL(request.url).pathname);
			return HttpResponse.json({ content: [open, second, first] });
		}),
		http.get(REVIEW, ({ params }) => {
			reads.push(`review ${String(params.reviewId)}`);
			const review = [first, second, open].find(({ id }) => id === params.reviewId);
			return review === undefined ? notFound() : HttpResponse.json(detail(review));
		}),
		http.get(`${REVIEW}/results`, ({ params }) => {
			reads.push(`results ${String(params.reviewId)}`);
			return HttpResponse.json({ content: [observation] });
		}),
		http.get(COVERAGE, ({ request }) => {
			reads.push(new URL(request.url).pathname);
			return HttpResponse.json(fileCoverage);
		}),
		http.get(COMPARE, ({ params }) => {
			reads.push(`compare ${String(params.reviewId)}`);
			return HttpResponse.json(comparison("FIRST_REVIEW"));
		}),
		http.get(DISCUSSION, ({ params }) => {
			reads.push(`discussion ${String(params.reviewId)}`);
			return HttpResponse.json(discussion([]));
		}),
	);
});

function mockHistoryPages(
	firstPage: Wire<ReviewSummary>[],
	nextPage: Promise<Wire<ReviewSummary>[]>,
) {
	server.use(
		http.get(REVIEWS, async ({ request }) => {
			if (new URL(request.url).searchParams.get("cursor") === "next") {
				reads.push("next page");
				return HttpResponse.json({ content: await nextPage });
			}
			return HttpResponse.json({ content: firstPage, nextCursor: "next" });
		}),
	);
}

function mockObservationPages() {
	server.use(
		http.get(`${REVIEW}/results`, ({ params, request }) => {
			const cursor = new URL(request.url).searchParams.get("cursor");
			if (cursor === "next") {
				reads.push(`results ${String(params.reviewId)} cursor next`);
				return HttpResponse.json({ content: [laterObservation] });
			}
			reads.push(`results ${String(params.reviewId)}`);
			return HttpResponse.json({ content: [observation], nextCursor: "next" });
		}),
	);
}

describe("the project review page", () => {
	it("opens the newest sealed review and drops the open one", async () => {
		const { router } = renderRouteAtWithRouter(PAGE);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "Journey map, version 2" },
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe(`${PAGE}/${SECOND}`);
		const list = screen.getByRole("list", { name: "Reviews" });
		expect(
			within(list)
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toStrictEqual(["Journey map, version 2", "Journey map, version 1"]);
	});

	it("opens a sealed review on the next page when the first page holds only open reviews", async () => {
		mockHistoryPages([open], Promise.resolve([second]));
		const { router } = renderRouteAtWithRouter(PAGE);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "Journey map, version 2" },
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe(`${PAGE}/${SECOND}`);
	});

	it("waits for the next page before listing the team's sealed reviews", async () => {
		const nextPage = deferred<Wire<ReviewSummary>[]>();
		mockHistoryPages([open, second], nextPage.promise);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		try {
			await waitFor(() => expect(reads).toContain("next page"), ROUTE_RENDER_WAIT);
			expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull();
		} finally {
			nextPage.resolve([first]);
		}
		const sidebar = screen.getByRole("navigation", { name: "Project reviews" });
		await within(sidebar).findByRole("link", { name: "Journey map, version 1" }, ROUTE_RENDER_WAIT);
	});

	it("shows the observations as text in main", async () => {
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const main = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
		await within(main).findByText("The caregiver has no lane.", {}, ROUTE_RENDER_WAIT);
		within(main).getByText("The map names one persona of two.");
		expect(
			within(main).getByRole("link", { name: "See what this review covered" }).getAttribute("href"),
		).toBe(COVERAGE_PAGE);
	});

	it("distinguishes a withheld observation from one with no summary", async () => {
		server.use(
			http.get(`${REVIEW}/results`, () =>
				HttpResponse.json({
					content: [
						{ ...observation, summary: null, withheld: true, problems: [] },
						{ ...laterObservation, summary: null, withheld: false },
					],
				}),
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const withheld = await screen.findByRole(
			"heading",
			{ name: observation.practiceName },
			ROUTE_RENDER_WAIT,
		);
		const withoutSummary = screen.getByRole("heading", { name: laterObservation.practiceName });
		expect(withheld.closest("li")?.textContent).toContain(
			"This observation is withheld because its sources may not be used here.",
		);
		expect(withoutSummary.closest("li")?.textContent).toContain("This observation has no summary.");
		expect(withoutSummary.closest("li")?.textContent).not.toContain("withheld");
	});

	it("opens the linked observation on the next results page", async ({ onTestFinished }) => {
		const scrolledTo: string[] = [];
		const scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
			this: Element,
		) {
			scrolledTo.push(this.id);
		});
		onTestFinished(() => scroll.mockRestore());
		mockObservationPages();
		renderRouteAtWithRouter(`${PAGE}/${SECOND}#observation-${laterObservation.id}`);

		const heading = await screen.findByRole(
			"heading",
			{ name: "Back each pain point with evidence" },
			ROUTE_RENDER_WAIT,
		);
		expect(heading.closest("li")?.id).toBe(`observation-${laterObservation.id}`);
		expect(screen.getByRole("heading", { name: observation.practiceName }).closest("li")?.id).toBe(
			`observation-${observation.id}`,
		);
		expect(reads).toContain(`results ${SECOND} cursor next`);
		await waitFor(
			() => expect(scrolledTo).toContain(`observation-${laterObservation.id}`),
			ROUTE_RENDER_WAIT,
		);
	});

	it("uses Submitted work when the review has no title", async () => {
		const untitled = detail({ ...second, item: { ...second.item, title: undefined } });
		server.use(http.get(REVIEW, () => HttpResponse.json(untitled)));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "Submitted work, version 2" },
			ROUTE_RENDER_WAIT,
		);
	});

	it("reads every state other than SHOWN as unavailable, with no observations or comparison read", async () => {
		const hidden = summary(SECOND, 2, "2026-12-02T10:00:00Z", { contentState: "SOMETHING_NEW" });
		server.use(http.get(REVIEW, () => HttpResponse.json(detail(hidden))));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByRole("heading", { level: 1, name: "Version 2" }, ROUTE_RENDER_WAIT);
		screen.getByText(/Evidence no longer available\. The observations/u);
		expect(screen.queryByRole("heading", { name: "Observations" })).toBeNull();
		expect(
			screen.queryByRole("heading", { name: "What changed since the last review" }),
		).toBeNull();
		expect(reads.filter((read) => read.includes("compare"))).toStrictEqual([]);
	});

	it("says the evidence is gone when the observations answer 410", async () => {
		server.use(
			http.get(`${REVIEW}/results`, () =>
				HttpResponse.json(
					{ type: "about:blank", title: "Gone", status: 410 },
					{ status: 410, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const observations = await screen.findByRole(
			"region",
			{ name: "Observations" },
			ROUTE_RENDER_WAIT,
		);
		await within(observations).findByText("Evidence no longer available");
	});

	it("shows no evidence-gone line while the discussion read can still answer 404", async () => {
		const answer = deferred<Response>();
		server.use(
			http.get(`${REVIEW}/results`, () =>
				HttpResponse.json(
					{ type: "about:blank", title: "Gone", status: 410 },
					{ status: 410, headers: { "Content-Type": "application/problem+json" } },
				),
			),
			http.get(DISCUSSION, async () => answer.promise),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		try {
			await screen.findByRole(
				"heading",
				{ level: 1, name: "Journey map, version 2" },
				ROUTE_RENDER_WAIT,
			);
			await waitFor(() =>
				expect(document.querySelector("[aria-hidden='true'].h-24")).not.toBeNull(),
			);
			expect(screen.queryByText("Evidence no longer available")).toBeNull();
		} finally {
			answer.resolve(notFound());
		}
		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Evidence no longer available")).toBeNull();
	});

	it("shows the problem changes by what became of each problem", async () => {
		server.use(
			http.get(COMPARE, () =>
				HttpResponse.json(
					comparison("COMPARABLE", [
						{ priorProblemId: null, problem: NEW_PROBLEM, state: "NEW" },
						{
							priorProblemId: "0c000000-0000-4000-8000-000000000009",
							problem: {
								...NEW_PROBLEM,
								id: "0c000000-0000-4000-8000-000000000002",
								summary: "The second persona has no name.",
							},
							state: "ABSENT",
						},
					]),
				),
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const section = await screen.findByRole(
			"region",
			{ name: "What changed since the last review" },
			ROUTE_RENDER_WAIT,
		);
		await within(section).findByRole(
			"heading",
			{ name: "New in this review (1)" },
			ROUTE_RENDER_WAIT,
		);
		within(section).getByText("The caregiver has no lane.", { exact: false });
		within(section).getByRole("heading", { name: "Not recorded in this review (1)" });
		within(section).getByText("The second persona has no name.", { exact: false });
	});

	it("shows a fixed line for a problem whose evidence the reader may not see", async () => {
		server.use(
			http.get(COMPARE, () =>
				HttpResponse.json(
					comparison("COMPARABLE", [
						{
							priorProblemId: null,
							problem: { ...NEW_PROBLEM, evidenceHidden: true, summary: "Evidence hidden" },
							state: "NEW",
						},
					]),
				),
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const section = await screen.findByRole(
			"region",
			{ name: "What changed since the last review" },
			ROUTE_RENDER_WAIT,
		);
		await within(section).findByText("Details hidden", { exact: false }, ROUTE_RENDER_WAIT);
		expect(within(section).queryByText("Evidence hidden", { exact: false })).toBeNull();
	});

	it("says that a first review has no earlier review", async () => {
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const section = await screen.findByRole(
			"region",
			{ name: "What changed since the last review" },
			ROUTE_RENDER_WAIT,
		);
		await within(section).findByText(
			"This is the first review of this work.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(reads).toContain(`compare ${SECOND}`);
	});

	it.each(["NOT_COMPARABLE", "SOMETHING_NEW"])(
		"reads the kind %s as not comparable",
		async (kind) => {
			server.use(http.get(COMPARE, () => HttpResponse.json(comparison(kind))));
			renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

			await screen.findByText(
				"This review cannot be compared with the last review.",
				{},
				ROUTE_RENDER_WAIT,
			);
		},
	);

	it("keeps the page when the comparison answers 404", async () => {
		server.use(http.get(COMPARE, notFound));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByText(
			"This review cannot be compared with the last review.",
			{},
			ROUTE_RENDER_WAIT,
		);
		screen.getByRole("heading", { level: 1, name: "Journey map, version 2" });
		screen.getByText("The caregiver has no lane.");
	});

	it("shows an empty list when the team has no sealed review", async () => {
		server.use(http.get(REVIEWS, () => HttpResponse.json({ content: [open] })));
		renderRouteAtWithRouter(PAGE);

		await screen.findByRole("heading", { name: "No reviews yet" }, ROUTE_RENDER_WAIT);
	});
});

const gone = () =>
	HttpResponse.json(
		{ type: "about:blank", title: "Gone", status: 410 },
		{ status: 410, headers: { "Content-Type": "application/problem+json" } },
	);

/** Both panels show their skeleton: the page claims nothing about the evidence or the discussion yet. */
function expectBothPanelsLoading() {
	for (const name of ["Observations", "Discussion"]) {
		const panel = screen.getByRole("region", { name });
		expect(panel.querySelector('[data-slot="skeleton"]'), name).not.toBeNull();
	}
	expect(screen.queryByText("A message that was cached.")).toBeNull();
	expect(screen.queryByText("Evidence no longer available")).toBeNull();
}

/** Shows a populated discussion, then makes the observations answer 410 and holds the discussion's next read. */
async function holdDiscussionRead() {
	serve([memberEntry(1, "A message that was cached.", TURING)]);
	const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
	const region = await screen.findByRole("region", { name: "Discussion" }, ROUTE_RENDER_WAIT);
	await within(region).findByText("A message that was cached.", {}, ROUTE_RENDER_WAIT);

	const answer = deferred<Response>();
	let observationReads = 0;
	server.use(
		http.get(`${REVIEW}/results`, () => {
			observationReads += 1;
			return gone();
		}),
		http.get(DISCUSSION, async () => answer.promise),
	);
	void queryClient.invalidateQueries();
	await waitFor(() => expect(observationReads).toBeGreaterThan(0), ROUTE_RENDER_WAIT);
	return answer;
}

function serve(entries: Wire<TeamEntry>[], overrides?: Parameters<typeof discussion>[1]) {
	server.use(
		http.get(DISCUSSION, ({ params }) => {
			reads.push(`discussion ${String(params.reviewId)}`);
			return HttpResponse.json(discussion(entries, overrides));
		}),
	);
}

async function openDiscussion() {
	renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
	const region = await screen.findByRole("region", { name: "Discussion" }, ROUTE_RENDER_WAIT);
	return region;
}

describe("the review's discussion", () => {
	it("shows the members' messages and Hephaestus's, oldest first", async () => {
		serve([
			mentorEntry(1, "REVIEW_FEEDBACK", { body: "The review found two open needs." }),
			memberEntry(2, "Which need do we take first?", TURING),
			mentorEntry(3, "ANSWER", { body: "Start with the caregiver." }),
		]);

		const region = await openDiscussion();

		await within(region).findByText("Start with the caregiver.", {}, ROUTE_RENDER_WAIT);
		const messages = within(region).getAllByRole("listitem");
		expect(messages.map((message) => message.textContent)).toStrictEqual([
			expect.stringContaining("The review found two open needs."),
			expect.stringContaining("Which need do we take first?"),
			expect.stringContaining("Start with the caregiver."),
		]);
		within(region).getByText("Alan Turing");
		expect(within(region).getAllByText("Hephaestus")).toHaveLength(2);
		expect(reads).toContain(`discussion ${SECOND}`);
	});

	const PAGES: Record<string, Wire<TeamDiscussion>> = {
		next: discussion([memberEntry(2, "Second page message.", TURING)]),
		null: discussion([memberEntry(1, "First page message.", TURING)], { nextCursor: "next" }),
	};

	it("reads the next page by its cursor and keeps the order across pages", async () => {
		server.use(
			http.get(DISCUSSION, ({ request }) => {
				const cursor = new URL(request.url).searchParams.get("cursor");
				reads.push(`discussion cursor ${String(cursor)}`);
				return HttpResponse.json(PAGES[String(cursor)]);
			}),
		);

		const region = await openDiscussion();

		await within(region).findByText("Second page message.", {}, ROUTE_RENDER_WAIT);
		expect(
			within(region)
				.getAllByRole("listitem")
				.map((message) => message.textContent),
		).toStrictEqual([
			expect.stringContaining("First page message."),
			expect.stringContaining("Second page message."),
		]);
		expect(reads).toContain("discussion cursor next");
	});

	it("shows a deleted message as one fixed line, with no name", async () => {
		serve([
			{
				id: "7c000000-0000-4000-8000-000000000009",
				seq: 1,
				kind: "MEMBER",
				createdAt: AT(1),
				member: { deleted: true },
			},
		]);

		const region = await openDiscussion();

		const line = await within(region).findByText("This message was removed", {}, ROUTE_RENDER_WAIT);
		const row = line.closest("[role=listitem]");
		expect(row?.textContent).toBe("This message was removed");
		expect(row?.querySelector("img, [data-slot='avatar']")).toBeNull();
		expect(within(region).queryByText("Former member")).toBeNull();
		expect(within(region).queryByText("This message was deleted.")).toBeNull();
	});

	it("keeps the name of a member who left", async () => {
		serve([
			memberEntry(1, "I wrote this before I left.", {
				accountId: 3,
				displayName: "Grace Hopper",
				former: true,
				you: false,
			}),
		]);

		const region = await openDiscussion();

		await within(region).findByText("Grace Hopper", {}, ROUTE_RENDER_WAIT);
		within(region).getByText("I wrote this before I left.");
		expect(within(region).queryByText("Former member")).toBeNull();
	});

	it("shows a stale message of Hephaestus with no content", async () => {
		serve([
			mentorEntry(1, "ANSWER", {
				status: "STALE",
				body: "Words that must not show.",
				citations: [
					{
						available: true,
						observationId: observation.id,
						anchor: {
							elementId: "e1",
							label: "A cited label",
							snapshotId: "5a000000-0000-4000-8000-000000000001",
							versionId: "v-2",
							versionSequence: 2,
						},
					},
				],
			}),
		]);

		const region = await openDiscussion();

		await within(region).findByText(
			"This message is hidden because something it rests on is no longer available.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(within(region).queryByText("Words that must not show.")).toBeNull();
		expect(within(region).queryByText("A cited label", { exact: false })).toBeNull();
	});

	it("skips an entry whose kind and field disagree", async () => {
		const memberWithMentorPart: Wire<TeamEntry> = {
			...mentorEntry(1, "ANSWER", { body: "Skipped: a member entry with a mentor part." }),
			kind: "MEMBER",
		};
		const answerWithMemberPart: Wire<TeamEntry> = {
			...memberEntry(2, "Skipped: an answer with a member part.", TURING),
			kind: "ANSWER",
		};
		serve([memberWithMentorPart, answerWithMemberPart, memberEntry(3, "This one shows.", TURING)]);

		const region = await openDiscussion();

		await within(region).findByText("This one shows.", {}, ROUTE_RENDER_WAIT);
		expect(within(region).getAllByRole("listitem")).toHaveLength(1);
		expect(within(region).queryByText(/Skipped/u)).toBeNull();
	});

	it("shows the empty state for a review without a discussion", async () => {
		server.use(http.get(DISCUSSION, () => HttpResponse.json({ entries: { content: [] } })));

		const region = await openDiscussion();

		await within(region).findByText("No messages in this review yet.", {}, ROUTE_RENDER_WAIT);
		expect(within(region).queryByRole("alert")).toBeNull();
	});

	it("shows an error in the discussion alone when its read fails", async () => {
		server.use(
			http.get(DISCUSSION, () =>
				HttpResponse.json(
					{ type: "about:blank", title: "Server Error", status: 500 },
					{ status: 500, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);

		const region = await openDiscussion();

		await within(region).findByText("The discussion could not load", {}, ROUTE_RENDER_WAIT);
		within(region).getByRole("button", { name: "Retry" });
		screen.getByRole("heading", { level: 1, name: "Journey map, version 2" });
		await screen.findByText("The caregiver has no lane.", {}, ROUTE_RENDER_WAIT);
	});

	it("reads and shows no discussion of a review whose evidence is gone", async () => {
		const hidden = summary(SECOND, 2, "2026-12-02T10:00:00Z", { contentState: "HIDDEN" });
		server.use(http.get(REVIEW, () => HttpResponse.json(detail(hidden))));
		serve([mentorEntry(1, "ANSWER", { status: "STALE" })]);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByText(
			/Evidence no longer available\. The observations/u,
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("region", { name: "Discussion" })).toBeNull();
		expect(reads.filter((read) => read.startsWith("discussion"))).toStrictEqual([]);
	});

	describe("when the work ends while the page shows a discussion", () => {
		it("shows no evidence-gone line and no old messages until the discussion read settles, then not found", async () => {
			const answer = await holdDiscussionRead();

			try {
				await waitFor(() => expect(screen.queryByText("A message that was cached.")).toBeNull());
				expect(screen.queryByText("Evidence no longer available")).toBeNull();
			} finally {
				answer.resolve(notFound());
			}
			await screen.findByRole(
				"heading",
				{ name: "We could not find this page" },
				ROUTE_RENDER_WAIT,
			);
			expect(screen.queryByText("Evidence no longer available")).toBeNull();
		});

		it("shows the evidence-gone line with the discussion once its read answers", async () => {
			const answer = await holdDiscussionRead();

			try {
				await waitFor(expectBothPanelsLoading, ROUTE_RENDER_WAIT);
			} finally {
				answer.resolve(
					HttpResponse.json(discussion([memberEntry(1, "A message that came after.", TURING)])),
				);
			}

			const observations = await screen.findByRole(
				"region",
				{ name: "Observations" },
				ROUTE_RENDER_WAIT,
			);
			await within(observations).findByText("Evidence no longer available", {}, ROUTE_RENDER_WAIT);
			await screen.findByText("A message that came after.", {}, ROUTE_RENDER_WAIT);
			expect(screen.queryByText("A message that was cached.")).toBeNull();
		});

		it("waits through a discussion retry that the hidden tab pauses, then not found", async () => {
			serve([memberEntry(1, "A message that was cached.", TURING)]);
			const { queryClient } = renderRouteAtWithRouter(
				`${PAGE}/${SECOND}`,
				testQueryClient({ retry: retryQuery }),
			);
			const region = await screen.findByRole("region", { name: "Discussion" }, ROUTE_RENDER_WAIT);
			await within(region).findByText("A message that was cached.", {}, ROUTE_RENDER_WAIT);

			// A retryable 500 first, then the 404 that the ended work gives once the tab is back.
			let discussionReads = 0;
			let observationReads = 0;
			server.use(
				http.get(`${REVIEW}/results`, () => {
					observationReads += 1;
					return gone();
				}),
				http.get(DISCUSSION, () => {
					discussionReads += 1;
					return notFound();
				}),
			);
			server.use(
				http.get(
					DISCUSSION,
					() => {
						discussionReads += 1;
						return HttpResponse.json({ status: 500, detail: "Try again." }, { status: 500 });
					},
					{ once: true },
				),
			);
			focusManager.setFocused(false);
			try {
				void queryClient.invalidateQueries();
				await waitFor(() => expect(observationReads).toBeGreaterThan(0), ROUTE_RENDER_WAIT);
				const discussionKey = getTeamDiscussionInfiniteQueryKey({
					path: { workspaceSlug: "acme", reviewId: SECOND },
				});
				await waitFor(
					() =>
						expect(
							queryClient.getQueryCache().find({ queryKey: discussionKey, exact: false })?.state
								.fetchStatus,
						).toBe("paused"),
					ROUTE_RENDER_WAIT,
				);
				expect(discussionReads).toBe(1);
				await waitFor(expectBothPanelsLoading, ROUTE_RENDER_WAIT);
			} finally {
				focusManager.setFocused(undefined);
			}

			await screen.findByRole(
				"heading",
				{ name: "We could not find this page" },
				ROUTE_RENDER_WAIT,
			);
			expect(discussionReads).toBe(2);
			expect(screen.queryByText("Evidence no longer available")).toBeNull();
		});
	});

	it("ignores an earlier discussion 404 once the review has become unavailable", async () => {
		server.use(http.get(DISCUSSION, notFound));
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);

		// The review's work ends while the page is open. The discussion query is now disabled and keeps its 404.
		const hidden = summary(SECOND, 2, "2026-12-02T10:00:00Z", { contentState: "HIDDEN" });
		server.use(http.get(REVIEW, () => HttpResponse.json(detail(hidden))));
		await queryClient.invalidateQueries({
			queryKey: getTeamReviewQueryKey({ path: { workspaceSlug: "acme", reviewId: SECOND } }),
		});

		await screen.findByText(
			/Evidence no longer available\. The observations/u,
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("heading", { name: "We could not find this page" })).toBeNull();
	});

	it("keeps focus in the discussion when Retry loads it", async () => {
		serve([memberEntry(1, "It loaded.", TURING)]);
		server.use(
			http.get(
				DISCUSSION,
				() =>
					HttpResponse.json(
						{ type: "about:blank", title: "Server Error", status: 500 },
						{ status: 500, headers: { "Content-Type": "application/problem+json" } },
					),
				{ once: true },
			),
		);
		const region = await openDiscussion();
		const retry = await within(region).findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		retry.focus();

		retry.click();

		await within(region).findByText("It loaded.", {}, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(document.activeElement?.textContent).toBe("Discussion"));
	});
});

function answerWith(anchors: Wire<ReviewAnchor>[]) {
	server.use(
		http.get(`${REVIEW}/results`, () =>
			HttpResponse.json({ content: [{ ...observation, anchors }] }),
		),
	);
}

async function openCitations() {
	renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
	const main = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
	await within(main).findByText(observation.summary, {}, ROUTE_RENDER_WAIT);
	return main;
}

describe("the places an observation cites", () => {
	const anchor = {
		elementId: "e1000000-0000-4000-8000-000000000001",
		label: "Journey lanes",
		snapshotId: "5a000000-0000-4000-8000-000000000001",
		versionId: "v-2",
		versionNumber: 2,
	} satisfies Wire<ReviewAnchor>;

	it("names a place and its version under its observation", async () => {
		answerWith([anchor]);

		const main = await openCitations();

		const places = within(main).getByRole("group", { name: "Cited in the work" });
		expect(places.closest("li")?.id).toBe(`observation-${observation.id}`);
		// The label sits in its own <bdi>, so the whole place is read from the item, not matched as one text node.
		expect(within(places).getByRole("listitem").textContent).toBe("Journey lanes in version 2");
	});

	it.each([
		{ cause: "has no snapshot", snapshotId: null },
		{ cause: "has a snapshot", snapshotId: anchor.snapshotId },
	])(
		"says that a place with no label and $cause is no longer available",
		async ({ snapshotId }) => {
			answerWith([{ ...anchor, label: null, snapshotId }]);

			const main = await openCitations();

			const places = within(main).getByRole("group", { name: "Cited in the work" });
			within(places).getByText("No longer available");
			expect(within(places).queryByRole("link")).toBeNull();
			expect(within(main).queryByText("Journey lanes", { exact: false })).toBeNull();
		},
	);

	it("says that a place with a label and no snapshot is no longer available", async () => {
		answerWith([{ ...anchor, snapshotId: null }]);

		const main = await openCitations();

		within(main).getByText("No longer available");
		expect(within(main).queryByText("Journey lanes", { exact: false })).toBeNull();
	});

	it("shows no places for an observation that cites none", async () => {
		answerWith([]);

		const main = await openCitations();

		expect(within(main).queryByRole("group", { name: "Cited in the work" })).toBeNull();
		expect(within(main).queryByText("Cited in the work")).toBeNull();
	});
});

describe("what the project review covered", () => {
	it("opens the coverage of a sealed review, scoped to its team project", async () => {
		renderRouteAtWithRouter(COVERAGE_PAGE);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "What this review covered" },
			ROUTE_RENDER_WAIT,
		);
		await screen.findByRole("heading", { name: "The reviewed version" }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: "Back to the review" }).getAttribute("href")).toBe(
			`${PAGE}/${SECOND}`,
		);
		expect(
			screen.getByRole("link", { name: laterObservation.practiceName }).getAttribute("href"),
		).toBe(`${PAGE}/${SECOND}#observation-${laterObservation.id}`);
		expect(reads).toStrictEqual([`review ${SECOND}`, COVERAGE_READ]);
	});

	it("shows that evidence is no longer available when coverage is hidden", async () => {
		server.use(
			http.get(COVERAGE, ({ request }) => {
				reads.push(new URL(request.url).pathname);
				return HttpResponse.json({ ...fileCoverage, contentState: "HIDDEN" });
			}),
		);
		renderRouteAtWithRouter(COVERAGE_PAGE);

		await screen.findByText("Evidence no longer available", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: laterObservation.practiceName })).toBeNull();
	});
});

const elsewhere = summary(SECOND, 2, "2026-12-02T10:00:00Z", {
	audience: { kind: "TEAM", teamProjectId: OTHER_TEAM },
});
const mentoringOff = () =>
	server.use(http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace(false))));

/** Each cause shows the same view. */
interface NotFoundCase {
	cause: string;
	path: string;
	setup: () => void;
}

/** Causes that the page settles before it sends any team read. */
const BEFORE_ANY_READ: NotFoundCase[] = [
	{ cause: "team mentoring is off, on a review", path: `${PAGE}/${SECOND}`, setup: mentoringOff },
	{ cause: "team mentoring is off, on the list", path: PAGE, setup: mentoringOff },
	{ cause: "team mentoring is off, on coverage", path: COVERAGE_PAGE, setup: mentoringOff },
	{ cause: "the id is not a review id", path: `${PAGE}/not-a-review`, setup: () => undefined },
	{
		cause: "the coverage address has an invalid review id",
		path: `${PAGE}/not-a-review/coverage`,
		setup: () => undefined,
	},
	{
		cause: "the coverage address has an invalid team project id",
		path: `/w/acme/team-projects/not-a-team/reviews/${SECOND}/coverage`,
		setup: () => undefined,
	},
	{
		cause: "the team project id is not an id",
		path: "/w/acme/team-projects/not-a-team/reviews",
		setup: () => undefined,
	},
];

/** Causes that a read answers. */
const AFTER_A_READ: NotFoundCase[] = [
	{
		cause: "the reader may not read the team project",
		path: PAGE,
		setup: () => server.use(http.get(REVIEWS, notFound)),
	},
	{
		cause: "the reader may not read the review, or it is unknown",
		path: `${PAGE}/${SECOND}`,
		setup: () => server.use(http.get(REVIEW, notFound)),
	},
	{
		cause: "the reader may not read the discussion",
		path: `${PAGE}/${SECOND}`,
		setup: () => server.use(http.get(DISCUSSION, notFound)),
	},
	{
		cause: "the review is of another team project",
		path: `${PAGE}/${SECOND}`,
		setup: () => server.use(http.get(REVIEW, () => HttpResponse.json(detail(elsewhere)))),
	},
	{ cause: "the review is open", path: `${PAGE}/${OPEN}`, setup: () => undefined },
];

async function openNotFound({ path, setup }: NotFoundCase) {
	setup();
	renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
	return { text: document.body.textContent };
}

describe("the one not-found view", () => {
	it.each(BEFORE_ANY_READ)("answers when $cause, with no team read", async (notFoundCase) => {
		const { text } = await openNotFound(notFoundCase);

		expect(text).not.toMatch(/Journey map|caregiver/u);
		expect(reads).toStrictEqual([]);
	});

	it.each(AFTER_A_READ)("answers when $cause", async (notFoundCase) => {
		const { text } = await openNotFound(notFoundCase);

		expect(text).not.toMatch(/Journey map|caregiver/u);
	});

	it.each(AFTER_A_READ.filter(({ cause }) => /open|another team/u.test(cause)))(
		"sends no discussion read when $cause",
		async (notFoundCase) => {
			await openNotFound(notFoundCase);

			expect(reads.filter((read) => read.startsWith("discussion"))).toStrictEqual([]);
		},
	);

	it.each([
		{
			cause: "coverage answers 404",
			path: COVERAGE_PAGE,
			setup: () =>
				server.use(
					http.get(COVERAGE, ({ request }) => {
						reads.push(new URL(request.url).pathname);
						return notFound();
					}),
				),
			expectedReads: [`review ${SECOND}`, COVERAGE_READ],
		},
		{
			cause: "the coverage review answers 404",
			path: COVERAGE_PAGE,
			setup: () =>
				server.use(
					http.get(REVIEW, ({ params }) => {
						reads.push(`review ${String(params.reviewId)}`);
						return notFound();
					}),
				),
			expectedReads: [`review ${SECOND}`],
		},
		{
			cause: "the coverage review is open",
			path: `${PAGE}/${OPEN}/coverage`,
			setup: () => undefined,
			expectedReads: [`review ${OPEN}`],
		},
		{
			cause: "the coverage review is of another team project",
			path: COVERAGE_PAGE,
			setup: () =>
				server.use(
					http.get(REVIEW, ({ params }) => {
						reads.push(`review ${String(params.reviewId)}`);
						return HttpResponse.json(detail(elsewhere));
					}),
				),
			expectedReads: [`review ${SECOND}`],
		},
	])("answers when $cause", async ({ expectedReads, ...notFoundCase }) => {
		const { text } = await openNotFound(notFoundCase);

		expect(text).not.toContain(laterObservation.practiceName);
		expect(reads).toStrictEqual(expectedReads);
	});
});
