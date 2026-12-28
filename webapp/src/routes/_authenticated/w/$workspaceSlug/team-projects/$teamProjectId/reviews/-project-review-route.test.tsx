import { focusManager, type QueryClient, type QueryKey } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { z } from "zod";

import {
	compareTeamReviewQueryKey,
	getTeamDiscussionInfiniteQueryKey,
	getTeamProjectQueryKey,
	getTeamReviewFileCoverageQueryKey,
	getTeamReviewQueryKey,
	listTeamDecisionsQueryKey,
	listTeamReviewResultsInfiniteQueryKey,
	listTeamReviewsInfiniteQueryKey,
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
import { formatDateTime, type Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { deferred, nextFrame } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { type Answer, failed, never, ok, serve } from "@/test/serve";

import { WAITING_QUESTION_REFRESH_MS } from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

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
		feedbackAfterReview: null,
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
		live: { cursor: "cursor", status: review.status, stopping: false, practices: [] },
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
	notRead: "Hidden layers were not read.",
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
	notRead: null,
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

beforeEach(() => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspace(true))),
		// No conversation yet: the header's conversation entry reads it on a workspace page.
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
	);
});

const notFound = failed(404);
const gone = failed(410);
const serverError = failed(500);
const forbidden = failed(403);
/** The 409 for a request that met another change in progress: no problem type, and the same request can succeed. */
const busy = failed(409);
/** The 409 for a Record that names a decision that is no longer the current one. */
const conflict = failed(409, { type: problemType("changed-since-shown") });
const removed: Answer = () => new HttpResponse(null, { status: 204 });

const TEAM_ADDRESS = `*/workspaces/acme/team-projects/${TEAM}`;
const DECISIONS = `${TEAM_ADDRESS}/decisions`;
const QUESTIONS = `*/workspaces/acme/reviews/${SECOND}/discussion/questions`;

/** What the server answers for one review whose content is shown, and for its team. */
function servePage(review: Wire<ReviewSummary> = second) {
	const address = `*/workspaces/acme/reviews/${review.id}`;
	return {
		reviews: serve("get", `${TEAM_ADDRESS}/reviews`, ok({ content: [open, second, first] })),
		review: serve("get", address, ok(detail(review))),
		results: serve("get", `${address}/results`, ok({ content: [observation] })),
		comparison: serve("get", `${address}/compare`, ok(comparison("FIRST_REVIEW"))),
		discussion: serve("get", `${address}/discussion`, ok(discussion([]))),
		coverage: serve("get", `${TEAM_ADDRESS}/reviews/${review.id}/coverage`, ok(fileCoverage)),
		decisions: serve("get", DECISIONS, ok([])),
		team: serve(
			"get",
			TEAM_ADDRESS,
			ok({ id: TEAM, name: "Wayfinding", members: [] } satisfies TeamProjectView),
		),
	};
}

type ServedPage = ReturnType<typeof servePage>;

/** The name of each read that the page sent, sorted. */
const readsOf = (page: ServedPage) =>
	Object.entries(page)
		.flatMap(([name, { requests }]) => requests.map(() => name))
		.sort((a, b) => a.localeCompare(b));

const cursorsOf = ({ requests }: ServedPage["reviews"]) =>
	requests.map(({ url }) => url.searchParams.get("cursor"));

const problemIdsOf = ({ requests }: ServedPage["decisions"]) =>
	requests.map(({ url }) => url.searchParams.get("problemId"));

/** Answers the first page, or the next page to a request with the cursor. */
const pages =
	(firstPage: Answer, nextPage: Answer): Answer =>
	async (request) =>
		new URL(request.url).searchParams.get("cursor") === "next"
			? nextPage(request)
			: firstPage(request);

/** Answers after the test releases it. */
const held =
	(release: Promise<unknown>, answer: Answer): Answer =>
	async (request) => {
		await release;
		return answer(request);
	};

const reviewPath = { workspaceSlug: "acme", reviewId: SECOND };
const teamPath = { workspaceSlug: "acme", teamProjectId: TEAM };
const KEYS = {
	reviews: listTeamReviewsInfiniteQueryKey({ path: teamPath }),
	review: getTeamReviewQueryKey({ path: reviewPath }),
	results: listTeamReviewResultsInfiniteQueryKey({ path: reviewPath }),
	comparison: compareTeamReviewQueryKey({ path: reviewPath }),
	discussion: getTeamDiscussionInfiniteQueryKey({ path: reviewPath }),
	coverage: getTeamReviewFileCoverageQueryKey({ path: { ...teamPath, reviewId: SECOND } }),
	decisions: listTeamDecisionsQueryKey({ path: teamPath }),
	team: getTeamProjectQueryKey({ path: { workspaceSlug: "acme", teamId: TEAM } }),
} satisfies Record<keyof ServedPage, QueryKey>;

const stateOf = (queryClient: QueryClient, queryKey: QueryKey) =>
	queryClient.getQueryCache().find({ queryKey, exact: false })?.state;

/** Reads again through the generated key, as a returning member does. */
async function reread(queryClient: QueryClient, queryKey: QueryKey) {
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey });
	});
}

type User = ReturnType<typeof userEvent.setup>;

/** Puts the text in at once, because each typed key renders the whole page. */
async function fill(user: User, field: HTMLElement, text: string) {
	await user.clear(field);
	await user.click(field);
	await user.paste(text);
}

const title = (version: number) => `\u2068Journey map\u2069, version ${version}`;
const GONE = "Evidence no longer available";
const REVIEW_GONE = /Evidence no longer available\. The observations/u;

const findTitle = async (name: string) =>
	screen.findByRole("heading", { level: 1, name }, ROUTE_RENDER_WAIT);
const findRegion = async (name: string) => screen.findByRole("region", { name }, ROUTE_RENDER_WAIT);
const findNotFound = async () =>
	screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
const notFoundShown = () => screen.queryByRole("heading", { name: "We could not find this page" });

/** The not-found view says nothing about the review. */
function expectNothingOfTheReview() {
	expect(document.body.textContent).not.toMatch(/Journey map|caregiver/u);
	const { practiceName } = observation;
	for (const text of [
		...OPTION_TEXTS,
		"Hephaestus wrote this.",
		practiceName,
		laterObservation.practiceName,
	]) {
		expect(document.body.textContent).not.toContain(text);
	}
}

const OPTION_ONE = "Verify the current step-free route to the return point.";
const OPTION_TWO = "Compare another return point that has a documented route.";
const OPTIONS = [
	{ id: "0d000000-0000-4000-8000-000000000001", text: OPTION_ONE },
	{ id: "0d000000-0000-4000-8000-000000000002", text: OPTION_TWO },
];
const OPTION_TEXTS = [OPTION_ONE, OPTION_TWO, ...OPTIONS.map(({ id }) => id)];

const PROBLEM = "0c000000-0000-4000-8000-000000000001";
const PROBLEM_SUMMARY = "The caregiver has no lane.";

/** Hephaestus's feedback, with a choice for the team on one problem. */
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

describe("the list of the team's reviews", () => {
	it("opens the newest sealed review once every page is read, and drops the open one", async () => {
		const page = servePage();
		page.reviews.answer = ok({ content: [open] });
		const { queryClient, router } = renderRouteAtWithRouter(PAGE);
		await screen.findByRole("heading", { name: "No reviews yet" }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: "Back to the team" }).getAttribute("href")).toBe(
			`/w/acme/team-projects/${TEAM}`,
		);

		const nextPage = deferred();
		page.reviews.answer = pages(
			ok({ content: [open, first], nextCursor: "next" }),
			held(nextPage.promise, ok({ content: [second] })),
		);
		await reread(queryClient, KEYS.reviews);
		await waitFor(() => expect(cursorsOf(page.reviews).at(-1)).toBe("next"));
		await nextFrame();
		expect(router.state.location.pathname).toBe(PAGE);
		expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull();
		expect(screen.queryByRole("heading", { name: "No reviews yet" })).toBeNull();

		nextPage.resolve();
		await findTitle(title(2));
		expect(router.state.location.pathname).toBe(`${PAGE}/${SECOND}`);
		expect(
			within(screen.getByRole("list", { name: "Reviews" }))
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toStrictEqual([title(2), title(1)]);
	});
});

