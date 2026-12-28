import { focusManager, type QueryClient, type QueryKey } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import {
	compareTeamReviewQueryKey,
	getTeamDiscussionInfiniteQueryKey,
	getTeamReviewFileCoverageQueryKey,
	getTeamReviewQueryKey,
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
	TeamDiscussion,
	TeamEntry,
	Workspace,
} from "@/api/types.gen";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { BACKGROUND_POLL_MS, retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { deferred, nextFrame } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { type Answer, failed, never, ok, serve } from "@/test/serve";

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
		requestedBy: null,
		live: { status: review.status, stopping: false, practices: [] },
		generatedPaths: null,
		linkedIssueNotes: [],
		runtime: null,
		cost: { costUsd: null, priced: false, includesUpperBound: false },
		usage: { attempts: [], calls: 0, inputTokens: 0, outputTokens: 0 },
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

function mentorEntry(seq: number, mentor: Partial<Wire<TeamEntry>> = {}): Wire<TeamEntry> {
	return {
		id: `7c000000-0000-4000-8000-${String(seq).padStart(12, "0")}`,
		seq,
		createdAt: AT(seq),
		answerUse: { observations: 0 },
		body: "Hephaestus wrote this.",
		citations: [],
		status: "COMPOSED",
		...mentor,
	};
}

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
const removed: Answer = () => new HttpResponse(null, { status: 204 });

const TEAM_ADDRESS = `*/workspaces/acme/team-projects/${TEAM}`;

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
	for (const text of ["Hephaestus wrote this.", practiceName, laterObservation.practiceName]) {
		expect(document.body.textContent).not.toContain(text);
	}
}

