import { focusManager } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { z } from "zod";

import {
	getTeamDiscussionInfiniteQueryKey,
	getTeamReviewQueryKey,
	listTeamDecisionsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	ReviewAnchor,
	ReviewComparison,
	ReviewDetail,
	ReviewFileCoverage,
	ReviewProblem,
	ReviewResult,
	ReviewSummary,
	TeamDecision,
	TeamDiscussion,
	TeamEntry,
	TeamProjectView,
	Workspace,
} from "@/api/types.gen";
import { loadAskTeamQuestionForm } from "@/areas/workspaces/team-place/LazyAskTeamQuestionForm";
import { loadRecordTeamDecisionForm } from "@/areas/workspaces/team-place/LazyRecordTeamDecisionForm";
import { formatDateTime, type Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { type Deferred, deferred, nextFrame } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

import { WAITING_QUESTION_REFRESH_MS } from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

const TEAM = "7a000000-0000-4000-8000-000000000001";
const OTHER_TEAM = "7a000000-0000-4000-8000-000000000002";
const FIRST = "9e000000-0000-4000-8000-000000000001";
const SECOND = "9e000000-0000-4000-8000-000000000002";
const OPEN = "9e000000-0000-4000-8000-000000000003";
const PAGE = `/w/acme/team-projects/${TEAM}/reviews`;
const COVERAGE_PAGE = `${PAGE}/${SECOND}/coverage`;

beforeAll(async () => {
	await loadRouteCode(PAGE, `${PAGE}/${SECOND}`, COVERAGE_PAGE);
	// The form's code loads when the first form opens, so a test that opens one reads it in the same pass.
	await Promise.all([loadRecordTeamDecisionForm(), loadAskTeamQuestionForm()]);
}, ROUTE_RENDER_WAIT.timeout);

const NO_COUNTS = {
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
const DECISIONS = "*/workspaces/:workspaceSlug/team-projects/:teamProjectId/decisions";
const TEAM_PROJECT = "*/workspaces/:workspaceSlug/team-projects/:teamId";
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
		http.get(DECISIONS, () => {
			reads.push("decisions");
			return HttpResponse.json([]);
		}),
		http.get(TEAM_PROJECT, () => {
			reads.push("team project");
			return HttpResponse.json({
				id: TEAM,
				name: "Wayfinding",
				members: [],
			} satisfies TeamProjectView);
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
			{ level: 1, name: "\u2068Journey map\u2069, version 2" },
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe(`${PAGE}/${SECOND}`);
		const list = screen.getByRole("list", { name: "Reviews" });
		expect(
			within(list)
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toStrictEqual(["\u2068Journey map\u2069, version 2", "\u2068Journey map\u2069, version 1"]);
	});

	it("opens a sealed review on the next page when the first page holds only open reviews", async () => {
		mockHistoryPages([open], Promise.resolve([second]));
		const { router } = renderRouteAtWithRouter(PAGE);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "\u2068Journey map\u2069, version 2" },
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
		await within(sidebar).findByRole(
			"link",
			{ name: "\u2068Journey map\u2069, version 1" },
			ROUTE_RENDER_WAIT,
		);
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

	it("links to the team's page, where every submitted version is listed", async () => {
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const link = await screen.findByRole("link", { name: "Submitted versions" }, ROUTE_RENDER_WAIT);
		expect(link.getAttribute("href")).toBe(`/w/acme/team-projects/${TEAM}`);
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
				{ level: 1, name: "\u2068Journey map\u2069, version 2" },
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
		screen.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" });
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

	it("shows one notice that names no member when Hephaestus writes nothing about a finished review", async () => {
		server.use(
			http.get(TEAM_PROJECT, () =>
				HttpResponse.json({
					id: TEAM,
					name: "Wayfinding",
					members: [{ displayName: "Alan Turing" }, { displayName: "Grace Hopper" }],
				} satisfies TeamProjectView),
			),
		);
		serve([mentorEntry(1, "REVIEW_FEEDBACK", { status: "NOT_COMPOSED", body: undefined })]);

		const region = await openDiscussion();

		await within(region).findByText(
			"Hephaestus is not mentoring this review.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(within(region).getAllByRole("listitem")).toHaveLength(1);
		expect(region.textContent).not.toMatch(/Alan Turing|Grace Hopper/u);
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
		screen.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" });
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

	it("opens a place in the version that the review read, at the cited element", async () => {
		answerWith([anchor]);

		const main = await openCitations();

		const link = within(main).getByRole("link", { name: "Journey lanes in version 2" });
		const target = new URL(String(link.getAttribute("href")), "https://hephaestus.test");
		expect(target.pathname).toBe(`/w/acme/team-projects/${TEAM}/versions/${anchor.versionId}`);
		expect(target.searchParams.get("element")).toBe(`${anchor.snapshotId}:${anchor.elementId}`);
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

const PROBLEM = "0c000000-0000-4000-8000-000000000001";
const RECORDED = {
	id: "d1000000-0000-4000-8000-000000000001",
	chainId: "d1000000-0000-4000-8000-000000000001",
	state: "ACTED_ON",
	note: "We will check the route to the return point.",
	decidedAt: "2026-12-03T10:00:00Z",
	author: { displayName: "Ada Lovelace", you: true, former: false },
	problem: { problemId: PROBLEM, versionId: "v-2", summary: "The caregiver has no lane." },
} satisfies Wire<TeamDecision>;
const NEWER = {
	...RECORDED,
	id: "d1000000-0000-4000-8000-000000000002",
	state: "DISMISSED",
	note: "Out of scope for the course.",
	author: { displayName: "Alan Turing", you: false, former: false },
} satisfies Wire<TeamDecision>;

const conflict = () =>
	HttpResponse.json(
		{
			type: "https://docs.hephaestus.build/contributor/api-error-handling#changed-since-shown",
			title: "Conflict",
			status: 409,
		},
		{ status: 409, headers: { "Content-Type": "application/problem+json" } },
	);

/** The 409 for a request that met another change in progress: no problem type, and the same Record can succeed. */
const busy = () =>
	HttpResponse.json(
		{
			type: "about:blank",
			title: "Concurrent change",
			status: 409,
			detail: "Another request is changing this data. Reload and try again.",
		},
		{ status: 409, headers: { "Content-Type": "application/problem+json" } },
	);

/** The decision that the team recorded on version 1 of the work, about this review's problem as it stood then. */
const EARLIER = {
	...RECORDED,
	id: "d1000000-0000-4000-8000-000000000003",
	chainId: "d1000000-0000-4000-8000-000000000003",
	problem: {
		problemId: "0c000000-0000-4000-8000-000000000099",
		versionId: "v-1",
		summary: "The caregiver has no lane.",
	},
} satisfies Wire<TeamDecision>;

async function openDecisions() {
	renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
	return screen.findByRole("heading", { name: "Team decisions" }, ROUTE_RENDER_WAIT);
}

async function openForm(user: ReturnType<typeof userEvent.setup>, name = "Record a decision") {
	await user.click(await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT));
	return screen.findByRole("form", { name: "Record a team decision" });
}

const PROBLEM_2 = "0c000000-0000-4000-8000-000000000002";
const PROBLEM_2_SUMMARY = "The map has no return route.";
const CHANGED = "Someone recorded a newer decision. Check it, then record yours again.";

/** The decision of the second problem, as the server reads it for that problem. */
const RECORDED_2 = {
	...RECORDED,
	id: "d1000000-0000-4000-8000-000000000011",
	chainId: "d1000000-0000-4000-8000-000000000011",
	note: "We will draw the return route.",
	problem: { problemId: PROBLEM_2, versionId: "v-2", summary: PROBLEM_2_SUMMARY },
} satisfies Wire<TeamDecision>;

/** The review's observation with a second problem under it. */
function mockTwoProblems() {
	server.use(
		http.get(`${REVIEW}/results`, () =>
			HttpResponse.json({
				content: [
					{
						...observation,
						problemCount: 2,
						problems: [
							...observation.problems,
							{ id: PROBLEM_2, severity: "MAJOR", summary: PROBLEM_2_SUMMARY },
						],
					},
				],
			}),
		),
	);
}

/** The problem's own line of the observation, which holds its Record opener or its form. */
async function problemItem(problemSummary: string) {
	const label = await screen.findByText(
		problemSummary,
		{ selector: "li li > span" },
		ROUTE_RENDER_WAIT,
	);
	const item = label.closest("li");
	if (item === null) {
		throw new Error("A problem is a list item.");
	}
	return item;
}

const serverError = () => HttpResponse.json({ status: 500 }, { status: 500 });

const byText = (a: string, b: string) => a.localeCompare(b);

/** Answers the scoped read of each problem from its own answer, and with no decision for a problem left out. */
function decisionsOf(answers: ReadonlyMap<string, () => Response | Promise<Response>>) {
	return http.get(DECISIONS, async ({ request }) => {
		const answer = answers.get(String(new URL(request.url).searchParams.get("problemId")));
		return (await answer?.()) ?? HttpResponse.json([]);
	});
}

describe("the team's decisions on the project review page", () => {
	it("lists a decision with its state, its note and who recorded it", async () => {
		server.use(http.get(DECISIONS, () => HttpResponse.json([RECORDED]), { once: true }));
		await openDecisions();

		const record = await screen.findByRole(
			"article",
			{ name: "Team decision: The caregiver has no lane." },
			ROUTE_RENDER_WAIT,
		);
		within(record).getByText("Acted on");
		within(record).getByText("We will check the route to the return point.");
		within(record).getByText("Name the people the journey serves");
		expect(within(record).getByText(/^Recorded by /u).textContent).toMatch(
			/^Recorded by Ada Lovelace · .* · version 2$/u,
		);
	});

	it("says that the team has no decision yet", async () => {
		await openDecisions();

		await screen.findByRole(
			"heading",
			{ name: "No team decisions on this review yet" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryAllByRole("article")).toStrictEqual([]);
	});

	it("shows a decision that the problem's read returns without its problem, and Record replaces it", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		// The version of the decision was withdrawn, so the server sends no problem for it.
		const withdrawn = { ...EARLIER, problem: undefined } satisfies Wire<TeamDecision>;
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([withdrawn])),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(NEWER, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const record = await screen.findByRole(
			"article",
			{ name: "Team decision: The caregiver has no lane." },
			ROUTE_RENDER_WAIT,
		);
		within(record).getByText("We will check the route to the return point.");
		// Only the labels that need the problem's data are left out.
		expect(within(record).getByText(/^Recorded by /u).textContent).not.toContain("version");
		expect(
			screen.queryByRole("heading", { name: "No team decisions on this review yet" }),
		).toBeNull();
		const form = await openForm(user, "Record a new decision");
		within(form).getByText(
			`Replaces the decision from ${formatDateTime(new Date(withdrawn.decidedAt))}`,
		);
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "Version 2 has a lane.");
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "ACTED_ON",
			note: "Version 2 has a lane.",
			supersedes: withdrawn.id,
		});
	});

	it("holds the section while the decisions load, then shows them", async () => {
		const list = deferred<Wire<TeamDecision>[]>();
		server.use(
			http.get(DECISIONS, async () => HttpResponse.json(await list.promise), { once: true }),
		);
		await openDecisions();

		try {
			await screen.findByText(
				"The caregiver has no lane.",
				{ selector: "li li > span" },
				ROUTE_RENDER_WAIT,
			);
			expect(
				screen.queryByRole("heading", { name: "No team decisions on this review yet" }),
			).toBeNull();
			expect(screen.queryByRole("button", { name: "Record a decision" })).toBeNull();
		} finally {
			list.resolve([RECORDED]);
		}
		await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
	});

	it("says that the decisions could not load, and reads them again on Retry", async () => {
		const user = userEvent.setup();
		server.use(
			http.get(DECISIONS, () => HttpResponse.json({ status: 500 }, { status: 500 }), {
				once: true,
			}),
			http.get(DECISIONS, () => HttpResponse.json([RECORDED]), { once: true }),
		);
		await openDecisions();

		await screen.findByText("Team decisions could not load", {}, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" });
		await user.click(screen.getByRole("button", { name: "Retry" }));

		await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
	});

	it("records a decision with an explicit Record, and the list shows it", async () => {
		const user = userEvent.setup();
		let sent: unknown;
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([]), { once: true }),
			http.get(DECISIONS, () => HttpResponse.json([RECORDED]), { once: true }),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent = await request.json();
					return HttpResponse.json(RECORDED, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		// A consequential control says what it does (ADR 0170), and typing in the form sends nothing.
		expect(within(form).getByRole("button", { name: "Record" }).dataset.agentConfirm).toMatch(
			/^Records this decision with your note\./u,
		);
		await user.click(within(form).getByRole("radio", { name: /^Acted on/u }));
		await user.type(
			within(form).getByRole("textbox", { name: "Note" }),
			"We will check the route.",
		);
		expect(sent).toBeUndefined();
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await screen.findByRole("article", { name: /Team decision/u }, ROUTE_RENDER_WAIT);
		expect(sent).toStrictEqual({
			problemId: PROBLEM,
			state: "ACTED_ON",
			note: "We will check the route.",
		});
		expect(screen.queryByRole("form", { name: "Record a team decision" })).toBeNull();
		screen.getByRole("button", { name: "Record a new decision" });
	});

	it("says that the decision changed on a 409, reads the list again and keeps the note", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([]), { once: true }),
			http.get(DECISIONS, () => HttpResponse.json([NEWER]), { once: true }),
			http.post(DECISIONS, conflict, { once: true }),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(RECORDED, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		await user.click(within(form).getByRole("radio", { name: /^Acted on/u }));
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "We walked the route.");
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await screen.findByText(
			"Someone recorded a newer decision. Check it, then record yours again.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByText("Another change is in progress. Try again.")).toBeNull();
		const article = await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
		within(article).getByText("Out of scope for the course.");
		const again = screen.getByRole("form", { name: "Record a team decision" });
		expect(within(again).getByRole("textbox", { name: "Note" })).toHaveProperty(
			"value",
			"We walked the route.",
		);
		// The form records against the decision that the list now shows, after the member presses Record again.
		await user.click(within(again).getByRole("button", { name: "Record" }));
		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "ACTED_ON",
			note: "We walked the route.",
			supersedes: NEWER.id,
		});
	});

	it("shows the one not-found view when the team project answers 404", async () => {
		server.use(http.get(TEAM_PROJECT, notFound));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(document.body.textContent).not.toMatch(/Journey map|caregiver/u);
	});

	it("says that the decisions of a refused problem cannot be shown, and claims no empty list", async () => {
		const user = userEvent.setup();
		mockTwoProblems();
		server.use(decisionsOf(new Map([[PROBLEM_2, notFound]])));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const refused = await problemItem(PROBLEM_2_SUMMARY);
		await within(refused).findByText("Hephaestus cannot show decisions for this problem.");
		expect(within(refused).queryByRole("button")).toBeNull();
		screen.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" });
		expect(
			screen.queryByRole("heading", { name: "No team decisions on this review yet" }),
		).toBeNull();
		// The other problem still works.
		const form = await openForm(user);
		within(form).getByText("First decision for this problem");
		expect(screen.getAllByRole("button", { name: "Record a decision" })).toHaveLength(1);
	});

	it("checks the team project again when a read is refused, and shows the not-found view if it answers 404", async () => {
		mockTwoProblems();
		server.use(
			decisionsOf(new Map([[PROBLEM_2, notFound]])),
			http.get(
				TEAM_PROJECT,
				() => {
					reads.push("team project");
					return HttpResponse.json({
						id: TEAM,
						name: "Wayfinding",
						members: [],
					} satisfies TeamProjectView);
				},
				{ once: true },
			),
			http.get(TEAM_PROJECT, () => {
				reads.push("team project");
				return notFound();
			}),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(reads.filter((read) => read === "team project")).toHaveLength(2);
		expect(document.body.textContent).not.toMatch(/Journey map|caregiver/u);
	});

	it("shows the same not-found view at once when Record answers 404, while a read of the list is held", async () => {
		const user = userEvent.setup();
		const held = deferred<Wire<TeamDecision>[]>();
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([]), { once: true }),
			http.get(DECISIONS, async () => HttpResponse.json(await held.promise)),
			http.post(DECISIONS, notFound, { once: true }),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		try {
			const form = await openForm(user);
			await user.type(within(form).getByRole("textbox", { name: "Note" }), "We will check.");
			await user.click(within(form).getByRole("button", { name: "Record" }));

			await screen.findByRole(
				"heading",
				{ name: "We could not find this page" },
				ROUTE_RENDER_WAIT,
			);
			expect(document.body.textContent).not.toMatch(/Journey map|caregiver/u);
		} finally {
			held.resolve([]);
		}
	});

	it("says that another change is in progress on any other 409, keeps the note and sends the same Record again", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([RECORDED])),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return busy();
				},
				{ once: true },
			),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(NEWER, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user, "Record a new decision");
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "We walked the route.");
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await screen.findByText("Another change is in progress. Try again.", {}, ROUTE_RENDER_WAIT);
		expect(
			screen.queryByText("Someone recorded a newer decision. Check it, then record yours again."),
		).toBeNull();
		const again = screen.getByRole("form", { name: "Record a team decision" });
		expect(within(again).getByRole("textbox", { name: "Note" })).toHaveProperty(
			"value",
			"We walked the route.",
		);
		await user.click(within(again).getByRole("button", { name: "Record" }));
		await waitFor(() => expect(sent).toHaveLength(2), ROUTE_RENDER_WAIT);
		expect(sent[1]).toStrictEqual(sent[0]);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "ACTED_ON",
			note: "We walked the route.",
			supersedes: RECORDED.id,
		});
	});

	it("follows a decision that arrives from a teammate: the form names it and keeps the note", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		let answer: Wire<TeamDecision>[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json(answer)),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(RECORDED, { status: 201 });
				},
				{ once: true },
			),
		);
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		within(form).getByText("First decision for this problem");
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "We are still checking.");
		answer = [NEWER];
		await queryClient.invalidateQueries({
			queryKey: listTeamDecisionsQueryKey({ path: { workspaceSlug: "acme", teamProjectId: TEAM } }),
		});
		await queryClient.invalidateQueries({
			queryKey: getTeamReviewQueryKey({ path: { workspaceSlug: "acme", reviewId: SECOND } }),
		});

		const article = await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
		within(article).getByText("Out of scope for the course.");
		// The same form, not a new one that starts empty, and it names the decision that the member now sees.
		const same = screen.getByRole("form", { name: "Record a team decision" });
		expect(same).toBe(form);
		await within(same).findByText(
			`Replaces the decision from ${formatDateTime(new Date(NEWER.decidedAt))}`,
		);
		expect(within(same).getByRole("textbox", { name: "Note" })).toHaveProperty(
			"value",
			"We are still checking.",
		);
		await user.click(within(same).getByRole("button", { name: "Record" }));
		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "OPEN",
			note: "We are still checking.",
			supersedes: NEWER.id,
		});
	});

	it("holds the note while the page reads the decisions again after a 409, then keeps it for the next Record", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		const reload = deferred<Wire<TeamDecision>[]>();
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([]), { once: true }),
			http.get(DECISIONS, async () => {
				reads.push("reload");
				return HttpResponse.json(await reload.promise);
			}),
			http.post(DECISIONS, conflict, { once: true }),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(RECORDED, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		const note = within(form).getByRole("textbox", { name: "Note" });
		await user.type(note, "We walked the route.");
		await user.click(within(form).getByRole("button", { name: "Record" }));
		try {
			await waitFor(() => expect(reads).toContain("reload"), ROUTE_RENDER_WAIT);
			// The Record still runs until the reload ends, and the note stays as it was sent.
			await user.type(note, " It has a lane.");
			expect(note).toHaveProperty("value", "We walked the route.");
		} finally {
			reload.resolve([NEWER]);
		}

		await screen.findByText(CHANGED, {}, ROUTE_RENDER_WAIT);
		await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
		const again = screen.getByRole("form", { name: "Record a team decision" });
		const kept = within(again).getByRole("textbox", { name: "Note" });
		expect(kept).toHaveProperty("value", "We walked the route.");
		await user.type(kept, " It has a lane.");
		await user.click(within(again).getByRole("button", { name: "Record" }));
		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "OPEN",
			note: "We walked the route. It has a lane.",
			supersedes: NEWER.id,
		});
	});

	it("keeps the open form and its note when a read fails in the background, and after Retry", async () => {
		const user = userEvent.setup();
		server.use(http.get(DECISIONS, () => HttpResponse.json([]), { once: true }));
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "We are still checking.");
		server.use(
			http.get(DECISIONS, serverError, { once: true }),
			http.get(DECISIONS, () => HttpResponse.json([NEWER])),
		);
		await queryClient.invalidateQueries({
			queryKey: listTeamDecisionsQueryKey({ path: { workspaceSlug: "acme", teamProjectId: TEAM } }),
		});

		await screen.findByText("Team decisions could not load", {}, ROUTE_RENDER_WAIT);
		const failed = screen.getByRole("form", { name: "Record a team decision" });
		expect(failed).toBe(form);
		expect(within(failed).getByRole("textbox", { name: "Note" })).toHaveProperty(
			"value",
			"We are still checking.",
		);
		await user.click(screen.getByRole("button", { name: "Retry" }));

		await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
		const recovered = screen.getByRole("form", { name: "Record a team decision" });
		expect(recovered).toBe(form);
		expect(within(recovered).getByRole("textbox", { name: "Note" })).toHaveProperty(
			"value",
			"We are still checking.",
		);
	});

	it("shows the newer decision after a failed reload and Retry, and Record names it", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([]), { once: true }),
			http.get(DECISIONS, () => HttpResponse.json({ status: 500 }, { status: 500 }), {
				once: true,
			}),
			http.get(DECISIONS, () => HttpResponse.json([NEWER])),
			http.post(DECISIONS, conflict, { once: true }),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(RECORDED, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "We walked the route.");
		await user.click(within(form).getByRole("button", { name: "Record" }));

		// The reload failed: the member still sees no decision to replace, and a Record would repeat the 409.
		await screen.findByText("Team decisions could not load", {}, ROUTE_RENDER_WAIT);
		await screen.findByText(CHANGED, {}, ROUTE_RENDER_WAIT);
		within(screen.getByRole("form", { name: "Record a team decision" })).getByText(
			"First decision for this problem",
		);
		await user.click(screen.getByRole("button", { name: "Retry" }));

		await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
		const again = screen.getByRole("form", { name: "Record a team decision" });
		within(again).getByText(
			`Replaces the decision from ${formatDateTime(new Date(NEWER.decidedAt))}`,
		);
		await user.click(within(again).getByRole("button", { name: "Record" }));
		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "OPEN",
			note: "We walked the route.",
			supersedes: NEWER.id,
		});
	});

	it("closes only the form of the problem that was recorded, and keeps another form and its note", async () => {
		const user = userEvent.setup();
		mockTwoProblems();
		server.use(
			http.post(DECISIONS, () => HttpResponse.json(RECORDED, { status: 201 }), { once: true }),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const upper = await problemItem("The caregiver has no lane.");
		const lower = await problemItem(PROBLEM_2_SUMMARY);
		await user.click(await within(upper).findByRole("button", { name: "Record a decision" }));
		await user.click(await within(lower).findByRole("button", { name: "Record a decision" }));
		await user.type(
			within(lower).getByRole("textbox", { name: "Note" }),
			"Still drawing the return route.",
		);
		await user.type(within(upper).getByRole("textbox", { name: "Note" }), "We will check.");
		await user.click(within(upper).getByRole("button", { name: "Record" }));

		await waitFor(() => expect(within(upper).queryByRole("form")).toBeNull(), ROUTE_RENDER_WAIT);
		expect(within(lower).getByRole("textbox", { name: "Note" })).toHaveProperty(
			"value",
			"Still drawing the return route.",
		);
	});

	it("holds only the opener of a problem whose read is slow", async () => {
		mockTwoProblems();
		const slow = deferred<Wire<TeamDecision>[]>();
		server.use(
			decisionsOf(
				new Map<string, () => Response | Promise<Response>>([
					[PROBLEM, () => HttpResponse.json([RECORDED])],
					[PROBLEM_2, async () => HttpResponse.json(await slow.promise)],
				]),
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		try {
			const upper = await problemItem("The caregiver has no lane.");
			await within(upper).findByRole("button", { name: "Record a new decision" });
			await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
			expect(within(await problemItem(PROBLEM_2_SUMMARY)).queryByRole("button")).toBeNull();
			expect(
				screen.queryByRole("heading", { name: "No team decisions on this review yet" }),
			).toBeNull();
		} finally {
			slow.resolve([RECORDED_2]);
		}
		await within(await problemItem(PROBLEM_2_SUMMARY)).findByRole(
			"button",
			{ name: "Record a new decision" },
			ROUTE_RENDER_WAIT,
		);
	});

	it("reads every failed read again with one Retry", async () => {
		const user = userEvent.setup();
		mockTwoProblems();
		server.use(
			http.get(DECISIONS, serverError, { once: true }),
			http.get(DECISIONS, serverError, { once: true }),
			http.get(DECISIONS, ({ request }) => {
				reads.push(`decisions ${String(new URL(request.url).searchParams.get("problemId"))}`);
				return HttpResponse.json([RECORDED]);
			}),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByText("Team decisions could not load", {}, ROUTE_RENDER_WAIT);
		expect(screen.getAllByRole("button", { name: "Retry" })).toHaveLength(1);
		await user.click(screen.getByRole("button", { name: "Retry" }));

		await waitFor(
			() =>
				expect(reads.filter((read) => read.startsWith("decisions ")).sort(byText)).toStrictEqual(
					[`decisions ${PROBLEM}`, `decisions ${PROBLEM_2}`].sort(byText),
				),
			ROUTE_RENDER_WAIT,
		);
	});

	it("shows the decision that is current for the problem when it was recorded on version 1", async () => {
		const asked: (string | null)[] = [];
		server.use(
			http.get(DECISIONS, ({ request }) => {
				asked.push(new URL(request.url).searchParams.get("problemId"));
				return HttpResponse.json([EARLIER]);
			}),
		);
		await openDecisions();

		const record = await screen.findByRole(
			"article",
			{ name: "Team decision: The caregiver has no lane." },
			ROUTE_RENDER_WAIT,
		);
		expect(within(record).getByText(/^Recorded by /u).textContent).toMatch(/· version 1$/u);
		screen.getByRole("button", { name: "Record a new decision" });
		// The server resolves the chain from this review's problem, so the page never matches problem ids itself.
		expect(new Set(asked)).toStrictEqual(new Set([PROBLEM]));
	});

	it("names the decision from version 1 as the one that a new record replaces", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([EARLIER])),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(NEWER, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user, "Record a new decision");
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "Version 2 has a lane.");
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "ACTED_ON",
			note: "Version 2 has a lane.",
			supersedes: EARLIER.id,
		});
	});

	it("shows the count of a note that is too long, and sends nothing", async () => {
		const user = userEvent.setup();
		let sent = false;
		server.use(
			http.post(
				DECISIONS,
				() => {
					sent = true;
					return HttpResponse.json(RECORDED, { status: 201 });
				},
				{ once: true },
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		await user.click(within(form).getByRole("textbox", { name: "Note" }));
		await user.paste("a".repeat(2031));
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await within(form).findByText("2,031 of 2,000 characters. Shorten the note.");
		expect(sent).toBe(false);
	});

	it("says that a former member recorded a decision whose author is gone", async () => {
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([{ ...RECORDED, author: undefined }]), {
				once: true,
			}),
		);
		await openDecisions();

		const record = await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
		expect(within(record).getByText(/^Recorded by /u).textContent).toMatch(
			/^Recorded by a former member · /u,
		);
	});

	it("reads no decisions and offers no Record while the review's content is not shown", async () => {
		const hidden = summary(SECOND, 2, "2026-12-02T10:00:00Z", { contentState: "SOMETHING_NEW" });
		server.use(http.get(REVIEW, () => HttpResponse.json(detail(hidden))));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByRole("heading", { level: 1, name: "Version 2" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("heading", { name: "Team decisions" })).toBeNull();
		expect(screen.queryByRole("button", { name: /^Record/u })).toBeNull();
		expect(reads).not.toContain("decisions");
	});
});