const anchor = {
	elementId: "e1000000-0000-4000-8000-000000000001",
	label: "Journey lanes",
	snapshotId: "5a000000-0000-4000-8000-000000000001",
	versionId: "v-2",
	versionNumber: 2,
} satisfies Wire<ReviewAnchor>;

describe("the project review page", () => {
	it("opens the observation that a link names, with the places it cites, and says what changed since the last review", async ({
		onTestFinished,
	}) => {
		const scrolledTo: string[] = [];
		const scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
			this: Element,
		) {
			scrolledTo.push(this.id);
		});
		onTestFinished(() => scroll.mockRestore());
		const page = servePage();
		const cited = {
			...observation,
			anchors: [
				anchor,
				{ ...anchor, label: null, snapshotId: null },
				{ ...anchor, label: null },
				{ ...anchor, label: "A former label", snapshotId: null },
			],
		};
		page.results.answer = pages(
			ok({ content: [cited], nextCursor: "next" }),
			ok({ content: [laterObservation] }),
		);
		const { queryClient } = renderRouteAtWithRouter(
			`${PAGE}/${SECOND}#observation-${laterObservation.id}`,
		);

		const later = await screen.findByRole(
			"heading",
			{ name: laterObservation.practiceName },
			ROUTE_RENDER_WAIT,
		);
		expect(later.closest("li")?.id).toBe(`observation-${laterObservation.id}`);
		await waitFor(() => expect(scrolledTo).toContain(`observation-${laterObservation.id}`));
		expect(cursorsOf(page.results)).toStrictEqual([null, "next"]);
		const main = within(screen.getByRole("main"));
		main.getByText(PROBLEM_SUMMARY);
		main.getByText("The map names one persona of two.");
		main.getByText("Hidden layers were not read.");
		expect(
			main.getByRole("link", { name: "See what this review covered" }).getAttribute("href"),
		).toBe(COVERAGE_PAGE);
		expect(screen.getByRole("link", { name: "Back to the team" }).getAttribute("href")).toBe(
			`/w/acme/team-projects/${TEAM}`,
		);

		// One group: the later observation cites nothing.
		const places = main.getByRole("group", { name: "Cited in the work" });
		expect(places.closest("li")?.id).toBe(`observation-${observation.id}`);
		expect(
			within(places)
				.getAllByRole("listitem")
				.map((place) => place.textContent),
		).toStrictEqual([
			"Journey lanes in version 2",
			"No longer available",
			"No longer available",
			"No longer available",
		]);
		// The only link: a place without a label or a snapshot has none.
		const link = within(places).getByRole("link");
		const target = new URL(String(link.getAttribute("href")), "https://hephaestus.test");
		expect(target.pathname).toBe(`/w/acme/team-projects/${TEAM}/versions/${anchor.versionId}`);
		expect(target.searchParams.get("element")).toBe(`${anchor.snapshotId}:${anchor.elementId}`);

		const changes = within(await findRegion("What changed since the last review"));
		await changes.findByText("This is the first review of this work.");
		const compared = ok(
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
				{
					priorProblemId: null,
					problem: {
						...NEW_PROBLEM,
						id: "0c000000-0000-4000-8000-000000000003",
						evidenceHidden: true,
						summary: "Evidence hidden",
					},
					state: "NEW",
				},
			]),
		);
		for (const notCompared of [
			ok(comparison("NOT_COMPARABLE")),
			ok(comparison("SOMETHING_NEW")),
			notFound,
		]) {
			page.comparison.answer = compared;
			await reread(queryClient, KEYS.comparison);
			await changes.findByRole("heading", { name: "New in this review (2)" });
			changes.getByText(PROBLEM_SUMMARY, { exact: false });
			changes.getByRole("heading", { name: "Not recorded in this review (1)" });
			changes.getByText("The second persona has no name.", { exact: false });
			changes.getByText("Details hidden", { exact: false });
			expect(changes.queryByText("Evidence hidden", { exact: false })).toBeNull();

			page.comparison.answer = notCompared;
			await reread(queryClient, KEYS.comparison);
			await changes.findByText("This review cannot be compared with the last review.");
		}
		screen.getByRole("heading", { level: 1, name: title(2) });
		main.getByText(PROBLEM_SUMMARY);

		page.results.answer = ok({
			content: [
				{ ...observation, summary: null, withheld: true, problems: [] },
				{ ...laterObservation, summary: null, withheld: false },
			],
		});
		await reread(queryClient, KEYS.results);
		const withheld = await screen.findByText(
			"This observation is withheld because its sources may not be used here.",
		);
		expect(withheld.closest("li")?.id).toBe(`observation-${observation.id}`);
		expect(screen.getByText("This observation has no summary.").closest("li")?.id).toBe(
			`observation-${laterObservation.id}`,
		);

		page.review.answer = ok(detail({ ...second, item: { ...second.item, title: undefined } }));
		await reread(queryClient, KEYS.review);
		await findTitle("Submitted work, version 2");
	});

	it("shows and reads nothing of a review whose content state it does not know", async () => {
		const page = servePage(summary(SECOND, 2, "2026-12-02T10:00:00Z", { contentState: "NEW" }));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await findTitle("Version 2");
		screen.getByText(REVIEW_GONE);
		for (const name of [
			"Observations",
			"What changed since the last review",
			"Team decisions",
			"Discussion",
		]) {
			expect(screen.queryByRole("heading", { name })).toBeNull();
		}
		expect(screen.queryByRole("button", { name: /^Record|^Withdraw/u })).toBeNull();
		await nextFrame();
		expect(readsOf(page)).toStrictEqual(["review", "reviews"]);
	});

	it("opens what a sealed review covered, scoped to its team project, until the server shows it no more", async () => {
		const page = servePage();
		const { queryClient } = renderRouteAtWithRouter(COVERAGE_PAGE);

		await findTitle("What this review covered");
		await screen.findByRole("heading", { name: "The reviewed version" }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: "Back to the review" }).getAttribute("href")).toBe(
			`${PAGE}/${SECOND}`,
		);
		const covered = { name: laterObservation.practiceName };
		expect(screen.getByRole("link", covered).getAttribute("href")).toBe(
			`${PAGE}/${SECOND}#observation-${laterObservation.id}`,
		);
		expect(readsOf(page)).toStrictEqual(["coverage", "review"]);

		page.coverage.answer = ok({ ...fileCoverage, contentState: "HIDDEN" });
		await reread(queryClient, KEYS.coverage);
		await screen.findByText(GONE);
		expect(screen.queryByRole("link", covered)).toBeNull();

		page.coverage.answer = notFound;
		await reread(queryClient, KEYS.coverage);
		await findNotFound();
		expectNothingOfTheReview();
		expect(screen.queryByText(GONE)).toBeNull();
	});
});

/** Both panels show their skeleton: the page claims nothing about the evidence or the discussion yet. */
function expectBothPanelsLoading() {
	for (const name of ["Observations", "Discussion"]) {
		const panel = screen.getByRole("region", { name });
		expect(panel.querySelector('[data-slot="skeleton"]'), name).not.toBeNull();
	}
	expect(screen.queryByText("A message that was cached.")).toBeNull();
	expect(screen.queryByText(GONE)).toBeNull();
}

const cached = memberEntry(1, "A message that was cached.", TURING);