const PROBLEM_SUMMARY = "The caregiver has no lane.";
describe("the list of the team's reviews", () => {
	it("opens the running review before finished reviews once every page is read", async () => {
		const page = servePage(open);
		page.reviews.answer = ok({ content: [] });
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
		await findTitle(title(3));
		expect(router.state.location.pathname).toBe(`${PAGE}/${OPEN}`);
		await screen.findByText("The review is running.");
		expect(page.results.requests).toHaveLength(0);
		expect(page.discussion.requests).toHaveLength(0);
		expect(page.comparison.requests).toHaveLength(0);
		expect(
			within(screen.getByRole("list", { name: "Reviews" }))
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toStrictEqual([title(3), title(2), title(1)]);
	});
});

const anchor = {
	elementId: "e1000000-0000-4000-8000-000000000001",
	label: "Journey lanes",
	snapshotId: "5a000000-0000-4000-8000-000000000001",
	versionId: "v-2",
	versionNumber: 2,
} satisfies Wire<ReviewAnchor>;

describe("the page of a running project review", () => {
	beforeEach(() => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
	});
	afterEach(() => {
		vi.useRealTimers();
	});

	it("hides the running review and stops when the read refuses a former member", async () => {
		const page = servePage(open);
		renderRouteAtWithRouter(`${PAGE}/${OPEN}`);
		await findTitle(title(3));
		page.review.answer = forbidden;
		await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
		await waitFor(() => expect(document.body.textContent).not.toMatch(/caregiver|is running/u));
		expect(screen.queryByRole("heading", { level: 1, name: title(3) })).toBeNull();
		const refused = page.review.requests.length;
		await vi.advanceTimersByTimeAsync(3 * ACTIVE_REVIEW_POLL_MS);
		expect(page.review.requests).toHaveLength(refused);
		expect(page.results.requests).toHaveLength(0);
	});

	it("keeps the last state of the review and of the list with a note while the reads fail", async () => {
		const page = servePage(open);
		renderRouteAtWithRouter(`${PAGE}/${OPEN}`);
		await findTitle(title(3));
		page.review.answer = serverError;
		page.reviews.answer = serverError;
		await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
		await screen.findByText(/Reviews are not updating/u, undefined, ROUTE_RENDER_WAIT);
		screen.getByText("The review is running.");
		expect(within(screen.getByRole("list", { name: "Reviews" })).getAllByRole("link")).toHaveLength(
			3,
		);

		page.review.answer = ok(detail(open));
		page.reviews.answer = ok({ content: [open] });
		await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
		await waitFor(() => expect(screen.queryByText(/Reviews are not updating/u)).toBeNull());
	});

	it("keeps the link when the review ends without a seal and leaves it out of history", async () => {
		const page = servePage(open);
		renderRouteAtWithRouter(`${PAGE}/${OPEN}`);
		await findTitle(title(3));
		const ended = {
			...open,
			status: "FAILED",
			stopReason: "SOURCES_MOVED",
			completedAt: "2026-12-03T10:00:00Z",
		};
		page.review.answer = ok(detail(ended));
		page.reviews.answer = ok({ content: [ended, second] });
		await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
		await screen.findByText("The review ended. There are no observations to show.");
		await waitFor(() =>
			expect(
				within(screen.getByRole("list", { name: "Reviews" })).getAllByRole("link"),
			).toHaveLength(1),
		);
		expect(document.body.textContent).not.toContain("SOURCES_MOVED");
		expect(page.results.requests).toHaveLength(0);
		expect(page.discussion.requests).toHaveLength(0);
	});

	it("loads observations when the review has ended, and reads neither again", async () => {
		const page = servePage(open);
		renderRouteAtWithRouter(`${PAGE}/${OPEN}`);
		await findTitle(title(3));
		expect(page.results.requests).toHaveLength(0);
		const finished = summary(OPEN, 3, "2026-12-03T10:00:00Z");
		page.review.answer = ok(detail(finished));
		page.reviews.answer = ok({ content: [finished] });
		await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
		await waitFor(() => expect(page.results.requests).toHaveLength(1));
		const settled = [page.review.requests.length, page.reviews.requests.length];
		await vi.advanceTimersByTimeAsync(3 * ACTIVE_REVIEW_POLL_MS);
		expect([page.review.requests.length, page.reviews.requests.length]).toStrictEqual(settled);
	});

	it.each([
		["the team", notFound],
		["the workspace", forbidden],
	])(
		"hides a finished review for good once the list refuses a person who left %s",
		async (_left, refusal) => {
			const page = servePage();
			page.reviews.answer = ok({ content: [second, first] });
			const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
			await screen.findByText(observation.summary, undefined, ROUTE_RENDER_WAIT);

			page.reviews.answer = refusal;
			await vi.advanceTimersByTimeAsync(BACKGROUND_POLL_MS);
			await findNotFound();
			const refused = page.reviews.requests.length;
			for (const key of [KEYS.review, KEYS.results, KEYS.comparison, KEYS.discussion]) {
				expect(stateOf(queryClient, key)?.data).toBeUndefined();
			}

			await vi.advanceTimersByTimeAsync(2 * BACKGROUND_POLL_MS);
			expect(page.reviews.requests).toHaveLength(refused);
			expect(notFoundShown()).not.toBeNull();

			// A person who returns to the tab reads again, and the page shows nothing of the review meanwhile.
			page.reviews.answer = never;
			page.review.answer = never;
			void queryClient.invalidateQueries({ queryKey: KEYS.reviews });
			await waitFor(() => expect(page.reviews.requests).toHaveLength(refused + 1));
			expectNothingOfTheReview();
		},
	);
});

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
				{ priorProblemId: null, problem: NEW_PROBLEM, state: "NEW", checkChanged: false },
				{
					priorProblemId: "0c000000-0000-4000-8000-000000000009",
					problem: {
						...NEW_PROBLEM,
						id: "0c000000-0000-4000-8000-000000000002",
						summary: "The second persona has no name.",
					},
					state: "ABSENT",
					checkChanged: false,
				},
				{
					priorProblemId: null,
					problem: {
						...NEW_PROBLEM,
						id: "0c000000-0000-4000-8000-000000000005",
						summary: "Missing step.",
					},
					state: "ABSENT",
					checkChanged: true,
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
					checkChanged: false,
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
			changes.getByRole("heading", { name: "No longer present (1)" });
			expect(changes.queryByText(/Work improved/u)).toBeNull();
			changes.getByRole("heading", { name: "Work and check changed (1)" });
			expect(changes.getByRole("link", { name: "Earlier review" }).getAttribute("href")).toBe(
				`/w/acme/team-projects/${TEAM}/reviews/${FIRST}`,
			);
			expect(changes.getByRole("link", { name: "This review" }).getAttribute("href")).toBe(
				`/w/acme/team-projects/${TEAM}/reviews/${SECOND}`,
			);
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
		for (const name of ["Observations", "What changed since the last review", "Discussion"]) {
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

const cached = mentorEntry(1, { body: "A message that was cached." });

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

describe("the review's discussion", () => {
	it("shows every page of it, oldest first, and keeps out what may not be shown", async () => {
		const user = userEvent.setup();
		const page = servePage();
		page.discussion.answer = serverError;
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const region = await findRegion("Discussion");
		await within(region).findByText("The discussion could not load", {}, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { level: 1, name: title(2) });
		await screen.findByText(PROBLEM_SUMMARY, {}, ROUTE_RENDER_WAIT);

		page.discussion.answer = pages(
			ok(
				discussion([mentorEntry(1, { body: "The review found two open needs." })], {
					nextCursor: "next",
				}),
			),
			ok(
				discussion([
					mentorEntry(8, { status: "NOT_COMPOSED", body: undefined }),
					mentorEntry(9, {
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
				]),
			),
		);
		await user.click(within(region).getByRole("button", { name: "Retry" }));

		await within(region).findByText("The review found two open needs.");
		await waitFor(() => expect(document.activeElement?.textContent).toBe("Discussion"));
		expect(cursorsOf(page.discussion)).toStrictEqual([null, null, "next"]);
		const messages = messagesIn(region);
		expect(messages.map((message) => message.textContent)).toStrictEqual([
			expect.stringMatching(/Hephaestus[^]*The review found two open needs\./u),
			expect.stringContaining("Hephaestus is not mentoring this review."),
			expect.stringContaining(
				"This message is hidden because something it rests on is no longer available.",
			),
		]);
		expect(region.textContent).not.toMatch(
			/Skipped|Former member|Words that must not show|A cited label/u,
		);
		expect(within(region).queryByRole("textbox")).toBeNull();

		page.discussion.answer = ok({ entries: { content: [] } });
		await reread(queryClient, KEYS.discussion);
		await within(region).findByText("No messages in this review.");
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

const EVERY_READ = ["comparison", "discussion", "results", "review", "reviews"];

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
	"the reader may not read the discussion": {
		path: `${PAGE}/${SECOND}`,
		setup: (page) => {
			page.discussion.answer = notFound;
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

function serveNotFound({ review, setup }: NotFoundCase) {
	const page = servePage(review);
	page.discussion.answer = ok(discussion([mentorEntry(1)]));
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
	it("shows the not-found view when a withdrawal answers 404", async () => {
		const user = userEvent.setup();
		servePage(first);
		serve("delete", `${TEAM_ADDRESS}/versions/v-1`, notFound);
		renderRouteAtWithRouter(`${PAGE}/${FIRST}`);
		await findTitle(title(1));
		await withdrawShownVersion(user, 1);
		await findNotFound();
		expect(screen.queryByRole("button", WITHDRAW)).toBeNull();
		expectNothingOfTheReview();
	});

	it("shows its answer only on the review that sent it", async () => {
		const user = userEvent.setup();
		servePage(first);
		servePage();
		const withdrawal = deferred();
		serve("delete", `${TEAM_ADDRESS}/versions/v-2`, held(withdrawal.promise, busy));
		const { queryClient } = renderRouteAtWithRouter(`${PAGE}/${SECOND}`);
		const openVersion = async (version: number) => {
			await user.click(await screen.findByRole("link", { name: title(version) }));
			await findTitle(title(version));
		};

		await withdrawShownVersion(user);
		await openVersion(1);
		withdrawal.resolve();
		await waitFor(() => expect(mutationStates(queryClient)).toStrictEqual(["error"]));
		await screen.findByRole("button", WITHDRAW);
		expect(screen.queryByText(/was not withdrawn/u)).toBeNull();

		await openVersion(2);
		await screen.findByText(/was not withdrawn/u);
		await nextFrame();
		expect(notFoundShown()).toBeNull();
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
			texts.filter((text) =>
				/There are no observations to show|We could not find this page/u.test(text),
			),
		).toStrictEqual([]);
		expect(withdrawals.requests).toHaveLength(4);
	});
});