/** What the page tells about a Record button that waits: the text that its description points to. */
function waitReason(button: HTMLElement) {
	const id = button.getAttribute("aria-describedby");
	return id === null ? undefined : document.getElementById(id)?.textContent;
}

const ANOTHER_RECORD = "Another decision is being recorded. Record this one when that is done.";

/** The first Record answers when `answer` settles. Any later one meets that change, as the server answers it. */
function recordOnce(sent: unknown[], answer: Deferred<void>) {
	server.use(
		http.post(
			DECISIONS,
			async ({ request }) => {
				sent.push(await request.json());
				await answer.promise;
				return HttpResponse.json(RECORDED, { status: 201 });
			},
			{ once: true },
		),
		http.post(DECISIONS, async ({ request }) => {
			sent.push(await request.json());
			return conflict();
		}),
	);
}

const noDecisions = () => HttpResponse.json([]);

const forbidden = () =>
	HttpResponse.json(
		{ type: "about:blank", title: "Forbidden", status: 403 },
		{ status: 403, headers: { "Content-Type": "application/problem+json" } },
	);

/** Answers each call from the next of `answers`, and the last one from then on. */
function inSequence(...answers: (() => Response)[]) {
	let calls = 0;
	return () => {
		const answer = answers[Math.min(calls, answers.length - 1)];
		calls += 1;
		return answer?.() ?? HttpResponse.json([]);
	};
}