describe("the reviewed work ends", () => {
	it("says that the evidence is gone only after the discussion answers, and shows the not-found view when it answers 404", async () => {
		const page = servePage();
		page.results.answer = gone;
		const firstRead = deferred();
		page.discussion.answer = held(firstRead.promise, ok(discussion([cached])));
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		await waitFor(
			() => expect(stateOf(queryClient, KEYS.results)?.status).toBe("error"),
			ROUTE_RENDER_WAIT,
		);
		await waitFor(expectBothPanelsLoading);

		firstRead.resolve();
		await within(await findRegion("Observations")).findByText(GONE);
		await within(await findRegion("Discussion")).findByText("A message that was cached.");

		// The page keeps the messages that it read, and does not show them while it reads again.
		const secondRead = deferred();
		page.discussion.answer = held(secondRead.promise, notFound);
		void queryClient.invalidateQueries({ queryKey: KEYS.discussion });
		await waitFor(expectBothPanelsLoading);
		secondRead.resolve();
		await findNotFound();
		expect(screen.queryByText(GONE)).toBeNull();

		// The discussion is read no more and keeps its 404, which says nothing about a review that ended.
		page.review.answer = ok(
			detail(summary(SECOND, 2, "2026-12-02T10:00:00Z", { contentState: "HIDDEN" })),
		);
		await reread(queryClient, KEYS.review);
		await screen.findByText(REVIEW_GONE);
		expect(notFoundShown()).toBeNull();
	});

	it("waits through a discussion retry that the hidden tab pauses, then shows the not-found view", async () => {
		const page = servePage();
		page.discussion.answer = ok(discussion([cached]));
		const { queryClient } = renderRouteAtWithRouter(
			`${PAGE}/${SECOND}`,
			testQueryClient({ retry: retryQuery }),
		);
		const region = await findRegion("Discussion");
		await within(region).findByText("A message that was cached.", {}, ROUTE_RENDER_WAIT);

		// A retryable 500 first, then the 404 that the ended work gives once the tab is back.
		page.results.answer = gone;
		page.discussion.answer = async (request) => {
			page.discussion.answer = notFound;
			return serverError(request);
		};
		const before = page.discussion.requests.length;
		focusManager.setFocused(false);
		try {
			void queryClient.invalidateQueries();
			await waitFor(() =>
				expect(stateOf(queryClient, KEYS.discussion)?.fetchStatus).toBe("paused"),
			);
			await waitFor(() => expect(stateOf(queryClient, KEYS.results)?.status).toBe("error"));
			expect(page.discussion.requests).toHaveLength(before + 1);
			await waitFor(expectBothPanelsLoading);
		} finally {
			focusManager.setFocused(undefined);
		}

		await findNotFound();
		expect(page.discussion.requests).toHaveLength(before + 2);
		expect(screen.queryByText(GONE)).toBeNull();
	});
});

/** Each message of the discussion. */
const messagesIn = (region: HTMLElement) => within(region).getAllByRole("listitem");

function messageAt(region: HTMLElement, index: number) {
	const message = messagesIn(region)[index];
	if (message === undefined) {
		throw new Error(`The discussion has no message ${index}.`);
	}
	return within(message);
}

const HOPPER = { accountId: 3, displayName: "Grace Hopper", former: true, you: false };

describe("the review's discussion", () => {
	it("shows every page of it, oldest first, and keeps out what may not be shown", async () => {
		const user = userEvent.setup();
		const page = servePage();
		page.team.answer = ok({
			id: TEAM,
			name: "Wayfinding",
			members: [{ displayName: "Alan Turing" }, { displayName: "Grace Hopper" }],
		} satisfies TeamProjectView);
		page.discussion.answer = serverError;
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const region = await findRegion("Discussion");
		await within(region).findByText("The discussion could not load", {}, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { level: 1, name: title(2) });
		await screen.findByText(PROBLEM_SUMMARY, {}, ROUTE_RENDER_WAIT);

		page.discussion.answer = pages(
			ok(
				discussion(
					[
						mentorEntry(1, "REVIEW_FEEDBACK", { body: "The review found two open needs." }),
						memberEntry(2, "Which need do we take first?", TURING),
						mentorEntry(3, "ANSWER", { body: "Start with the caregiver." }),
						// The page cannot name the message of an entry with the wrong part, or with both parts.
						{ ...mentorEntry(4, "ANSWER", { body: "Skipped: an answer." }), kind: "MEMBER" },
						{ ...memberEntry(5, "Skipped: a question.", TURING), kind: "ANSWER" },
						{
							...mentorEntry(5, "ANSWER", { body: "Skipped: both." }),
							...memberEntry(5, "Skipped: both.", TURING),
						},
					],
					{ nextCursor: "next" },
				),
			),
			ok(
				discussion([
					{ ...memberEntry(6, "", TURING), member: { deleted: true } },
					memberEntry(7, "I wrote this before I left.", HOPPER),
					mentorEntry(8, "REVIEW_FEEDBACK", { status: "NOT_COMPOSED", body: undefined }),
					mentorEntry(9, "ANSWER", {
						status: "STALE",
						body: "Words that must not show.",
						citations: [
							{
								available: true,
								observationId: observation.id,
								anchor: {
									elementId: "e1",
									label: "A cited label",
									snapshotId: anchor.snapshotId,
									versionId: "v-2",
									versionSequence: 2,
								},
							},
						],
					}),
					{
						...memberEntry(10, "What about the lane?", TURING),
						member: {
							author: TURING,
							deleted: false,
							text: "What about the lane?",
							answerState: "NOT_ANSWERED",
						},
					},
				]),
			),
		);
		await user.click(within(region).getByRole("button", { name: "Retry" }));

		await within(region).findByText("What about the lane?");
		await waitFor(() => expect(document.activeElement?.textContent).toBe("Discussion"));
		expect(cursorsOf(page.discussion)).toStrictEqual([null, null, "next"]);
		const messages = messagesIn(region);
		expect(messages.map((message) => message.textContent)).toStrictEqual([
			expect.stringMatching(/Hephaestus[^]*The review found two open needs\./u),
			expect.stringMatching(/Alan Turing[^]*Which need do we take first\?/u),
			expect.stringMatching(/Hephaestus[^]*Start with the caregiver\./u),
			"This message was removed",
			expect.stringMatching(/Grace Hopper[^]*I wrote this before I left\./u),
			expect.stringContaining("Hephaestus is not mentoring this review."),
			expect.stringContaining(
				"This message is hidden because something it rests on is no longer available.",
			),
			expect.stringMatching(/What about the lane\?[^]*Hephaestus did not answer this question\./u),
		]);
		expect(messages[3]?.querySelector("img, [data-slot='avatar']")).toBeNull();
		expect(messages[5]?.textContent).not.toMatch(/Alan Turing|Grace Hopper/u);
		expect(region.textContent).not.toMatch(
			/Skipped|Former member|Words that must not show|A cited label/u,
		);
		within(region).getByRole("textbox", { name: "Your question" });

		// A review without a discussion takes no question.
		page.discussion.answer = ok({ entries: { content: [] } });
		await reread(queryClient, KEYS.discussion);
		await within(region).findByText("No messages in this review yet.");
		expect(within(region).queryByRole("alert")).toBeNull();
		expect(within(region).queryByRole("textbox", { name: "Your question" })).toBeNull();
	});
});

const elsewhere = summary(SECOND, 2, "2026-12-02T10:00:00Z", {
	audience: { kind: "TEAM", teamProjectId: OTHER_TEAM },
});

/** Each cause shows the same view. `reads` lists exactly what the page asks the server for, each once. */
interface NotFoundCase {
	path: string;
	review?: Wire<ReviewSummary>;
	setup?: (page: ServedPage) => void;
	reads: string[];
}

const EVERY_READ = [
	"comparison",
	"decisions",
	"discussion",
	"results",
	"review",
	"reviews",
	"team",
];

const NOT_FOUND: Record<string, NotFoundCase> = {
	"the id is not a review id": { path: `${PAGE}/not-a-review`, reads: [] },
	"the coverage address has an invalid review id": {
		path: `${PAGE}/not-a-review/coverage`,
		reads: [],
	},
	"the coverage address has an invalid team project id": {
		path: `/w/acme/team-projects/not-a-team/reviews/${SECOND}/coverage`,
		reads: [],
	},
	"the team project id is not an id": {
		path: "/w/acme/team-projects/not-a-team/reviews",
		reads: [],
	},
	"the reader may not read the team's reviews": {
		path: PAGE,
		setup: ({ reviews }) => {
			reviews.answer = notFound;
		},
		reads: ["reviews"],
	},
	"the reader may not read the review, or it is unknown": {
		path: `${PAGE}/${SECOND}`,
		setup: ({ review }) => {
			review.answer = notFound;
		},
		reads: ["review", "reviews"],
	},
	"the review is of another team project": {
		path: `${PAGE}/${SECOND}`,
		review: elsewhere,
		reads: ["review", "reviews"],
	},
	"the review is open": { path: `${PAGE}/${OPEN}`, review: open, reads: ["review", "reviews"] },
	"the reader may not read the discussion": {
		path: `${PAGE}/${SECOND}`,
		setup: (page) => {
			page.discussion.answer = notFound;
		},
		reads: EVERY_READ,
	},
	"the reader may not read the team project": {
		path: `${PAGE}/${SECOND}`,
		setup: ({ team }) => {
			team.answer = notFound;
		},
		reads: EVERY_READ,
	},
	"the reader may not read the covered review": {
		path: COVERAGE_PAGE,
		setup: ({ review }) => {
			review.answer = notFound;
		},
		reads: ["review"],
	},
	"the covered review is open": {
		path: `${PAGE}/${OPEN}/coverage`,
		review: open,
		reads: ["review"],
	},
	"the covered review is of another team project": {
		path: COVERAGE_PAGE,
		review: elsewhere,
		reads: ["review"],
	},
};

/** The case's own answers, with a discussion that would show the choice of Hephaestus. */
function serveNotFound({ review, setup }: NotFoundCase) {
	const page = servePage(review);
	page.discussion.answer = ok(discussion([choiceEntry()]));
	setup?.(page);
	return page;
}

describe("the one not-found view", () => {
	it("is what each address answers while team mentoring is off, with no read of the team", async () => {
		server.use(http.get("*/workspaces/acme", () => HttpResponse.json(workspace(false))));
		const page = servePage();
		const { router } = renderRouteAtWithRouter(PAGE);

		for (const path of [PAGE, `${PAGE}/${SECOND}`, COVERAGE_PAGE]) {
			await act(async () => router.history.push(path));
			await waitFor(() => {
				expect(router.state.status).toBe("idle");
				expect(router.state.resolvedLocation?.pathname).toBe(path);
			}, ROUTE_RENDER_WAIT);
			await findNotFound();
			expectNothingOfTheReview();
		}
		await nextFrame();
		expect(readsOf(page)).toStrictEqual([]);
	});

	it("is what every refusal shows, after exactly the reads that its cause lists", async () => {
		servePage(first);
		const neutral = `${PAGE}/${FIRST}/coverage`;
		const { queryClient, router } = renderRouteAtWithRouter(neutral);

		for (const [cause, notFoundCase] of Object.entries(NOT_FOUND)) {
			await findTitle("What this review covered");
			queryClient.removeQueries({ type: "inactive" });
			const page = serveNotFound(notFoundCase);
			await act(async () => router.history.push(notFoundCase.path));
			await findNotFound();
			expectNothingOfTheReview();
			await nextFrame();
			await waitFor(() => expect(readsOf(page), cause).toStrictEqual(notFoundCase.reads));
			await act(async () => router.history.push(neutral));
		}
	});
});

const RECORDED = {
	id: "d1000000-0000-4000-8000-000000000001",
	chainId: "d1000000-0000-4000-8000-000000000001",
	state: "ACTED_ON",
	note: "We will check the route to the return point.",
	decidedAt: "2026-12-03T10:00:00Z",
	author: { displayName: "Ada Lovelace", you: true, former: false },
	problem: { problemId: PROBLEM, versionId: "v-2", summary: PROBLEM_SUMMARY },
} satisfies Wire<TeamDecision>;
/** A decision of a teammate that arrives while the page is open. */
const newer = (day: number, note: string) =>
	({
		...RECORDED,
		id: `d1000000-0000-4000-8000-0000000000${day}`,
		state: "DISMISSED",
		note,
		decidedAt: `2026-12-${day}T10:00:00Z`,
		author: { displayName: "Alan Turing", you: false, former: false },
	}) satisfies Wire<TeamDecision>;
/** The decision that the team recorded on version 1 of the work, about this review's problem as it stood then. */
const EARLIER = {
	...RECORDED,
	id: "d1000000-0000-4000-8000-000000000003",
	decidedAt: "2026-12-01T10:00:00Z",
	problem: {
		problemId: "0c000000-0000-4000-8000-000000000099",
		versionId: "v-1",
		summary: PROBLEM_SUMMARY,
	},
} satisfies Wire<TeamDecision>;

const PROBLEM_2 = "0c000000-0000-4000-8000-000000000002";
const PROBLEM_2_SUMMARY = "The map has no return route.";
const RECORDED_2 = {
	...RECORDED,
	id: "d1000000-0000-4000-8000-000000000011",
	note: "We will draw the return route.",
	problem: { problemId: PROBLEM_2, versionId: "v-2", summary: PROBLEM_2_SUMMARY },
} satisfies Wire<TeamDecision>;

/** The review's observation with a second problem under it. */
const twoProblems = ok({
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
});

/** Answers the read of the decisions of each problem from its own answer. */
const byProblem =
	(upper: Answer, lower: Answer): Answer =>
	async (request) =>
		new URL(request.url).searchParams.get("problemId") === PROBLEM_2
			? lower(request)
			: upper(request);

/** The problem's own line of the observation, which holds its Record opener or its form. */
async function findProblem(problemSummary: string) {
	const label = await screen.findByText(
		problemSummary,
		{ selector: "li li > span" },
		ROUTE_RENDER_WAIT,
	);
	const item = label.closest("li");
	if (item === null) {
		throw new Error("A problem is a list item.");
	}
	return within(item);
}

type Scope = Awaited<ReturnType<typeof findProblem>>;

const FORM = { name: "Record a team decision" };
const FIRST_DECISION = "Record a decision";
const NEW_DECISION = "Record a new decision";
const CHANGED = "Someone recorded a newer decision. Check it, then record yours again.";
const BUSY = "Another change is in progress. Try again.";
const NOT_RECORDED = "Your decision was not recorded. Try again.";
const COULD_NOT_LOAD = "Team decisions could not load";
const NONE_YET = { name: "No team decisions on this review yet" };
const replaces = ({ decidedAt }: Wire<TeamDecision>) =>
	`Replaces the decision from ${formatDateTime(new Date(decidedAt))}`;

const noteIn = (scope: Scope) => scope.getByRole<HTMLTextAreaElement>("textbox", { name: "Note" });
const recordIn = (scope: Scope) => scope.getByRole("button", { name: "Record" });
const waits = (button: HTMLElement) => button.getAttribute("aria-disabled") === "true";

/** What the page tells about a Record button that waits: the text that its description points to. */
function waitReason(button: HTMLElement) {
	const id = button.getAttribute("aria-describedby");
	return id === null ? undefined : document.getElementById(id)?.textContent;
}

async function openForm(user: User, opener = FIRST_DECISION) {
	const problem = await findProblem(PROBLEM_SUMMARY);
	await user.click(await problem.findByRole("button", { name: opener }, ROUTE_RENDER_WAIT));
	return within(await problem.findByRole("form", FORM));
}

/** Opens the forms of both problems, each with a note. */
async function openBothForms(user: User) {
	const upper = await findProblem(PROBLEM_SUMMARY);
	const lower = await findProblem(PROBLEM_2_SUMMARY);
	await user.click(await upper.findByRole("button", { name: FIRST_DECISION }, ROUTE_RENDER_WAIT));
	await user.click(await lower.findByRole("button", { name: FIRST_DECISION }, ROUTE_RENDER_WAIT));
	await fill(user, noteIn(upper), "We will check.");
	await fill(user, noteIn(lower), "We will draw it.");
	return { upper, lower };
}

/** The words of the decision that has this note. */
async function findRecord(note: string) {
	const words = await screen.findByText(note, { selector: "article *" });
	return words.closest("article")?.textContent;
}

const recordedBy = () => screen.getByText(/^Recorded by /u).textContent;