describe("one Record at a time on the project review page", () => {
	it("makes the second Record wait while the first runs, and keeps the first one's error", async () => {
		const user = userEvent.setup();
		mockTwoProblems();
		const sent: unknown[] = [];
		const answer = deferred();
		server.use(
			http.post(DECISIONS, async ({ request }) => {
				sent.push(await request.json());
				await answer.promise;
				return serverError();
			}),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const upper = await problemItem("The caregiver has no lane.");
		const lower = await problemItem(PROBLEM_2_SUMMARY);
		await user.click(await within(upper).findByRole("button", { name: "Record a decision" }));
		await user.click(await within(lower).findByRole("button", { name: "Record a decision" }));
		await user.type(within(upper).getByRole("textbox", { name: "Note" }), "We will check.");
		await user.type(within(lower).getByRole("textbox", { name: "Note" }), "We will draw it.");
		await user.click(within(upper).getByRole("button", { name: "Record" }));
		const waiting = within(lower).getByRole("button", { name: "Record" });
		try {
			await waitFor(() => expect(waiting.getAttribute("aria-disabled")).toBe("true"));
			expect(waitReason(waiting)).toBe(ANOTHER_RECORD);
			await user.click(waiting);
			await user.type(within(lower).getByRole("textbox", { name: "Note" }), " More.");
			expect(within(lower).getByRole("textbox", { name: "Note" })).toHaveProperty(
				"value",
				"We will draw it.",
			);
			expect(sent).toHaveLength(1);
		} finally {
			answer.resolve();
		}

		// The first Record failed. Its error stays on its own problem, and the second Record can go now.
		await within(upper).findByText(
			"Your decision was not recorded. Try again.",
			{},
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(waiting.getAttribute("aria-disabled")).not.toBe("true"));
		expect(within(lower).queryByText("Your decision was not recorded. Try again.")).toBeNull();
		expect(sent).toHaveLength(1);
	});

	it("shows the not-found view when the Record that runs answers 404, and no second Record started", async () => {
		const user = userEvent.setup();
		mockTwoProblems();
		const sent: unknown[] = [];
		const answer = deferred();
		server.use(
			http.post(DECISIONS, async ({ request }) => {
				sent.push(await request.json());
				await answer.promise;
				return notFound();
			}),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const upper = await problemItem("The caregiver has no lane.");
		const lower = await problemItem(PROBLEM_2_SUMMARY);
		await user.click(await within(upper).findByRole("button", { name: "Record a decision" }));
		await user.click(await within(lower).findByRole("button", { name: "Record a decision" }));
		await user.type(within(upper).getByRole("textbox", { name: "Note" }), "We will check.");
		await user.type(within(lower).getByRole("textbox", { name: "Note" }), "We will draw it.");
		await user.click(within(upper).getByRole("button", { name: "Record" }));
		try {
			await user.click(within(lower).getByRole("button", { name: "Record" }));
		} finally {
			answer.resolve();
		}

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(sent).toHaveLength(1);
	});

	it("shows the answer of a Record only on the review that sent it", async () => {
		const user = userEvent.setup();
		const answer = deferred();
		server.use(
			http.post(DECISIONS, async () => {
				await answer.promise;
				return notFound();
			}),
		);
		const { queryClient, router } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "We will check.");
		await user.click(within(form).getByRole("button", { name: "Record" }));
		try {
			const sidebar = screen.getByRole("navigation", { name: "Project reviews" });
			await user.click(
				await within(sidebar).findByRole(
					"link",
					{ name: "\u2068Journey map\u2069, version 1" },
					ROUTE_RENDER_WAIT,
				),
			);
			await waitFor(
				() => expect(router.state.location.pathname).toBe(`${PAGE}/${FIRST}`),
				ROUTE_RENDER_WAIT,
			);
			await screen.findByRole("heading", { name: "Team decisions" }, ROUTE_RENDER_WAIT);
		} finally {
			answer.resolve();
		}

		// The old Record answered 404 for the review that sent it. The review that the member sees now stays.
		await waitFor(
			() =>
				expect(
					queryClient
						.getMutationCache()
						.getAll()
						.map(({ state }) => state.status),
				).toStrictEqual(["error"]),
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("heading", { name: "We could not find this page" })).toBeNull();
		screen.getByRole("heading", { name: "Team decisions" });
	});

	it("keeps Record off while the decision's read failed after a 409, until Retry loads the newer one", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([]), { once: true }),
			http.get(DECISIONS, serverError, { once: true }),
			http.get(DECISIONS, () => HttpResponse.json([NEWER])),
			http.post(DECISIONS, conflict, { once: true }),
			http.post(DECISIONS, async ({ request }) => {
				sent.push(await request.json());
				return HttpResponse.json(RECORDED, { status: 201 });
			}),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "We walked the route.");
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await screen.findByText("Team decisions could not load", {}, ROUTE_RENDER_WAIT);
		await screen.findByText(CHANGED, {}, ROUTE_RENDER_WAIT);
		const stale = within(screen.getByRole("form", { name: "Record a team decision" })).getByRole(
			"button",
			{ name: "Record" },
		);
		expect(stale.getAttribute("aria-disabled")).toBe("true");
		expect(waitReason(stale)).toBe(
			"The team’s decisions could not load. Retry them, then record yours.",
		);
		await user.click(stale);
		await nextFrame();
		expect(sent).toHaveLength(0);

		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
		const again = within(screen.getByRole("form", { name: "Record a team decision" })).getByRole(
			"button",
			{ name: "Record" },
		);
		expect(again.getAttribute("aria-disabled")).not.toBe("true");
		await user.click(again);
		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "OPEN",
			note: "We walked the route.",
			supersedes: NEWER.id,
		});
	});

	it("holds the note and the state while Record runs, so a success loses no edit", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		const answer = deferred();
		server.use(
			http.post(DECISIONS, async ({ request }) => {
				sent.push(await request.json());
				await answer.promise;
				return HttpResponse.json(RECORDED, { status: 201 });
			}),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const form = await openForm(user);
		const note = within(form).getByRole("textbox", { name: "Note" });
		await user.type(note, "We walked the route.");
		await user.click(within(form).getByRole("button", { name: "Record" }));
		try {
			await within(form).findByRole("button", { name: "Recording…" });
			await user.type(note, " It has a lane.");
			await user.click(within(form).getByRole("radio", { name: /^Dismissed/u }));
			expect(note).toHaveProperty("value", "We walked the route.");
			expect(within(form).getByRole("radio", { name: /^Open/u }).getAttribute("aria-checked")).toBe(
				"true",
			);
		} finally {
			answer.resolve();
		}

		await waitFor(
			() => expect(screen.queryByRole("form", { name: "Record a team decision" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		expect(sent).toStrictEqual([
			{ problemId: PROBLEM, state: "OPEN", note: "We walked the route." },
		]);
	});

	// Two activations that run before the pending render both reach the same handler.
	describe("a Record activated twice before the page renders it pending", () => {
		it("sends one request for a double activation of one form, and never says that someone else decided", async () => {
			const user = userEvent.setup();
			const sent: unknown[] = [];
			const answer = deferred();
			recordOnce(sent, answer);
			renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

			const form = await openForm(user);
			await user.type(within(form).getByRole("textbox", { name: "Note" }), "We walked the route.");
			const record = within(form).getByRole("button", { name: "Record" });
			try {
				act(() => {
					record.click();
					record.click();
				});
				await within(form).findByRole("button", { name: "Recording…" });
			} finally {
				answer.resolve();
			}

			await waitFor(
				() => expect(screen.queryByRole("form", { name: "Record a team decision" })).toBeNull(),
				ROUTE_RENDER_WAIT,
			);
			await nextFrame();
			expect(sent).toHaveLength(1);
			expect(screen.queryByText(CHANGED)).toBeNull();
		});

		it("sends one request for back-to-back activations of two forms, and never says that someone else decided", async () => {
			const user = userEvent.setup();
			mockTwoProblems();
			const sent: unknown[] = [];
			const answer = deferred();
			recordOnce(sent, answer);
			renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

			const upper = await problemItem("The caregiver has no lane.");
			const lower = await problemItem(PROBLEM_2_SUMMARY);
			await user.click(await within(upper).findByRole("button", { name: "Record a decision" }));
			await user.click(await within(lower).findByRole("button", { name: "Record a decision" }));
			await user.type(within(upper).getByRole("textbox", { name: "Note" }), "We will check.");
			await user.type(within(lower).getByRole("textbox", { name: "Note" }), "We will draw it.");
			const upperRecord = within(upper).getByRole("button", { name: "Record" });
			const lowerRecord = within(lower).getByRole("button", { name: "Record" });
			try {
				act(() => {
					upperRecord.click();
					lowerRecord.click();
				});
				await within(upper).findByRole("button", { name: "Recording…" });
			} finally {
				answer.resolve();
			}

			await waitFor(
				() =>
					expect(within(upper).queryByRole("form", { name: "Record a team decision" })).toBeNull(),
				ROUTE_RENDER_WAIT,
			);
			await nextFrame();
			expect(sent).toHaveLength(1);
			expect(screen.queryByText(CHANGED)).toBeNull();
			// The second form keeps its note and can record next.
			expect(within(lower).getByRole("textbox", { name: "Note" })).toHaveProperty(
				"value",
				"We will draw it.",
			);
		});
	});

	it("shows Retry when one failed read is refused and another can be read again", async () => {
		const user = userEvent.setup();
		mockTwoProblems();
		const sent: unknown[] = [];
		// The first read of each problem answers. After the 409, the reload is refused for one and fails for the other.
		server.use(
			decisionsOf(
				new Map([
					[PROBLEM, inSequence(noDecisions, forbidden)],
					[PROBLEM_2, inSequence(noDecisions, serverError, () => HttpResponse.json([RECORDED_2]))],
				]),
			),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return conflict();
				},
				{ once: true },
			),
			http.post(DECISIONS, async ({ request }) => {
				sent.push(await request.json());
				return HttpResponse.json(RECORDED_2, { status: 201 });
			}),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const upper = await problemItem("The caregiver has no lane.");
		const lower = await problemItem(PROBLEM_2_SUMMARY);
		await user.click(await within(upper).findByRole("button", { name: "Record a decision" }));
		await user.click(await within(lower).findByRole("button", { name: "Record a decision" }));
		await user.type(within(upper).getByRole("textbox", { name: "Note" }), "We will check.");
		await user.type(within(lower).getByRole("textbox", { name: "Note" }), "We will draw it.");
		await user.click(within(upper).getByRole("button", { name: "Record" }));

		await screen.findByText("Team decisions could not load", {}, ROUTE_RENDER_WAIT);
		const waiting = within(lower).getByRole("button", { name: "Record" });
		await waitFor(() => expect(waiting.getAttribute("aria-disabled")).toBe("true"));
		expect(waitReason(waiting)).toBe(
			"The team’s decisions could not load. Retry them, then record yours.",
		);
		await user.click(await screen.findByRole("button", { name: "Retry" }));

		await waitFor(
			() =>
				expect(
					within(lower).getByRole("button", { name: "Record" }).getAttribute("aria-disabled"),
				).not.toBe("true"),
			ROUTE_RENDER_WAIT,
		);
		await user.click(within(lower).getByRole("button", { name: "Record" }));
		await waitFor(() => expect(sent).toHaveLength(2), ROUTE_RENDER_WAIT);
		expect(sent[1]).toStrictEqual({
			problemId: PROBLEM_2,
			state: "OPEN",
			note: "We will draw it.",
			supersedes: RECORDED_2.id,
		});
	});
});

const VERSION = "*/workspaces/:workspaceSlug/team-projects/:teamProjectId/versions/:versionId";
const withdrawn = () => new HttpResponse(null, { status: 204 });

/** Serves the withdrawal with `answer`. Once it answered 204, the review reads as the server then sends it. */
function mockWithdrawal(answer: () => Response | Promise<Response>) {
	const sent: string[] = [];
	server.use(
		http.delete(VERSION, async ({ request }) => {
			sent.push(new URL(request.url).pathname);
			const response = await answer();
			if (response.status === 204) {
				const ended = summary(SECOND, 2, "2026-12-02T10:00:00Z", {
					contentState: "UNAVAILABLE",
					item: { ...second.item, title: undefined },
				});
				server.use(
					http.get(REVIEW, () => HttpResponse.json(detail(ended))),
					http.get(REVIEWS, () => HttpResponse.json({ content: [ended, first] })),
					http.get(`${REVIEW}/results`, notFound),
					http.get(DISCUSSION, notFound),
				);
			}
			return response;
		}),
	);
	return sent;
}

async function withdrawShownVersion(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: "Withdraw this version" }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("alertdialog", { name: "Withdraw version 2?" });
	await user.click(within(dialog).getByRole("button", { name: "Withdraw version" }));
}