describe("the team's decisions on the project review page", () => {
	it("names the decision that is current for the problem, and a new record replaces it", async () => {
		const user = userEvent.setup();
		const page = servePage();
		const firstRead = deferred();
		page.decisions.answer = held(firstRead.promise, serverError);
		const records = serve("post", DECISIONS, ok(newer(21, "Recorded.")));
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		// While the first read runs, the page claims nothing and offers no Record.
		const problem = await findProblem(PROBLEM_SUMMARY);
		screen.getByRole("heading", { name: "Team decisions" });
		await waitFor(() => expect(stateOf(queryClient, KEYS.team)?.status).toBe("success"));
		await waitFor(() => expect(page.decisions.requests).toHaveLength(1));
		await nextFrame();
		expect(screen.queryByRole("heading", NONE_YET)).toBeNull();
		expect(problem.queryByRole("button")).toBeNull();
		firstRead.resolve();
		await screen.findByText(COULD_NOT_LOAD);
		screen.getByRole("heading", { level: 1, name: title(2) });
		expect(screen.queryByRole("heading", NONE_YET)).toBeNull();

		page.decisions.answer = ok([RECORDED]);
		await user.click(screen.getByRole("button", { name: "Retry" }));
		const record = within(
			await screen.findByRole("article", { name: `Team decision: ${PROBLEM_SUMMARY}` }),
		);
		record.getByText("Acted on");
		record.getByText(RECORDED.note);
		record.getByText(observation.practiceName);
		expect(record.getByText(/^Recorded by /u).textContent).toMatch(
			/^Recorded by Ada Lovelace · .* · version 2$/u,
		);

		page.decisions.answer = ok([{ ...RECORDED, author: undefined }]);
		await reread(queryClient, KEYS.decisions);
		await waitFor(() => expect(recordedBy()).toMatch(/^Recorded by a former member · /u));

		page.decisions.answer = ok([EARLIER]);
		await reread(queryClient, KEYS.decisions);
		await waitFor(() =>
			expect(recordedBy()).toMatch(/^Recorded by Ada Lovelace · .* · version 1$/u),
		);
		// The server resolves the chain from this review's problem, so the page never matches problem ids itself.
		expect(new Set(problemIdsOf(page.decisions))).toStrictEqual(new Set([PROBLEM]));
		const form = await openForm(user, NEW_DECISION);
		form.getByText(replaces(EARLIER));
		await fill(user, noteIn(form), "Version 2 has a lane.");

		// The version of the next decision was withdrawn, so the server sends no problem for it.
		const withdrawn = { ...newer(15, "No version to name."), problem: undefined };
		page.decisions.answer = ok([withdrawn]);
		await user.click(recordIn(form));
		const nameless = await findRecord(withdrawn.note);
		expect(nameless).toContain(PROBLEM_SUMMARY);
		expect(nameless).toMatch(/Recorded by Alan Turing/u);
		expect(nameless).not.toContain(" · version");
		await waitFor(() => expect(screen.queryByRole("form", FORM)).toBeNull());
		const next = await openForm(user, NEW_DECISION);
		next.getByText(replaces(withdrawn));
		await fill(user, noteIn(next), "Version 2 has a route.");
		await user.click(recordIn(next));
		await waitFor(() => expect(records.requests).toHaveLength(2));
		expect(records.requests.map(({ body }) => body)).toStrictEqual([
			{
				problemId: PROBLEM,
				state: "ACTED_ON",
				note: "Version 2 has a lane.",
				supersedes: EARLIER.id,
			},
			{
				problemId: PROBLEM,
				state: "DISMISSED",
				note: "Version 2 has a route.",
				supersedes: withdrawn.id,
			},
		]);
	});

	it("records a decision only with an explicit Record, once, exactly as it was sent", async () => {
		const user = userEvent.setup();
		const page = servePage();
		const answer = deferred();
		const records = serve("post", DECISIONS, held(answer.promise, ok(RECORDED)));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		await screen.findByRole("heading", NONE_YET, ROUTE_RENDER_WAIT);
		expect(screen.queryAllByRole("article")).toStrictEqual([]);

		const form = await openForm(user);
		form.getByText("First decision for this problem");
		const note = noteIn(form);
		const record = recordIn(form);
		// A consequential control says what it does (ADR 0170), and typing in the form sends nothing.
		expect(record.dataset.agentConfirm).toMatch(/^Records this decision with your note\./u);
		await fill(user, note, "a".repeat(2031));
		await user.click(record);
		await form.findByText("2,031 of 2,000 characters. Shorten the note.");
		await fill(user, note, "We will check the route.");
		await user.click(form.getByRole("radio", { name: /^Acted on/u }));
		await nextFrame();
		expect(records.requests).toStrictEqual([]);

		// Two activations that run before the pending render both reach the same handler.
		act(() => {
			record.click();
			record.click();
		});
		await form.findByRole("button", { name: "Recording…" });
		await user.type(note, " More.");
		await user.click(form.getByRole("radio", { name: /^Dismissed/u }));
		expect(note.value).toBe("We will check the route.");
		expect(form.getByRole("radio", { name: /^Acted on/u }).getAttribute("aria-checked")).toBe(
			"true",
		);

		page.decisions.answer = ok([RECORDED]);
		answer.resolve();
		await screen.findByRole("article", { name: /Team decision/u });
		await waitFor(() => expect(screen.queryByRole("form", FORM)).toBeNull());
		screen.getByRole("button", { name: NEW_DECISION });
		await nextFrame();
		expect(screen.queryByText(CHANGED)).toBeNull();
		expect(records.requests.map(({ body }) => body)).toStrictEqual([
			{ problemId: PROBLEM, state: "ACTED_ON", note: "We will check the route." },
		]);
	});

	it("keeps the form and its note through a teammate's decision, failed reads and refused Records", async () => {
		const user = userEvent.setup();
		const page = servePage();
		const records = serve("post", DECISIONS, conflict);
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const form = await openForm(user);
		const element = screen.getByRole("form", FORM);
		const note = noteIn(form);
		await fill(user, note, "We walked the route.");

		page.decisions.answer = serverError;
		await reread(queryClient, KEYS.decisions);
		await screen.findByText(COULD_NOT_LOAD);
		form.getByText("First decision for this problem");
		const outOfScope = newer(10, "Out of scope for the course.");
		page.decisions.answer = ok([outOfScope]);
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await findRecord(outOfScope.note);
		await form.findByText(replaces(outOfScope));

		// The decision changed again: Record runs until the list is read again, and the note stays as it was sent.
		const inScope = newer(11, "In scope again.");
		const reload = deferred();
		page.decisions.answer = held(reload.promise, ok([inScope]));
		const before = page.decisions.requests.length;
		await waitFor(() => expect(waits(recordIn(form))).toBe(false));
		await user.click(recordIn(form));
		await waitFor(() => expect(page.decisions.requests).toHaveLength(before + 1));
		await user.type(note, " It has a lane.");
		expect(note.value).toBe("We walked the route.");
		reload.resolve();
		await screen.findByText(CHANGED);
		expect(screen.queryByText(BUSY)).toBeNull();
		await findRecord(inScope.note);
		await user.type(note, " It has a lane.");

		// This time the reload fails, so a Record would name a decision that may be old.
		page.decisions.answer = serverError;
		await user.click(recordIn(form));
		await screen.findByText(COULD_NOT_LOAD);
		await screen.findByText(CHANGED);
		await waitFor(() => expect(waits(recordIn(form))).toBe(true));
		expect(waitReason(recordIn(form))).toBe(
			"The team’s decisions could not load. Retry them, then record yours.",
		);
		await user.click(recordIn(form));
		await nextFrame();
		expect(records.requests).toHaveLength(2);
		const withRoute = newer(12, "Now with a route.");
		page.decisions.answer = ok([withRoute]);
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await findRecord(withRoute.note);
		await waitFor(() => expect(waits(recordIn(form))).toBe(false));

		records.answer = busy;
		await user.click(recordIn(form));
		await screen.findByText(BUSY);
		expect(screen.queryByText(CHANGED)).toBeNull();
		expect(screen.getByRole("form", FORM)).toBe(element);
		expect(note.value).toBe("We walked the route. It has a lane.");
		records.answer = ok(RECORDED);
		await user.click(recordIn(form));
		await waitFor(() => expect(screen.queryByRole("form", FORM)).toBeNull());
		const record = { problemId: PROBLEM, state: "OPEN" };
		const again = { ...record, note: "We walked the route. It has a lane." };
		expect(records.requests.map(({ body }) => body)).toStrictEqual([
			{ ...record, note: "We walked the route.", supersedes: outOfScope.id },
			{ ...again, supersedes: inScope.id },
			{ ...again, supersedes: withRoute.id },
			{ ...again, supersedes: withRoute.id },
		]);
	});

	it("reads and records each problem on its own, one Record at a time", async () => {
		const user = userEvent.setup();
		const page = servePage();
		page.results.answer = twoProblems;
		page.decisions.answer = serverError;
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		await screen.findByText(COULD_NOT_LOAD, {}, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(page.decisions.requests).toHaveLength(2));
		const lower = await findProblem(PROBLEM_2_SUMMARY);

		// One Retry reads every failed read again, and a slow one holds only its own problem.
		const slow = deferred();
		page.decisions.answer = byProblem(ok([]), held(slow.promise, ok([])));
		await waitFor(() =>
			expect(screen.getByRole("button", { name: "Retry" }).getAttribute("aria-disabled")).not.toBe(
				"true",
			),
		);
		await user.click(screen.getByRole("button", { name: "Retry" }));
		const ready = await findProblem(PROBLEM_SUMMARY);
		await ready.findByRole("button", { name: FIRST_DECISION });
		await waitFor(() => expect(page.decisions.requests).toHaveLength(4));
		expect(new Set(problemIdsOf(page.decisions).slice(2))).toStrictEqual(
			new Set([PROBLEM, PROBLEM_2]),
		);
		expect(lower.queryByRole("button")).toBeNull();
		expect(screen.queryByRole("heading", NONE_YET)).toBeNull();
		slow.resolve();

		const { upper } = await openBothForms(user);
		const answer = deferred();
		const records = serve("post", DECISIONS, held(answer.promise, serverError));
		const upperRecord = recordIn(upper);
		const lowerRecord = recordIn(lower);
		act(() => {
			upperRecord.click();
			lowerRecord.click();
		});
		await upper.findByRole("button", { name: "Recording…" });
		await waitFor(() => expect(waits(lowerRecord)).toBe(true));
		expect(waitReason(lowerRecord)).toBe(
			"Another decision is being recorded. Record this one when that is done.",
		);
		await user.click(lowerRecord);
		await user.type(noteIn(lower), " More.");
		expect(noteIn(lower).value).toBe("We will draw it.");
		answer.resolve();
		await upper.findByText(NOT_RECORDED);
		await waitFor(() => expect(waits(lowerRecord)).toBe(false));
		expect(lower.queryByText(NOT_RECORDED)).toBeNull();
		expect(records.requests).toHaveLength(1);

		records.answer = ok(RECORDED);
		await user.click(recordIn(upper));
		await waitFor(() => expect(upper.queryByRole("form")).toBeNull());
		expect(noteIn(lower).value).toBe("We will draw it.");

		// A read that is refused does not hide the Retry of one that can be read again.
		page.decisions.answer = byProblem(forbidden, serverError);
		await reread(queryClient, KEYS.decisions);
		await screen.findByText(COULD_NOT_LOAD);
		await waitFor(() => expect(waits(lowerRecord)).toBe(true));
		page.decisions.answer = byProblem(forbidden, ok([RECORDED_2]));
		await user.click(await screen.findByRole("button", { name: "Retry" }));
		await waitFor(() => expect(waits(lowerRecord)).toBe(false));
		await user.click(lowerRecord);
		await waitFor(() => expect(records.requests).toHaveLength(3));
		expect(records.requests.map(({ body }) => body)).toStrictEqual([
			{ problemId: PROBLEM, state: "OPEN", note: "We will check." },
			{ problemId: PROBLEM, state: "OPEN", note: "We will check." },
			{
				problemId: PROBLEM_2,
				state: "OPEN",
				note: "We will draw it.",
				supersedes: RECORDED_2.id,
			},
		]);
	});

	it("says that the decisions of a refused problem cannot be shown, and checks the team project again", async () => {
		const user = userEvent.setup();
		const page = servePage();
		page.results.answer = twoProblems;
		page.decisions.answer = byProblem(ok([]), notFound);
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const refused = await findProblem(PROBLEM_2_SUMMARY);
		await refused.findByText(
			"Hephaestus cannot show decisions for this problem.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(refused.queryByRole("button")).toBeNull();
		screen.getByRole("heading", { level: 1, name: title(2) });
		expect(screen.queryByRole("heading", NONE_YET)).toBeNull();
		await waitFor(() => expect(page.team.requests).toHaveLength(2));
		// The other problem still works.
		const form = await openForm(user);
		form.getByText("First decision for this problem");

		// The member lost the team: the next refusal shows the not-found view.
		page.team.answer = notFound;
		await reread(queryClient, KEYS.decisions);
		await findNotFound();
		expect(page.team.requests).toHaveLength(3);
		expectNothingOfTheReview();
	});
});

const WITHDRAW = { name: "Withdraw this version" };

async function withdrawShownVersion(user: User, version = 2) {
	await user.click(await screen.findByRole("button", WITHDRAW, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog", { name: `Withdraw version ${version}?` });
	await user.click(within(dialog).getByRole("button", { name: "Withdraw version" }));
}

const mutationStates = (queryClient: QueryClient) =>
	queryClient
		.getMutationCache()
		.getAll()
		.map(({ state }) => state.status);

describe("a refused write", () => {
	it("shows the not-found view at once when a Record or a withdrawal answers 404", async () => {
		const user = userEvent.setup();
		const answer = deferred();
		servePage(first);
		const page = servePage();
		page.results.answer = twoProblems;
		const records = serve("post", DECISIONS, held(answer.promise, notFound));
		const { router } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const { upper, lower } = await openBothForms(user);
		page.decisions.answer = never;
		await user.click(recordIn(upper));
		await user.click(recordIn(lower));
		answer.resolve();
		await findNotFound();
		expectNothingOfTheReview();
		expect(records.requests).toHaveLength(1);

		serve("delete", `${TEAM_ADDRESS}/versions/v-1`, notFound);
		page.decisions.answer = ok([]);
		await act(async () => router.history.push(`${PAGE}/${FIRST}`));
		await findTitle(title(1));
		await withdrawShownVersion(user, 1);
		await findNotFound();
		expectNothingOfTheReview();
	});

	it("shows its answer only on the review that sent it", async () => {
		const user = userEvent.setup();
		servePage(first);
		servePage();
		const withdrawal = deferred();
		serve("delete", `${TEAM_ADDRESS}/versions/v-2`, held(withdrawal.promise, busy));
		const record = deferred();
		serve("post", DECISIONS, held(record.promise, notFound));
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const openVersion = async (version: number) => {
			await user.click(await screen.findByRole("link", { name: title(version) }));
			await findTitle(title(version));
			await screen.findByRole("heading", { name: "Team decisions" });
		};

		await withdrawShownVersion(user);
		await openVersion(1);
		withdrawal.resolve();
		await waitFor(() => expect(mutationStates(queryClient)).toStrictEqual(["error"]));
		await screen.findByRole("button", WITHDRAW);
		expect(screen.queryByText(/was not withdrawn/u)).toBeNull();

		const form = await openForm(user);
		await fill(user, noteIn(form), "We will check.");
		await user.click(recordIn(form));
		await openVersion(2);
		await screen.findByText(/was not withdrawn/u);
		record.resolve();
		await waitFor(() => expect(mutationStates(queryClient)).toStrictEqual(["error", "error"]));
		await nextFrame();
		expect(notFoundShown()).toBeNull();
		screen.getByRole("heading", { name: "Team decisions" });
	});
});

describe("withdrawing the reviewed version", () => {
	it("says why it did not go through, then that the evidence is gone, and never shows an empty review", async () => {
		const user = userEvent.setup();
		const page = servePage();
		const withdrawals = serve("delete", `${TEAM_ADDRESS}/versions/v-2`, busy);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		await screen.findByText("The map names one persona of two.", {}, ROUTE_RENDER_WAIT);

		await user.click(await screen.findByRole("button", WITHDRAW));
		await user.click(await screen.findByRole("button", { name: "Cancel" }));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(withdrawals.requests).toStrictEqual([]);

		for (const [answer, text] of [
			[busy, "Another change is in progress, so the version was not withdrawn. Try again."],
			[forbidden, "You cannot withdraw this version."],
			[serverError, "We could not confirm the withdrawal. Try again."],
		] as const) {
			withdrawals.answer = answer;
			await withdrawShownVersion(user);
			await screen.findByText(text);
			screen.getByText("The map names one persona of two.");
		}

		// The server sends the same 204 for a version that a teammate had already withdrawn. Then the reads change.
		const answer = deferred();
		withdrawals.answer = held(answer.promise, async (request) => {
			const ended = summary(SECOND, 2, "2026-12-02T10:00:00Z", {
				contentState: "UNAVAILABLE",
				item: { ...second.item, title: undefined },
			});
			page.review.answer = ok(detail(ended));
			page.reviews.answer = ok({ content: [ended, first] });
			page.results.answer = notFound;
			page.discussion.answer = notFound;
			return removed(request);
		});
		await withdrawShownVersion(user);
		const pending = await screen.findByRole("button", { name: "Withdrawing…" });
		expect(pending.getAttribute("aria-disabled")).toBe("true");
		screen.getByText("The map names one persona of two.");
		const texts: string[] = [];
		const watch = new MutationObserver(() => {
			texts.push(document.body.textContent);
		});
		watch.observe(document.body, { childList: true, subtree: true, characterData: true });
		answer.resolve();

		await screen.findByText(REVIEW_GONE);
		const heading = screen.getByRole("heading", { level: 1, name: "Version 2" });
		await waitFor(() => expect(document.activeElement).toBe(heading));
		const list = await screen.findByRole("list", { name: "Reviews" });
		expect(within(list).queryByText(title(2))).toBeNull();
		watch.disconnect();
		expect(screen.queryByRole("button", WITHDRAW)).toBeNull();
		expect(document.body.textContent).not.toContain("The map names one persona of two.");
		expect(
			texts.filter((text) => /recorded no observations|We could not find this page/u.test(text)),
		).toStrictEqual([]);
		expect(withdrawals.requests).toHaveLength(4);
	});
});

const ADA = { accountId: 1, displayName: "Ada Lovelace", former: false, you: true };

/** The reader's own question, which waits for its answer. */
const waitingQuestion = (seq: number, text: string): Wire<TeamEntry> => ({
	...memberEntry(seq, text, ADA),
	member: { author: ADA, deleted: false, text, answerState: "WAITING" },
});

const askBody = z.strictObject({ requestKey: z.uuid(), text: z.string() });

async function ask(user: User, region: HTMLElement, text: string) {
	await fill(user, within(region).getByRole("textbox", { name: "Your question" }), text);
	await user.click(within(region).getByRole("button", { name: "Ask" }));
}

describe("asking Hephaestus in the discussion", () => {
	it("keeps a refused question and says why, and shows a posted one at once", async () => {
		const user = userEvent.setup();
		const page = servePage();
		const questions = serve("post", QUESTIONS, failed(400));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const region = await findRegion("Discussion");
		const field = await within(region).findByRole<HTMLTextAreaElement>(
			"textbox",
			{ name: "Your question" },
			ROUTE_RENDER_WAIT,
		);
		within(region).getByText(/also members who join later/u);
		within(region).getByText(/even if you turned off AI in your settings/u);

		const unconfirmed = "We could not confirm that your question was posted. Try again.";
		for (const [answer, text, reason] of [
			[
				failed(400),
				"\u200B",
				"Your question was not posted. Write it with letters or other characters that a reader can see.",
			],
			[
				failed(429, { detail: "Wait for the answers to your earlier questions." }),
				"And the second lane?",
				"Wait for the answers to your earlier questions.",
			],
			[
				notFound,
				"Is the caregiver lane done?",
				"Your question was not posted. Hephaestus cannot take questions from you in this discussion.",
			],
			[serverError, "Why did the lane fail?", unconfirmed],
		] as const) {
			questions.answer = answer;
			await ask(user, region, text);
			await within(region).findByText(reason);
			expect(field.value).toBe(text);
			screen.getByRole("heading", { level: 1, name: title(2) });
		}

		// The same text repeats its request, so the server stores it once. Changed text is a new question.
		await user.click(within(region).getByRole("button", { name: "Ask" }));
		await waitFor(() => expect(questions.requests).toHaveLength(5));
		await within(region).findByText(unconfirmed);
		// The server stored this one, but its answer did not arrive.
		const stored = waitingQuestion(8, "Why did the second lane fail?");
		page.discussion.answer = ok(discussion([stored]));
		await ask(user, region, "Why did the second lane fail?");
		await within(region).findByText(/Hephaestus has not answered yet/u);
		await within(region).findByText(unconfirmed);
		const [lost, repeated, changed] = questions.requests
			.slice(3)
			.map(({ body }) => askBody.parse(body));
		expect(lost?.text).toBe("Why did the lane fail?");
		expect(repeated).toStrictEqual(lost);
		expect(changed?.text).toBe("Why did the second lane fail?");
		expect(changed?.requestKey).not.toBe(lost?.requestKey);

		// The reads after the Ask are held, so the question shows from the answer of the Ask alone.
		const readAgain = deferred();
		const posted = waitingQuestion(9, "Which part should we test first?");
		page.discussion.answer = held(readAgain.promise, ok(discussion([stored, posted])));
		questions.answer = ok(posted);
		await ask(user, region, "  Which part should we test first?  ");
		await within(region).findByText("Which part should we test first?", {
			selector: "[role=listitem] *",
		});
		await waitFor(() => expect(field.value).toBe(""));
		expect(within(region).getAllByText(/Hephaestus has not answered yet/u)).toHaveLength(2);
		readAgain.resolve();

		// The server counts an emoji as one character, so 4,000 with one of them still go.
		await ask(user, region, `${"a".repeat(3999)}😀`);
		await waitFor(() => expect(questions.requests).toHaveLength(8));
		await waitFor(() => expect(field.value).toBe(""));
		await ask(user, region, `${"a".repeat(4000)}😀`);
		await within(region).findByText("4,001 of 4,000 characters. Shorten your question.");
		expect(questions.requests).toHaveLength(8);
		expect(questions.requests[6]?.body).toHaveProperty("text", "Which part should we test first?");
	});

	it("reads the discussion again while a question waits, and stops once it has its answer", async ({
		onTestFinished,
	}) => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		const page = servePage();
		page.discussion.answer = ok(discussion([waitingQuestion(2, "What about the lane?")]));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const region = await findRegion("Discussion");
		await within(region).findByText(/Hephaestus has not answered yet/u, {}, ROUTE_RENDER_WAIT);
		page.discussion.answer = ok(
			discussion([
				memberEntry(2, "What about the lane?", ADA),
				mentorEntry(3, "ANSWER", { body: "Test the lane with a caregiver." }),
			]),
		);

		await vi.advanceTimersByTimeAsync(WAITING_QUESTION_REFRESH_MS);

		await within(region).findByText("Test the lane with a caregiver.", {}, ROUTE_RENDER_WAIT);
		expect(within(region).queryByText(/Hephaestus has not answered yet/u)).toBeNull();
		const answered = page.discussion.requests.length;
		await vi.advanceTimersByTimeAsync(3 * WAITING_QUESTION_REFRESH_MS);
		expect(page.discussion.requests).toHaveLength(answered);
	});
});

describe("taking back a question", () => {
	it("is offered only on the reader's own question, and claims only what the server confirms", async () => {
		const user = userEvent.setup();
		const page = servePage();
		const texts = ["Did we test the lane?", "Did we test the route?", "Did we test the map?"];
		const own = texts.map((text, index) => memberEntry(2 + index, text, ADA));
		/** The server's view after the first `count` questions are taken back. */
		const without = (count: number) =>
			ok(
				discussion([
					...own.slice(0, count).map((entry) => ({ ...entry, member: { deleted: true } })),
					...own.slice(count),
					memberEntry(9, "Which lane first?", TURING),
				]),
			);
		page.discussion.answer = without(0);
		const takenBack = serve("delete", `${QUESTIONS}/:messageId`, serverError);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const region = await findRegion("Discussion");
		await within(region).findByText("Which lane first?", {}, ROUTE_RENDER_WAIT);
		const message = (index: number) => messageAt(region, index);
		const confirmIn = async (index: number, button: string) => {
			await user.click(await message(index).findByRole("button", { name: "Take back" }));
			const dialog = await screen.findByRole("alertdialog", { name: "Take back your question?" });
			await user.click(within(dialog).getByRole("button", { name: button }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		};
		expect(within(region).getAllByRole("button", { name: "Take back" })).toHaveLength(3);
		expect(message(3).queryByRole("button")).toBeNull();

		await confirmIn(0, "Cancel");
		message(0).getByText("Did we test the lane?");
		expect(takenBack.requests).toStrictEqual([]);

		// Neither answer says what became of the question.
		const unconfirmed = "We could not confirm that your question was taken back. Try again.";
		await confirmIn(0, "Take back question");
		await message(0).findByText(unconfirmed);
		message(0).getByText("Did we test the lane?");
		takenBack.answer = failed(503);
		await confirmIn(1, "Take back question");
		await message(1).findByText(unconfirmed);
		message(1).getByText("Did we test the route?");
		expect(message(0).queryByText(unconfirmed)).toBeNull();

		// A 404 shows what the discussion then says.
		takenBack.answer = notFound;
		page.discussion.answer = without(1);
		await confirmIn(0, "Take back question");
		await message(0).findByText("This message was removed");
		expect(within(region).queryByText(unconfirmed)).toBeNull();

		// Both answers mean that the question is empty, so the page shows it before the discussion is read again.
		for (const [index, answer] of [
			[1, failed(503, { type: problemType("journal-pending") })],
			[2, removed],
		] as const) {
			const readAgain = deferred();
			takenBack.answer = answer;
			page.discussion.answer = held(readAgain.promise, without(index + 1));
			const before = page.discussion.requests.length;
			await confirmIn(index, "Take back question");
			await message(index).findByText("This message was removed");
			expect(within(region).queryByText(String(texts[index]))).toBeNull();
			expect(within(region).queryByText(unconfirmed)).toBeNull();
			await waitFor(() => expect(page.discussion.requests.length).toBeGreaterThan(before));
			readAgain.resolve();
		}
		expect(takenBack.requests.map(({ url }) => url.pathname.split("/").at(-1))).toStrictEqual(
			[0, 1, 0, 1, 2].map((index) => own[index]?.id),
		);
	});
});

describe("the choice that Hephaestus offers the team", () => {
	it("opens the form of its problem, and puts no option in the note or the request", async () => {
		const user = userEvent.setup();
		const page = servePage();
		page.discussion.answer = ok(discussion([choiceEntry()]));
		const firstRead = deferred();
		page.decisions.answer = held(firstRead.promise, ok([]));
		const records = serve("post", DECISIONS, ok(RECORDED));
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const shown = await findRegion("A choice for the team");
		const choice = within(shown);
		expect(shown.closest("[role=listitem]")?.textContent).toContain("Hephaestus wrote this.");
		const options = () =>
			[...shown.querySelectorAll(":scope > ul > li")].map((item) => item.textContent);
		expect(options()).toStrictEqual([OPTION_ONE, OPTION_TWO]);
		expect(choice.getByRole("group", { name: "Cited in the work" }).textContent).toContain(
			"Students × Define in version 2",
		);
		choice.getByText("Hephaestus proposes these options. A member records the team’s decision.");

		// A form names the decision that it replaces and the team that reads it, so it waits for both reads.
		await waitFor(() => expect(stateOf(queryClient, KEYS.team)?.status).toBe("success"));
		await waitFor(() => expect(page.decisions.requests).toHaveLength(1));
		await nextFrame();
		expect(choice.queryByRole("button")).toBeNull();
		firstRead.resolve();
		const opener = { name: FIRST_DECISION };
		await choice.findByRole("button", opener);
		const team = deferred();
		page.team.answer = held(team.promise, page.team.answer);
		act(() => {
			void queryClient.resetQueries({ queryKey: KEYS.team });
		});
		await waitFor(() => expect(choice.queryByRole("button")).toBeNull());
		team.resolve();
		const openChoice = await choice.findByRole("button", opener);

		expect(screen.queryByRole("form", FORM)).toBeNull();
		await user.click(openChoice);
		const problem = await findProblem(PROBLEM_SUMMARY);
		const form = within(await problem.findByRole("form", FORM));
		const focusedProblem = document.activeElement;
		expect(focusedProblem?.textContent).toBe(PROBLEM_SUMMARY);
		expect(focusedProblem?.id).toBe(`problem-${PROBLEM}`);
		const note = noteIn(form);
		expect(note.value).toBe("");
		expect(note.placeholder).toBe(
			"What will you try, why, and what would you look for in the next version?",
		);
		await user.click(form.getByRole("button", { name: "Use the template" }));
		await user.type(note, "We will check the route.");
		const words = note.value;
		expect(words).toMatch(/We will check the route\.$/u);
		await user.click(form.getByRole("radio", { name: /^Acted on/u }));
		// Returning to the draft is a link to the same problem, not another form.
		const resume = choice.getByRole("link", { name: "Continue your decision" });
		expect(resume.getAttribute("href")).toBe(`#problem-${PROBLEM}`);
		await user.click(resume);
		expect(note.value).toBe(words);
		expect(OPTION_TEXTS.filter((text) => words.includes(text))).toStrictEqual([]);
		await nextFrame();
		expect(records.requests).toStrictEqual([]);
		page.decisions.answer = ok([RECORDED]);
		await user.click(recordIn(form));
		await findRecord(RECORDED.note);

		// The next form starts on the state of the team's decision, and names it as the one it replaces.
		await waitFor(() => expect(screen.queryByRole("form", FORM)).toBeNull());
		await user.click(choice.getByRole("button", opener));
		const next = within(await problem.findByRole("form", FORM));
		expect(next.getByRole("radio", { name: /^Acted on/u }).getAttribute("aria-checked")).toBe(
			"true",
		);
		await fill(user, noteIn(next), "Version 2 has a lane.");
		await user.click(recordIn(next));
		await waitFor(() => expect(records.requests).toHaveLength(2));
		expect(records.requests.map(({ body }) => body)).toStrictEqual([
			{ problemId: PROBLEM, state: "ACTED_ON", note: words },
			{
				problemId: PROBLEM,
				state: "ACTED_ON",
				note: "Version 2 has a lane.",
				supersedes: RECORDED.id,
			},
		]);

		// No button for a problem that the page does not list, or that the server will not show.
		await waitFor(() => expect(screen.queryByRole("form", FORM)).toBeNull());
		page.discussion.answer = ok(discussion([choiceEntry("0c000000-0000-4000-8000-0000000000ff")]));
		await reread(queryClient, KEYS.discussion);
		await waitFor(() => expect(choice.queryByRole("button")).toBeNull());
		expect(options()).toStrictEqual([OPTION_ONE, OPTION_TWO]);
		page.discussion.answer = ok(discussion([choiceEntry()]));
		await reread(queryClient, KEYS.discussion);
		await choice.findByRole("button", opener);
		page.decisions.answer = notFound;
		await reread(queryClient, KEYS.decisions);
		await screen.findByText("Hephaestus cannot show decisions for this problem.");
		expect(choice.queryByRole("button")).toBeNull();
		expect(options()).toStrictEqual([OPTION_ONE, OPTION_TWO]);

		page.discussion.answer = ok(discussion([mentorEntry(1, "REVIEW_FEEDBACK")]));
		await reread(queryClient, KEYS.discussion);
		await waitFor(() =>
			expect(screen.queryByRole("region", { name: "A choice for the team" })).toBeNull(),
		);
		screen.getByText("Hephaestus wrote this.");
	});
});