describe("withdrawing the reviewed version", () => {
	// The server sends the same 204 for a version that a teammate had already withdrawn.
	it("says that the evidence is gone once the server answers 204, and never an empty review", async () => {
		const user = userEvent.setup();
		const answer = deferred<Response>();
		const sent = mockWithdrawal(async () => answer.promise);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		await screen.findByText("The map names one persona of two.", {}, ROUTE_RENDER_WAIT);

		await withdrawShownVersion(user);
		const pending = await screen.findByRole("button", { name: "Withdrawing…" });
		expect(pending.getAttribute("aria-disabled")).toBe("true");
		screen.getByText("The map names one persona of two.");

		const texts: string[] = [];
		const watch = new MutationObserver(() => {
			texts.push(document.body.textContent);
		});
		watch.observe(document.body, { childList: true, subtree: true, characterData: true });
		answer.resolve(withdrawn());

		await screen.findByText(/Evidence no longer available\. The observations/u);
		const heading = screen.getByRole("heading", { level: 1, name: "Version 2" });
		await waitFor(() => expect(document.activeElement).toBe(heading));
		const list = await screen.findByRole("list", { name: "Reviews" });
		expect(within(list).queryByText(/\u2068Journey map\u2069, version 2/u)).toBeNull();
		watch.disconnect();
		expect(screen.queryByRole("button", { name: "Withdraw this version" })).toBeNull();
		expect(document.body.textContent).not.toContain("The map names one persona of two.");
		expect(
			texts.filter((text) => /recorded no observations|We could not find this page/u.test(text)),
		).toStrictEqual([]);
		expect(sent).toStrictEqual([`/api/workspaces/acme/team-projects/${TEAM}/versions/v-2`]);
	});

	it("sends nothing when the member cancels", async () => {
		const user = userEvent.setup();
		const sent = mockWithdrawal(withdrawn);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await user.click(
			await screen.findByRole("button", { name: "Withdraw this version" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("button", { name: "Cancel" }));

		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(sent).toStrictEqual([]);
	});

	it.each([
		{
			cause: "a 409",
			answer: busy,
			text: "Another change is in progress, so the version was not withdrawn. Try again.",
		},
		{ cause: "a 403", answer: forbidden, text: "You cannot withdraw this version." },
		{
			cause: "a 500",
			answer: serverError,
			text: "We could not confirm the withdrawal. Try again.",
		},
	])("keeps the review and says why on $cause", async ({ answer, text }) => {
		const user = userEvent.setup();
		const sent = mockWithdrawal(answer);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await withdrawShownVersion(user);

		await screen.findByText(text, {}, ROUTE_RENDER_WAIT);
		screen.getByText("The map names one persona of two.");
		screen.getByRole("button", { name: "Withdraw this version" });
		expect(sent).toHaveLength(1);
	});

	it("shows the one not-found view on a 404", async () => {
		const user = userEvent.setup();
		mockWithdrawal(notFound);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await withdrawShownVersion(user);

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(document.body.textContent).not.toMatch(/Journey map|caregiver/u);
	});

	it("applies the answer only to the review it was sent from", async () => {
		const user = userEvent.setup();
		const answer = deferred<Response>();
		mockWithdrawal(async () => answer.promise);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await withdrawShownVersion(user);
		await user.click(screen.getByRole("link", { name: "\u2068Journey map\u2069, version 1" }));
		await screen.findByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 1" });
		answer.resolve(busy());

		await screen.findByRole("button", { name: "Withdraw this version" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(/was not withdrawn/u)).toBeNull();
	});
});

const QUESTIONS = `${DISCUSSION}/questions`;
const ADA = { accountId: 1, displayName: "Ada Lovelace", former: false, you: true };

const problem = (status: number, fields: Record<string, string> = {}) =>
	HttpResponse.json(
		{ type: "about:blank", title: "Problem", status, ...fields },
		{ status, headers: { "Content-Type": "application/problem+json" } },
	);

const askBody = z.object({ requestKey: z.string(), text: z.string() });
type AskBody = z.infer<typeof askBody>;

/** Answers each Ask with `answer` and keeps every body that it got. */
function mockAsk(answer: (body: AskBody) => Response | Promise<Response>) {
	const sent: AskBody[] = [];
	server.use(
		http.post(QUESTIONS, async ({ request }) => {
			const body = askBody.parse(await request.json());
			sent.push(body);
			return answer(body);
		}),
	);
	return sent;
}

/** The server's answer to an Ask: the stored question, waiting for its answer. */
const stored = ({ text }: AskBody) =>
	HttpResponse.json(
		{
			...memberEntry(9, text, ADA),
			member: { author: ADA, deleted: false, text, answerState: "WAITING" },
		} satisfies Wire<TeamEntry>,
		{ status: 202 },
	);

async function ask(user: ReturnType<typeof userEvent.setup>, region: HTMLElement, text: string) {
	const field = await within(region).findByRole(
		"textbox",
		{ name: "Your question" },
		ROUTE_RENDER_WAIT,
	);
	await user.clear(field);
	await user.click(field);
	await user.paste(text);
	await user.click(within(region).getByRole("button", { name: "Ask" }));
	return field;
}

describe("asking Hephaestus in the discussion", () => {
	it("says who reads the question before it is sent, and shows it at once after", async () => {
		const user = userEvent.setup();
		let readAgain: Deferred<void> | undefined;
		const sent = mockAsk((body) => {
			// The server's view after the Ask, held so that the question shows before the read again answers.
			readAgain = holdDiscussion([
				{
					...memberEntry(9, body.text, ADA),
					member: { author: ADA, deleted: false, text: body.text, answerState: "WAITING" },
				},
			]);
			return stored(body);
		});
		const region = await openDiscussion();

		await within(region).findByText(/also members who join later/u, {}, ROUTE_RENDER_WAIT);
		within(region).getByText(/even if you turned off AI in your settings/u);
		const field = await ask(user, region, "  Which part should we test first?  ");

		await within(region).findByText("Which part should we test first?", {}, ROUTE_RENDER_WAIT);
		expect(sent.map(({ text }) => text)).toStrictEqual(["Which part should we test first?"]);
		expect(sent[0]?.requestKey).toMatch(/^[0-9a-f-]{36}$/u);
		await waitFor(() => expect(field).toHaveProperty("value", ""));
		within(region).getByText(/Hephaestus has not answered yet/u);
		readAgain?.resolve();
	});

	it("reads the discussion again after a lost answer, so a question that was posted shows", async () => {
		const user = userEvent.setup();
		mockAsk((body) => {
			// The server stored the question, but its answer did not arrive.
			serve([
				{
					...memberEntry(9, body.text, ADA),
					member: { author: ADA, deleted: false, text: body.text, answerState: "WAITING" },
				},
			]);
			return problem(500);
		});
		const region = await openDiscussion();

		await ask(user, region, "Why did the lane fail?");

		await within(region).findByText(/Hephaestus has not answered yet/u, {}, ROUTE_RENDER_WAIT);
		within(region).getByText("We could not confirm that your question was posted. Try again.");
	});

	it("says why on 400 and keeps the text", async () => {
		const user = userEvent.setup();
		mockAsk(() => problem(400));
		const region = await openDiscussion();

		const field = await ask(user, region, "\u200B");

		await within(region).findByText(
			"Your question was not posted. Write it with letters or other characters that a reader can see.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(field).toHaveProperty("value", "\u200B");
	});

	it("sends the same request key after a lost answer, and a new one for changed text", async () => {
		const user = userEvent.setup();
		const sent = mockAsk(() => problem(500));
		const region = await openDiscussion();

		const field = await ask(user, region, "Why did the lane fail?");
		await within(region).findByText(
			"We could not confirm that your question was posted. Try again.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(field).toHaveProperty("value", "Why did the lane fail?");
		await user.click(within(region).getByRole("button", { name: "Ask" }));
		await waitFor(() => expect(sent).toHaveLength(2));
		await ask(user, region, "Why did the second lane fail?");
		await waitFor(() => expect(sent).toHaveLength(3));

		const [firstKey, secondKey, thirdKey] = sent.map(({ requestKey }) => requestKey);
		expect(secondKey).toBe(firstKey);
		expect(thirdKey).not.toBe(firstKey);
	});

	it("shows the server's own sentence on 429 and keeps the text", async () => {
		const user = userEvent.setup();
		mockAsk(() => problem(429, { detail: "Wait for the answers to your earlier questions." }));
		const region = await openDiscussion();

		const field = await ask(user, region, "And the second lane?");

		await within(region).findByText(
			"Wait for the answers to your earlier questions.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(field).toHaveProperty("value", "And the second lane?");
	});

	it("keeps the page and the text when the server refuses with 404", async () => {
		const user = userEvent.setup();
		mockAsk(notFound);
		const region = await openDiscussion();

		const field = await ask(user, region, "Is the caregiver lane done?");

		await within(region).findByText(/Your question was not posted/u, {}, ROUTE_RENDER_WAIT);
		expect(field).toHaveProperty("value", "Is the caregiver lane done?");
		screen.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" });
	});

	it("counts characters as the server does, so an emoji is one", async () => {
		const user = userEvent.setup();
		const sent = mockAsk(stored);
		const region = await openDiscussion();

		await ask(user, region, `${"a".repeat(3999)}😀`);
		await waitFor(() => expect(sent).toHaveLength(1));
		await ask(user, region, `${"a".repeat(4000)}😀`);

		await within(region).findByText(
			"4,001 of 4,000 characters. Shorten your question.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(sent).toHaveLength(1);
	});

	it("offers no question in a review without a discussion", async () => {
		server.use(http.get(DISCUSSION, () => HttpResponse.json({ entries: { content: [] } })));

		const region = await openDiscussion();

		await within(region).findByText("No messages in this review yet.", {}, ROUTE_RENDER_WAIT);
		expect(within(region).queryByRole("textbox", { name: "Your question" })).toBeNull();
	});

	it("reads the discussion again while a question waits, and stops once it has its answer", async ({
		onTestFinished,
	}) => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		const waiting = {
			...memberEntry(2, "What about the lane?", ADA),
			member: { author: ADA, deleted: false, text: "What about the lane?", answerState: "WAITING" },
		} satisfies Wire<TeamEntry>;
		serve([waiting]);
		const region = await openDiscussion();
		await within(region).findByText(/Hephaestus has not answered yet/u, {}, ROUTE_RENDER_WAIT);
		serve([
			{ ...waiting, member: { ...waiting.member, answerState: undefined } },
			mentorEntry(3, "ANSWER", { body: "Test the lane with a caregiver." }),
		]);

		await vi.advanceTimersByTimeAsync(WAITING_QUESTION_REFRESH_MS);

		await within(region).findByText("Test the lane with a caregiver.", {}, ROUTE_RENDER_WAIT);
		expect(within(region).queryByText(/Hephaestus has not answered yet/u)).toBeNull();
		const answered = reads.length;
		await vi.advanceTimersByTimeAsync(3 * WAITING_QUESTION_REFRESH_MS);
		expect(reads).toHaveLength(answered);
	});

	it("says that no answer comes for a question that Hephaestus did not answer", async () => {
		serve([
			{
				...memberEntry(2, "What about the lane?", TURING),
				member: {
					author: TURING,
					deleted: false,
					text: "What about the lane?",
					answerState: "NOT_ANSWERED",
				},
			},
		]);

		const region = await openDiscussion();

		await within(region).findByText(
			"Hephaestus did not answer this question.",
			{},
			ROUTE_RENDER_WAIT,
		);
	});
});

function mockTakeBack(answer: () => Response) {
	const sent: string[] = [];
	server.use(
		http.delete(`${QUESTIONS}/:messageId`, ({ params }) => {
			sent.push(String(params.messageId));
			return answer();
		}),
	);
	return sent;
}

/**
 * Serves the discussion only when the test releases it, so a test sees what the page shows before its read again
 * answers.
 */
function holdDiscussion(entries: Wire<TeamEntry>[]) {
	const release = deferred();
	server.use(
		http.get(DISCUSSION, async ({ params }) => {
			reads.push(`discussion ${String(params.reviewId)}`);
			await release.promise;
			return HttpResponse.json(discussion(entries));
		}),
	);
	return release;
}

async function takeBack(user: ReturnType<typeof userEvent.setup>, region: HTMLElement) {
	await user.click(
		await within(region).findByRole("button", { name: "Take back" }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("alertdialog", { name: "Take back your question?" });
	await user.click(within(dialog).getByRole("button", { name: "Take back question" }));
}

describe("taking back a question", () => {
	const own = memberEntry(2, "Did we test the lane?", ADA);
	const theirs = memberEntry(3, "Which lane first?", TURING);

	it("offers it only on the reader's own question", async () => {
		serve([own, theirs]);

		const region = await openDiscussion();

		await within(region).findByText("Which lane first?", {}, ROUTE_RENDER_WAIT);
		expect(within(region).getAllByRole("button", { name: "Take back" })).toHaveLength(1);
	});

	it("removes the question at once after the member confirms, and reads the discussion again", async () => {
		const user = userEvent.setup();
		serve([own]);
		const sent = mockTakeBack(() => new HttpResponse(null, { status: 204 }));
		const region = await openDiscussion();
		await within(region).findByText("Did we test the lane?", {}, ROUTE_RENDER_WAIT);
		const before = reads.length;
		// The server's view after the take-back, held so that the removal shows before the read again answers.
		const readAgain = holdDiscussion([{ ...own, member: { deleted: true } }]);

		await takeBack(user, region);

		await within(region).findByText("This message was removed", {}, ROUTE_RENDER_WAIT);
		expect(within(region).queryByText("Did we test the lane?")).toBeNull();
		expect(sent).toStrictEqual([own.id]);
		await waitFor(() => expect(reads.length).toBeGreaterThan(before));
		readAgain.resolve();
	});

	it("sends nothing when the member cancels", async () => {
		const user = userEvent.setup();
		serve([own]);
		const sent = mockTakeBack(() => new HttpResponse(null, { status: 204 }));
		const region = await openDiscussion();

		await user.click(
			await within(region).findByRole("button", { name: "Take back" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog", { name: "Take back your question?" });
		await user.click(within(dialog).getByRole("button", { name: "Cancel" }));

		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		within(region).getByText("Did we test the lane?");
		expect(sent).toStrictEqual([]);
	});

	it("shows the question as removed on 503 journal-pending, with no error", async () => {
		const user = userEvent.setup();
		serve([own]);
		mockTakeBack(() =>
			problem(503, {
				type: "https://docs.hephaestus.build/contributor/api-error-handling#journal-pending",
			}),
		);
		const region = await openDiscussion();
		await within(region).findByText("Did we test the lane?", {}, ROUTE_RENDER_WAIT);
		const readAgain = holdDiscussion([{ ...own, member: { deleted: true } }]);

		await takeBack(user, region);

		await within(region).findByText("This message was removed", {}, ROUTE_RENDER_WAIT);
		expect(within(region).queryByText("Did we test the lane?")).toBeNull();
		expect(within(region).queryByText(/could not confirm/u)).toBeNull();
		readAgain.resolve();
	});

	it("makes no claim on a 503 that is not journal-pending", async () => {
		const user = userEvent.setup();
		serve([own]);
		mockTakeBack(() => problem(503));
		const region = await openDiscussion();
		await within(region).findByText("Did we test the lane?", {}, ROUTE_RENDER_WAIT);
		const readAgain = holdDiscussion([own]);

		await takeBack(user, region);

		await within(region).findByText(
			"We could not confirm that your question was taken back. Try again.",
			{},
			ROUTE_RENDER_WAIT,
		);
		within(region).getByText("Did we test the lane?");
		readAgain.resolve();
	});

	it("reads the discussion again on 404 and shows no error", async () => {
		const user = userEvent.setup();
		serve([own]);
		mockTakeBack(notFound);
		const region = await openDiscussion();
		await within(region).findByText("Did we test the lane?", {}, ROUTE_RENDER_WAIT);
		serve([{ ...own, member: { deleted: true } }]);

		await takeBack(user, region);

		await within(region).findByText("This message was removed", {}, ROUTE_RENDER_WAIT);
		expect(within(region).queryByText(/could not confirm/u)).toBeNull();
	});

	it("makes no claim about the question when no answer arrives", async () => {
		const user = userEvent.setup();
		serve([own]);
		mockTakeBack(() => problem(500));
		const region = await openDiscussion();

		await takeBack(user, region);

		await within(region).findByText(
			"We could not confirm that your question was taken back. Try again.",
			{},
			ROUTE_RENDER_WAIT,
		);
		within(region).getByText("Did we test the lane?");
	});
});

const OPTION_ONE = "Verify the current step-free route to the return point.";
const OPTION_TWO = "Compare another return point that has a documented route.";
const OPTIONS = [
	{ id: "0d000000-0000-4000-8000-000000000001", text: OPTION_ONE },
	{ id: "0d000000-0000-4000-8000-000000000002", text: OPTION_TWO },
];
const OPTION_TEXTS = [OPTION_ONE, OPTION_TWO, ...OPTIONS.map(({ id }) => id)];

/** Hephaestus's feedback, with a choice for the team on one problem. */
const decisionBody = z.strictObject({ note: z.string(), problemId: z.string(), state: z.string() });

function choiceEntry(problemId = PROBLEM) {
	return mentorEntry(1, "REVIEW_FEEDBACK", {
		choicePoint: {
			problemId,
			options: OPTIONS,
			citations: [
				{
					observationId: observation.id,
					available: true,
					anchor: {
						versionId: "v-2",
						versionSequence: 2,
						snapshotId: "0e000000-0000-4000-8000-000000000001",
						elementId: "12:40",
						label: "Students × Define",
					},
				},
			],
		},
	});
}

/** The options of a choice, not its cited places. */
const optionsOf = (choice: HTMLElement) =>
	[...choice.querySelectorAll(":scope > ul > li")].map((item) => item.textContent);

async function openChoice() {
	renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
	return screen.findByRole("region", { name: "A choice for the team" }, ROUTE_RENDER_WAIT);
}

describe("the choice that Hephaestus offers the team", () => {
	it("shows its options and its cited places under the message of Hephaestus", async () => {
		serve([choiceEntry()]);
		const choice = await openChoice();

		const message = choice.closest("[role=listitem]");
		expect(message?.textContent).toContain("Hephaestus wrote this.");
		expect(optionsOf(choice)).toStrictEqual([OPTION_ONE, OPTION_TWO]);
		const places = within(choice).getByRole("group", { name: "Cited in the work" });
		expect(places.textContent).toContain("Students × Define in version 2");
		within(choice).getByText(
			"Hephaestus proposes these options. A member records the team’s decision.",
		);
	});

	it("shows no choice under a message that has none", async () => {
		serve([mentorEntry(1, "REVIEW_FEEDBACK")]);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByText("Hephaestus wrote this.", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("region", { name: "A choice for the team" })).toBeNull();
	});

	it("opens the form of its problem with the prompt, and puts no option in the note or the request", async () => {
		const user = userEvent.setup();
		serve([choiceEntry()]);
		const bodies: string[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([]), { once: true }),
			http.get(DECISIONS, () => HttpResponse.json([RECORDED]), { once: true }),
			http.post(
				DECISIONS,
				async ({ request }) => {
					bodies.push(await request.text());
					return HttpResponse.json(RECORDED, { status: 201 });
				},
				{ once: true },
			),
		);
		const choice = await openChoice();
		expect(screen.queryByRole("form", { name: "Record a team decision" })).toBeNull();

		await user.click(await within(choice).findByRole("button", { name: "Record a decision" }));

		const form = await screen.findByRole("form", { name: "Record a team decision" });
		// The form is the problem's own, under the problem, and focus moves to that problem.
		expect(form.closest("li")?.textContent).toContain("The caregiver has no lane.");
		expect(document.activeElement?.textContent).toBe("The caregiver has no lane.");
		const note = within(form).getByRole("textbox", { name: "Note" });
		expect(note.getAttribute("placeholder")).toBe(
			"What will you try, why, and what would you look for in the next version?",
		);
		within(form).getByRole("button", { name: "Use the template" });
		expect(note).toHaveProperty("value", "");
		await user.click(within(form).getByRole("button", { name: "Use the template" }));
		await user.type(note, "We will check the route.");
		await user.click(within(form).getByRole("radio", { name: /^Acted on/u }));
		expect(bodies).toStrictEqual([]);
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await waitFor(() => expect(bodies).toHaveLength(1), ROUTE_RENDER_WAIT);
		for (const text of OPTION_TEXTS) {
			expect(note).not.toHaveProperty("value", expect.stringContaining(text));
			expect(bodies[0]).not.toContain(text);
		}
		// Only the member's choices travel: no option, and no id of one.
		decisionBody.parse(JSON.parse(bodies.join("")));
	});

	it("sends the problem of the choice and the decision that the page shows", async () => {
		const user = userEvent.setup();
		serve([choiceEntry()]);
		const sent: unknown[] = [];
		server.use(
			http.get(DECISIONS, () => HttpResponse.json([RECORDED])),
			http.post(
				DECISIONS,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(NEWER, { status: 201 });
				},
				{ once: true },
			),
		);
		const choice = await openChoice();

		await user.click(await within(choice).findByRole("button", { name: "Record a decision" }));
		const form = await screen.findByRole("form", { name: "Record a team decision" });
		// The form starts on the state that the team's decision has, and names it as the one it replaces.
		expect(
			within(form)
				.getByRole("radio", { name: /^Acted on/u })
				.getAttribute("aria-checked"),
		).toBe("true");
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "Version 2 has a lane.");
		await user.click(within(form).getByRole("button", { name: "Record" }));

		await waitFor(() => expect(sent).toHaveLength(1), ROUTE_RENDER_WAIT);
		expect(sent[0]).toStrictEqual({
			problemId: PROBLEM,
			state: "ACTED_ON",
			note: "Version 2 has a lane.",
			supersedes: RECORDED.id,
		});
	});

	it("keeps the words of a form that is already open", async () => {
		const user = userEvent.setup();
		serve([choiceEntry()]);
		const choice = await openChoice();
		await user.click(await within(choice).findByRole("button", { name: "Record a decision" }));
		const form = await screen.findByRole("form", { name: "Record a team decision" });
		await user.type(within(form).getByRole("textbox", { name: "Note" }), "Our own words.");

		await user.click(within(choice).getByRole("button", { name: "Record a decision" }));

		expect(within(form).getByRole("textbox", { name: "Note" })).toHaveProperty(
			"value",
			"Our own words.",
		);
	});

	it("shows no button while the decisions of its problem are read, then shows it", async () => {
		serve([choiceEntry()]);
		const answer = deferred<Response>();
		let asked = false;
		server.use(
			decisionsOf(
				new Map([
					[
						PROBLEM,
						async () => {
							asked = true;
							return answer.promise;
						},
					],
				]),
			),
		);
		const choice = await openChoice();
		await waitFor(() => expect(asked).toBe(true), ROUTE_RENDER_WAIT);
		await nextFrame();

		// A press would seed a form that the page cannot yet fill with the decision it replaces.
		expect(optionsOf(choice)).toStrictEqual([OPTION_ONE, OPTION_TWO]);
		expect(within(choice).queryByRole("button")).toBeNull();

		answer.resolve(HttpResponse.json([RECORDED]));
		await within(choice).findByRole("button", { name: "Record a decision" }, ROUTE_RENDER_WAIT);
	});

	it("shows no button until the page knows the team's name, then shows it", async () => {
		serve([choiceEntry()]);
		const team = deferred();
		server.use(
			http.get(TEAM_PROJECT, async () => {
				await team.promise;
				return HttpResponse.json({ id: TEAM, name: "Wayfinding", members: [] });
			}),
		);
		const choice = await openChoice();
		// The decisions answered, and the form still has no team to name.
		await waitFor(() => expect(reads).toContain("decisions"), ROUTE_RENDER_WAIT);
		await nextFrame();
		expect(within(choice).queryByRole("button")).toBeNull();

		team.resolve();
		await within(choice).findByRole("button", { name: "Record a decision" }, ROUTE_RENDER_WAIT);
	});

	it("shows its options and no button for a problem that the page does not list", async () => {
		serve([choiceEntry("0c000000-0000-4000-8000-0000000000ff")]);
		const choice = await openChoice();

		expect(optionsOf(choice)).toStrictEqual([OPTION_ONE, OPTION_TWO]);
		expect(within(choice).queryByRole("button")).toBeNull();
	});

	it("shows its options and no button for a problem that the server will not show", async () => {
		serve([choiceEntry()]);
		server.use(decisionsOf(new Map([[PROBLEM, notFound]])));
		const choice = await openChoice();

		await screen.findByText(
			"Hephaestus cannot show decisions for this problem.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(optionsOf(choice)).toStrictEqual([OPTION_ONE, OPTION_TWO]);
		expect(within(choice).queryByRole("button")).toBeNull();
	});

	it.each([
		{
			cause: "the reader may not read the discussion",
			setup: () => server.use(http.get(DISCUSSION, notFound)),
		},
		{
			cause: "the reader may not read the review",
			setup: () => server.use(http.get(REVIEW, notFound)),
		},
		{
			cause: "the review is of another team project",
			setup: () => server.use(http.get(REVIEW, () => HttpResponse.json(detail(elsewhere)))),
		},
	])("gives a reader the same not-found view, with no choice, when $cause", async ({ setup }) => {
		serve([choiceEntry()]);
		setup();
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("region", { name: "A choice for the team" })).toBeNull();
		for (const text of [...OPTION_TEXTS, "Hephaestus wrote this."]) {
			expect(document.body.textContent).not.toContain(text);
		}
	});
});
