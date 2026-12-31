import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { type DefaultBodyType, HttpResponse, http } from "msw";
import { afterEach, assert, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { getOwnResultQueryKey } from "@/api/@tanstack/react-query.gen";
import { refText } from "@/integrations/items/sentence";
import { articleRef } from "@/integrations/items/token-examples";
import { exampleReference } from "@/stories/integrations/test-data";

import type {
	PracticeGuidanceDto,
	PracticePageFeedback,
	ProfileReview,
	ProfileReviewDetail,
	ResultDetail,
	ReviewedPractice,
	ReviewReadinessBlocker,
	ReviewRef,
	UpdateGetStartedData,
	WorkspaceMembership,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import {
	clearDrafts,
	mainConversationDraftKey,
	readDraft,
} from "@/areas/mentor/lib/composer-drafts";
import { subjectOf } from "@/areas/mentor/lib/question-subject";
import { reviewRangeStart } from "@/areas/reviews/practice-profile/practice-profile-search";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { formatDayTime } from "@/lib/dates";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { detailResult, detailReview } from "@/stories/practice-detail-story-mock-data";
import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";
import {
	groups,
	groupStandings,
	OVERVIEW_FIXTURE,
	packagingGroup,
	practiceStandings,
	READY_REVIEW_READINESS,
} from "@/stories/practice-profile-story-mock-data";
import {
	openProfileReview,
	openProfileReviewDetail,
	profileReviews,
} from "@/stories/profile-reviews-story-mock-data";
import { STORY_NOW, daysBefore } from "@/stories/story-clock";
import { deferred } from "@/test/async";
import { levelsOpenedBy } from "@/test/detail-stack";
import { ObserverStub } from "@/test/observers";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter, loadRouteCode } from "@/test/router-harness";

// Mounting the real route pulls in the whole app shell and its lazy modules.

const PAGE = "/w/acme/practices?view=yours";

beforeAll(
	async () =>
		loadRouteCode(
			PAGE,
			"/w/acme/work?view=yours",
			"/w/acme/example",
			"/w/acme/onboarding",
			"/w/acme/conversation",
			"/w/acme/admin/settings",
		),
	ROUTE_RENDER_WAIT.timeout,
);

const stack = (router: { state: { location: { search: { detail?: unknown } } } }) =>
	stackInSearch(router.state.location.search.detail);

/** The page's address with these levels open over it. */
const pageWith = (levels: string[], rest = "") =>
	`${PAGE}&detail=${encodeURIComponent(JSON.stringify(levels))}${rest}`;

/** Long enough for a response to render once the route is up, short of the test's own timeout. */
const SETTLE_WAIT = { timeout: 5000 } as const;

const [first] = practiceStandings;
if (!first) {
	throw new Error("The fixtures carry at least one practice with a standing");
}
/** Narrowed once, so the helpers below can read it without a guard each. */
const practice = first;
const group = `practice-group:${packagingGroup.slug}`;
const practiceEntry = `practice:${practice.slug}`;

const [ownResult] = detailReview.results;
if (!ownResult) {
	throw new Error("The detail review carries a result");
}

/** The review before the open one, on the same merge request. */
const [, earlier] = profileReviews;
if (!earlier) {
	throw new Error("The fixtures carry a second review");
}

const [selected] = openProfileReviewDetail.results;
if (!selected) {
	throw new Error("The open review carries a result");
}

const groupReview: ProfileReview = {
	...detailReview,
	results: [{ ...ownResult, practiceSlug: practice.slug, practiceName: practice.name }],
};

const explanation = "The practice was checked against the complete change.";
const observation: ResultDetail = {
	...detailResult,
	id: ownResult.id,
	practiceSlug: practice.slug,
	practiceName: practice.name,
	explanation,
};

const laterObservation: ResultDetail = {
	...observation,
	id: "00000000-0000-4000-8000-000000000311",
	reviewId: "00000000-0000-4000-8000-000000000312",
	recordedAt: daysBefore(1),
	itemVersion: "revision-2",
	outcome: "MET",
	summary: "The package move and caching change now have separate commits.",
	explanation: "The package move comes first. The next commit adds the cache.",
	problems: [],
	severity: null,
	feedback: [],
	evidence: null,
};
const [originalProblem] = observation.problems;
if (!originalProblem) {
	throw new Error("The observation fixture needs a problem.");
}
const earlierObservation: ResultDetail = {
	...observation,
	currentness: "STALE",
	itemVersion: "revision-1",
	followUps: [
		{
			priorProblemId: originalProblem.id,
			resultId: laterObservation.id,
			comparison: "ABSENT",
			recordedAt: laterObservation.recordedAt,
			itemVersion: "revision-2",
		},
	],
};
const linkedObservations = (later: () => Response) =>
	http.get(RESULT, ({ params }) =>
		params.resultId === laterObservation.id ? later() : HttpResponse.json(earlierObservation),
	);

const reviewedPractices: ReviewedPractice[] = practiceStandings.map((standing) => ({
	slug: standing.slug,
	name: standing.name,
	group: groups.find((candidate) => candidate.slug === standing.groupSlug) ?? null,
	whyItMatters: null,
	whatGoodLooksLike: null,
}));

const pageOf = (reviews: ProfileReview[]) => ({
	content: reviews,
	page: 0,
	size: 10,
	totalElements: reviews.length,
	totalPages: 1,
});

function reviewDetailOf(reviewId: string): ProfileReviewDetail | undefined {
	if (reviewId === openProfileReview.review.id) {
		return openProfileReviewDetail;
	}
	const listed = profileReviews.find((entry) => entry.review.id === reviewId);
	return (
		listed && {
			...listed,
			practiceOutcomes: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
			trace: {
				item: listed.review.item,
				review: listed.review,
				events: [],
				results: listed.results,
			},
		}
	);
}

const REVIEW = "*/workspaces/:workspaceSlug/practice-profile/reviews/:reviewId";
const REVIEWS = "*/workspaces/:workspaceSlug/practice-profile/reviews";
const GROUP_REVIEWS = "*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews";
const RESULT = "*/workspaces/:workspaceSlug/practices/results/:resultId";
const GUIDANCE = "*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance";
const STANDINGS = "*/workspaces/:workspaceSlug/practices/standings";
const FEEDBACK_CARDS = "*/workspaces/:workspaceSlug/practices/feedback/practice-page";

/** The reader's own membership in the workspace, with the given role. */
const membership = (role: WorkspaceMembership["role"]) =>
	http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(ownMembership(role)));

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		// A returning reader, who hid Get started here: the cases about the page meet no card over it.
		// The cases about Get started answer that it shows.
		onboardingAnswers({ getStartedHidden: true }),
		// The surface exists only where practices review the work, and the shared fixture has them
		// off, so every case below has to say that this workspace reviews.
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		membership("MEMBER"),
		http.get("*/workspaces/:workspaceSlug/practices/reviewed", () =>
			HttpResponse.json(reviewedPractices),
		),
		http.get("*/workspaces/:workspaceSlug/practice-groups/standings", () =>
			HttpResponse.json(Object.values(groupStandings)),
		),
		http.get(STANDINGS, () => HttpResponse.json(practiceStandings)),
		http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get(FEEDBACK_CARDS, () => HttpResponse.json([])),
		http.get(GROUP_REVIEWS, () => HttpResponse.json(pageOf([groupReview]))),
		http.get(GUIDANCE, () =>
			HttpResponse.json({
				practiceSlug: practice.slug,
				visual: null,
				guide: null,
			} satisfies PracticeGuidanceDto),
		),
		http.get(REVIEWS, () => HttpResponse.json(pageOf(profileReviews))),
		http.get(REVIEW, ({ params }) => {
			const found = reviewDetailOf(String(params.reviewId));
			return found
				? HttpResponse.json(found)
				: HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
		}),
		http.get(RESULT, () => HttpResponse.json(observation)),
	);
});

afterEach(() => {
	clearDrafts();
	vi.useRealTimers();
});

/** Holds the day, so the start of a chosen timeframe is the same at the request and at the assertion. */
const holdTheDay = () => vi.useFakeTimers({ toFake: ["Date"], now: STORY_NOW });

async function renderProfile(path = PAGE) {
	const rendered = renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { level: 1, name: "Practices" }, ROUTE_RENDER_WAIT);
	return rendered;
}

async function chooseLast30Days() {
	await userEvent.click(await screen.findByRole("combobox", { name: "Timeframe" }, SETTLE_WAIT));
	await userEvent.click(await screen.findByRole("option", { name: "Last 30 days" }));
}

async function askForAnotherReview(label: string) {
	fireEvent.click(
		await screen.findByRole(
			"button",
			{ name: `Request another review: ${label}` },
			ROUTE_RENDER_WAIT,
		),
	);
}

const profilePeers = profileReviews.map(({ review }) => review.item.reference);
const profileWorkName = (item: ReviewRef["item"]) =>
	refText(item.reference, "short", undefined, profilePeers);

/** The words of the link that opens this review from the list. */
const openReviewName = ({ item, completedAt, createdAt }: ReviewRef) =>
	`See the reviewed practices for ${profileWorkName(item)}, ${formatDayTime(completedAt ?? createdAt, new Date(STORY_NOW))}`;

/** Opens the copy of the card with this name, and returns its section. */
async function openCopyOf(name: string) {
	const article = await screen.findByRole("article", { name }, ROUTE_RENDER_WAIT);
	await userEvent.click(within(article).getByRole("button", { name: "Copy on the work" }));
	return within(
		await within(article).findByRole("region", { name: "Copy on the work" }, SETTLE_WAIT),
	);
}

/** The open review's table of practices, once its results are in. */
const reviewTable = async () =>
	waitFor(() => {
		const loaded = screen.getByRole("table", { name: "Every practice in this review" });
		expect(loaded.getAttribute("aria-busy")).not.toBe("true");
		return loaded;
	}, ROUTE_RENDER_WAIT);

/** One piece of feedback on the page, about the practice the levels open. */
const feedback: PracticePageFeedback = {
	kind: "FEEDBACK",
	unverifiedHistory: false,
	// The address takes a card's id as a UUID, as the server writes them.
	id: "00000000-0000-4000-8000-000000000201",
	headline: "Pull requests bundle a fix with a refactor",
	body: "Reviewers had to follow two intentions in one diff.",
	nextStep: null,
	practiceSlug: practice.slug,
	practiceName: practice.name,
	groupSlug: packagingGroup.slug,
	groupName: packagingGroup.name,
	preparedAt: new Date("2026-09-09T14:10:00Z"),
	readAt: null,
	closedAt: null,
	closedBy: null,
	response: null,
	whyItMatters: null,
	whatGoodLooksLike: null,
	withdrawn: false,
	cleanNeeded: 3,
	cleanWork: [],
	evidence: [],
	copy: null,
};

/**
 * What the route owns and no story can see: which reads and writes the page makes, and how its
 * levels, tabs and filters are spelled in the address. What each level draws from its props is in
 * its stories, and what each hook does with an answer is in its own tests.
 */
describe("practice profile route", () => {
	it("opens the document from the review's stored source beside an identically numbered Outline document", async () => {
		const item = { id: "42", kind: articleRef.kind, reference: articleRef };
		const review = { ...openProfileReview.review, item };
		const peer = {
			...earlier.review,
			item: {
				id: "41",
				kind: item.kind,
				reference: exampleReference({
					provider: "OUTLINE",
					id: articleRef.id,
					kind: item.kind,
					title: articleRef.title,
					path: articleRef.path,
					host: "other.example.org",
					url: "https://other.example.org/page",
				}),
			},
		};
		const entry = { ...openProfileReview, review, results: [], feedback: [] };
		const detail: ProfileReviewDetail = {
			...openProfileReviewDetail,
			...entry,
			practiceOutcomes: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
			trace: { review, item, events: [], results: [] },
		};
		server.use(
			http.get(REVIEWS, () => HttpResponse.json(pageOf([{ ...entry, review: peer }, entry]))),
			http.get(`*/workspaces/:workspaceSlug/practice-profile/reviews/${review.id}`, () =>
				HttpResponse.json(detail),
			),
		);
		const { router } = await renderProfile(pageWith(["reviews:all"]));
		const open = await screen.findByRole(
			"link",
			{
				name: /^See the reviewed practices for .*seminar\.example\.org/u,
			},
			ROUTE_RENDER_WAIT,
		);
		screen.getByRole("link", { name: /^See the reviewed practices for .*other\.example\.org/u });
		fireEvent.click(open);
		await waitFor(() =>
			expect(router.history.location.pathname).toBe(`/w/acme/reviews/${review.id}`),
		);
		const title = await screen.findByRole(
			"heading",
			{ name: /Whose names appear on a map.*Quillroom.*seminar\.example\.org/u },
			ROUTE_RENDER_WAIT,
		);
		expect(within(title).getByRole("link").getAttribute("href")).toBe(
			`/w/acme/work/items/${item.id}`,
		);
	});

	it("sends a reader away when this workspace does not review practices, without delivering feedback", async () => {
		const practicePage = vi.fn(() => HttpResponse.json([]));
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { practicesEnabled: false })]),
			),
			http.get(FEEDBACK_CARDS, practicePage),
		);
		const { router } = renderRouteAtWithRouter(PAGE);

		// With practices off the page does not exist here, so the reader lands on the workspace home,
		// which is Activity for such a workspace, rather than on a profile with nothing to be about.
		await waitFor(() => {
			expect(router.state.location.pathname).toBe("/w/acme/work");
			expect(router.state.status).toBe("idle");
		}, ROUTE_RENDER_WAIT);
		// Reading the cards is what delivers them: a reader who is sent away must never have their
		// unread feedback marked delivered on the way out.
		expect(practicePage).not.toHaveBeenCalled();
	});

	it("opens an unassigned practice directly from all practice groups", async () => {
		server.use(
			http.get(STANDINGS, () =>
				HttpResponse.json([{ ...practice, groupSlug: null, groupName: null }]),
			),
		);
		const { router } = await renderProfile();
		fireEvent.click(
			await screen.findByRole("link", { name: "See all practice groups" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("Unassigned", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("No practices set up yet")).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: practice.name }));
		await waitFor(() =>
			expect(stack(router)).toStrictEqual(["practice-groups:all", practiceEntry]),
		);
	});

	it("opens the groups, a group, a practice and its observations, one history step for each level", async () => {
		const olderId = "00000000-0000-4000-8000-00000000abcd";
		const olderSummary = "The older observation waits for expansion";
		const adminGroups = vi.fn(() => HttpResponse.json([]));
		const guidanceAsked: unknown[] = [];
		const results: string[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups", adminGroups),
			http.get(GUIDANCE, ({ params }) => {
				guidanceAsked.push(params.practiceSlug);
				return HttpResponse.json(bundledGuidance);
			}),
			http.get(GROUP_REVIEWS, () =>
				HttpResponse.json(
					pageOf([
						groupReview,
						{
							...groupReview,
							review: earlier.review,
							feedback: [],
							results: groupReview.results.map((result) => ({
								...result,
								id: olderId,
								reviewId: earlier.review.id,
								item: earlier.review.item,
								summary: olderSummary,
							})),
						},
					]),
				),
			),
			http.get(RESULT, ({ params }) => {
				results.push(String(params.resultId));
				return HttpResponse.json({ ...observation, id: String(params.resultId) });
			}),
		);
		const { router } = await renderProfile();
		const entries = router.history.length;
		expect(
			levelsOpenedBy(
				await screen.findByRole("link", { name: /^Latest review/u }, ROUTE_RENDER_WAIT),
			),
		).toStrictEqual(["reviews:all"]);

		// The address names every tab but the default one.
		fireEvent.click(await screen.findByRole("tab", { name: /^Resolved/u }));
		await waitFor(() => expect(router.state.location.search.feedback).toBe("resolved"));
		fireEvent.click(await screen.findByRole("tab", { name: /^Open/u, selected: false }));
		await waitFor(() => expect(router.state.location.searchStr).toBe("?view=yours"));

		fireEvent.click(await screen.findByRole("link", { name: "See all practice groups" }));
		await waitFor(() => expect(stack(router)).toStrictEqual(["practice-groups:all"]));
		const table = await screen.findByRole(
			"table",
			{ name: "All practice groups" },
			ROUTE_RENDER_WAIT,
		);
		const openGroup = { name: `Open group ${packagingGroup.name}` };
		await within(table).findByRole("button", openGroup, ROUTE_RENDER_WAIT);
		const sorted = async (direction: string) =>
			waitFor(() =>
				expect(
					within(table)
						.getByRole("button", { name: /Standing/u })
						.closest("th")
						?.getAttribute("aria-sort"),
				).toBe(direction),
			);
		fireEvent.click(within(table).getByRole("button", { name: /Standing/u }));
		await sorted("descending");
		expect(router.state.location.search.dir).toBe("desc");
		fireEvent.click(within(table).getByRole("button", { name: /Standing/u }));
		await sorted("ascending");
		expect(router.state.location.searchStr).not.toContain("dir=");

		fireEvent.click(within(table).getByRole("button", openGroup));
		await waitFor(() => expect(stack(router)).toStrictEqual(["practice-groups:all", group]));
		expect(guidanceAsked).toStrictEqual([]);
		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: `Open practice ${practice.name}` },
				ROUTE_RENDER_WAIT,
			),
		);
		await waitFor(() =>
			expect(stack(router)).toStrictEqual(["practice-groups:all", group, practiceEntry]),
		);

		// The level opens on the feedback: no observation is read, and the introduction is the Guide's.
		const guide = await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT);
		expect(screen.queryByRole("region", { name: "Introduction" })).toBeNull();
		expect(results).toStrictEqual([]);
		fireEvent.click(guide);
		const introduction = await screen.findByRole("region", { name: "Introduction" }, SETTLE_WAIT);
		await within(introduction).findByRole("img", { name: bundledGuidance.visual.alt }, SETTLE_WAIT);
		expect(guidanceAsked).toStrictEqual([practice.slug]);

		// The newest observation is read when its tab opens, an older one only when its row does.
		fireEvent.click(
			await screen.findByRole("tab", { name: "Observations 2", selected: false }, SETTLE_WAIT),
		);
		await screen.findByText(explanation, undefined, SETTLE_WAIT);
		expect(results).toStrictEqual([ownResult.id]);
		// Feedback is answered on its card, not inside an observation.
		expect(screen.queryByRole("group", { name: /^Your response to the feedback/u })).toBeNull();
		fireEvent.click(
			await screen.findByRole("button", { name: new RegExp(`^${olderSummary}`, "u") }),
		);
		await waitFor(() => expect(results).toStrictEqual([ownResult.id, olderId]));

		// The three levels are three entries: a sort and a tab are views of an entry, not places.
		expect(router.history).toHaveLength(entries + 3);
		router.history.back();
		await waitFor(() => expect(stack(router)).toStrictEqual(["practice-groups:all", group]));
		router.history.back();
		await waitFor(() => expect(stack(router)).toStrictEqual(["practice-groups:all"]));
		// The list of groups belongs to an admin page, whose reads can ask for a passkey.
		expect(adminGroups).not.toHaveBeenCalled();

		// A level is a side panel, so the search opens over it.
		fireEvent.keyDown(await screen.findByRole("button", openGroup, ROUTE_RENDER_WAIT), {
			key: "k",
			code: "KeyK",
			ctrlKey: true,
		});
		await screen.findByRole("combobox", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT);
	});

	it("filters the reviews, asks for another one once, and opens it only from its own work", async () => {
		holdTheDay();
		const row = profileReviews.find((entry) =>
			refText(entry.review.item.reference, "short").endsWith("#890"),
		);
		assert(row, "The fixtures carry a review of #890");
		const { item } = row.review;
		const tracked = openProfileReview.review.item.id;
		expect(item.id).not.toBe(tracked);
		const requestedId = "0f2b7c1e-9a3d-4c5b-8e1f-2d6a7b8c9d01";
		const review: ProfileReviewDetail["review"] = {
			...openProfileReview.review,
			id: requestedId,
			item,
			origin: "REQUEST",
			status: "QUEUED",
			completedAt: undefined,
		};
		const listed: Record<string, string | null>[] = [];
		const asked: unknown[] = [];
		const answersAsk = (answer: Record<string, string>, options?: { once: boolean }) =>
			http.post(
				"*/workspaces/:workspaceSlug/practices/review-requests",
				async ({ request }) => {
					asked.push(await request.json());
					return HttpResponse.json(answer);
				},
				options,
			);
		server.use(
			http.get(REVIEWS, ({ request }) => {
				const params = new URL(request.url).searchParams;
				listed.push({
					itemId: params.get("itemId"),
					status: params.get("status"),
					since: params.get("since"),
				});
				return HttpResponse.json(pageOf(profileReviews));
			}),
			// The first answer is one that this version does not know.
			answersAsk({ status: "DEFERRED" }, { once: true }),
			answersAsk({ status: "SUBMITTED", reviewId: requestedId }),
			http.get(`*/workspaces/:workspaceSlug/practice-profile/reviews/${requestedId}`, () =>
				HttpResponse.json({
					...openProfileReviewDetail,
					review,
					results: [],
					feedback: [],
					trace: { item, review, events: [], results: [] },
					practiceOutcomes: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
				} satisfies ProfileReviewDetail),
			),
		);
		const { router } = renderRouteAtWithRouter(
			pageWith(["reviews:all"], `&reviewItem=${tracked}&reviewStatus=PARTIAL`),
		);
		await screen.findByRole("heading", { name: "Reviews of your work" }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(listed.at(-1)).toStrictEqual({ itemId: tracked, status: "PARTIAL", since: null }),
		);
		fireEvent.click(await screen.findByRole("button", { name: "Clear" }));
		await waitFor(() =>
			expect(listed.at(-1)).toStrictEqual({ itemId: null, status: null, since: null }),
		);
		expect(router.state.location.search.reviewItem).toBeUndefined();
		expect(router.state.location.search.reviewStatus).toBeUndefined();
		await chooseLast30Days();
		await waitFor(() =>
			expect(listed.at(-1)).toStrictEqual({
				itemId: null,
				status: null,
				since: reviewRangeStart(STORY_NOW, "30d").toISOString(),
			}),
		);

		await askForAnotherReview(profileWorkName(item));
		await screen.findByText("Answer not recognized", undefined, SETTLE_WAIT);
		expect(screen.queryByText("Review requested")).toBeNull();
		expect(screen.queryByRole("note")).toBeNull();

		await askForAnotherReview(profileWorkName(item));
		const note = await screen.findByRole("note", undefined, SETTLE_WAIT);
		expect(asked).toStrictEqual([{ itemId: item.id }, { itemId: item.id }]);
		expect(stack(router)).toStrictEqual(["reviews:all"]);
		fireEvent.click(within(note).getByRole("link", { name: "View requested review" }));
		await waitFor(() =>
			expect(router.history.location.pathname).toBe(`/w/acme/reviews/${requestedId}`),
		);
		await screen.findByText(
			"Observations appear here as the review reaches each practice.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(screen.queryByRole("note")).toBeNull());

		// Back returns to the list with its filters.
		router.history.back();
		await waitFor(() => expect(stack(router)).toStrictEqual(["reviews:all"]));
		expect(router.state.location.search.reviewSince).toBe("30d");

		// A review of other work is not where this ask was made.
		const opened = openProfileReview.review;
		fireEvent.click(
			await screen.findByRole("link", { name: openReviewName(opened) }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() =>
			expect(router.history.location.pathname).toBe(`/w/acme/reviews/${opened.id}`),
		);
		await reviewTable();
		await waitFor(() => expect(screen.queryByRole("note")).toBeNull());
		expect(asked).toHaveLength(2);
	});

	it("opens the selected observation inside its review and keeps the link on that review", async () => {
		const results: string[] = [];
		server.use(
			http.get(REVIEW, () => HttpResponse.json(openProfileReviewDetail)),
			http.get(RESULT, ({ params }) => {
				results.push(String(params.resultId));
				return HttpResponse.json({
					...observation,
					id: selected.id,
					item: selected.item,
					practiceSlug: selected.practiceSlug,
					practiceName: selected.practiceName,
					reviewId: selected.reviewId,
				});
			}),
		);
		const path = `/w/acme/reviews/${openProfileReview.review.id}`;
		const { router } = renderRouteAtWithRouter(path);
		const link = await screen.findByRole(
			"link",
			{ name: `Open observation for ${selected.practiceName}` },
			ROUTE_RENDER_WAIT,
		);
		expect(results).toStrictEqual([]);
		expect(link.getAttribute("href")).toBe(`${path}#result-${selected.id}`);
		fireEvent.click(link);
		await waitFor(() => expect(router.state.location.hash).toBe(`result-${selected.id}`));
		expect(router.state.location.pathname).toBe(path);
		await waitFor(() => expect(results).toStrictEqual([selected.id]));
		await screen.findByText(explanation, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog")).toBeNull();
		router.history.back();
		await waitFor(() => expect(screen.queryByText(explanation)).toBeNull());
	});

	it("keeps a different review’s observation out of a shared result link", async () => {
		server.use(
			http.get(REVIEW, () => HttpResponse.json(openProfileReviewDetail)),
			http.get(RESULT, () =>
				HttpResponse.json({
					...observation,
					id: selected.id,
					item: selected.item,
					practiceSlug: selected.practiceSlug,
					reviewId: laterObservation.reviewId,
				}),
			),
		);
		renderRouteAtWithRouter(`/w/acme/reviews/${openProfileReview.review.id}#result-${selected.id}`);
		await screen.findByText(
			"This observation does not match the entry in this review.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByText(explanation)).toBeNull();
	});

	it("opens the exact observation of a review, and returns to that review", async () => {
		const results: string[] = [];
		server.use(
			http.get(REVIEW.replace(":reviewId", openProfileReview.review.id), () =>
				HttpResponse.json({
					...openProfileReviewDetail,
					results: openProfileReviewDetail.results,
				}),
			),
			http.get(RESULT, ({ params }) => {
				results.push(String(params.resultId));
				return HttpResponse.json({
					...observation,
					id: selected.id,
					item: selected.item,
					practiceSlug: selected.practiceSlug,
					practiceName: selected.practiceName,
				});
			}),
		);
		const openReview = ["reviews:all", `review:${openProfileReview.review.id}`];
		const { router } = renderRouteAtWithRouter(
			pageWith(openReview, "&reviewPractice=thin&feedback=resolved"),
		);
		const link = await screen.findByRole(
			"link",
			{ name: `Open observation for ${selected.practiceName}` },
			ROUTE_RENDER_WAIT,
		);
		expect(results).toStrictEqual([]);
		fireEvent.click(link);

		await screen.findByText(explanation, undefined, ROUTE_RENDER_WAIT);
		expect(stack(router)).toStrictEqual([...openReview, `practice:${selected.practiceSlug}`]);
		// By the id of its work too, so "#15" never also keeps "#150".
		expect(router.state.location.search).toMatchObject({
			observation: selected.id,
			observationQuery: refText(selected.item.reference, "short"),
			observationWork: selected.item.id,
		});
		expect(results).toStrictEqual([selected.id]);

		router.history.back();
		await reviewTable();
		expect(stack(router)).toStrictEqual(openReview);
		expect(router.state.location.search.observation).toBeUndefined();
	});

	it("opens a private draft about the observation and keeps the question out of the address", async () => {
		const { router, queryClient } = renderRouteAtWithRouter(
			pageWith([practiceEntry], `&practiceTab=results&observation=${observation.id}`),
		);
		await screen.findByText(explanation, undefined, ROUTE_RENDER_WAIT);
		// The feed replaces the standalone observation with its row when it arrives.
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		fireEvent.click(await screen.findByRole("button", { name: "Ask Hephaestus" }, SETTLE_WAIT));
		await waitFor(
			() => expect(router.state.location.href).toBe("/w/acme/conversation"),
			SETTLE_WAIT,
		);
		expect(readDraft(mainConversationDraftKey("acme"))).toBe(
			"What can I learn from this observation?",
		);
		expect(subjectOf("acme")?.about).toStrictEqual({
			itemId: observation.item.id,
			part: `result:${observation.id}`,
			revision: undefined,
		});
	});

	it("offers the matching practice guide without a conversation when the member chose No AI", async () => {
		const reason = "A small change gives reviewers time to check each branch.";
		server.use(
			onboardingAnswers({ getStartedHidden: true, conversationRefusal: "NO_AI" }),
			http.get(STANDINGS, () => HttpResponse.json([{ ...practice, whyItMatters: reason }])),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			pageWith([practiceEntry], `&practiceTab=results&observation=${observation.id}`),
		);
		await screen.findByText(explanation, undefined, ROUTE_RENDER_WAIT);
		// The feed replaces the standalone observation with its row when it arrives.
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		expect(screen.queryByRole("button", { name: "Ask Hephaestus" })).toBeNull();
		const guide = await screen.findByText(new RegExp(reason, "u"), undefined, SETTLE_WAIT);
		fireEvent.click(within(guide).getByRole("button", { name: practice.name }));
		await waitFor(() =>
			expect(router.state.location.search).toMatchObject({
				practiceTab: "guide",
				observation: observation.id,
			}),
		);
	});

	it("keeps a linked observation through the Guide and a timeframe, and lets go of it on a search and on close", async () => {
		holdTheDay();
		const since: (string | null)[] = [];
		server.use(
			http.get(GROUP_REVIEWS, ({ request }) => {
				since.push(new URL(request.url).searchParams.get("since"));
				return HttpResponse.json(pageOf([groupReview]));
			}),
			http.get(GUIDANCE, () => HttpResponse.json(bundledGuidance)),
		);
		const { router, queryClient } = renderRouteAtWithRouter(
			pageWith([group, practiceEntry], `&practiceTab=results&observation=${observation.id}`),
		);
		const search = () => router.state.location.search;
		await screen.findByText(explanation, undefined, ROUTE_RENDER_WAIT);

		fireEvent.click(await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT));
		await screen.findByRole("heading", { level: 4, name: "How to do it" }, SETTLE_WAIT);
		await waitFor(() => expect(screen.queryByText(explanation)).toBeNull());
		expect(search()).toMatchObject({ practiceTab: "guide", observation: observation.id });
		fireEvent.click(screen.getByRole("tab", { name: /^Observations/u }));
		await screen.findByText(explanation, undefined, SETTLE_WAIT);

		await chooseLast30Days();
		await waitFor(() =>
			expect(since.at(-1)).toBe(reviewRangeStart(STORY_NOW, "30d").toISOString()),
		);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		expect(search()).toMatchObject({
			practiceTab: "results",
			observation: observation.id,
			observationSince: "30d",
		});

		fireEvent.change(
			await screen.findByRole("searchbox", { name: "Search observations" }, SETTLE_WAIT),
			{ target: { value: "#1" } },
		);
		await waitFor(() => expect(search().observationQuery).toBe("#1"));
		expect(search().observation).toBeUndefined();
		expect(search().observationWork).toBeUndefined();

		// Arrived by address: nothing behind the level to go back to, so closing writes a new entry.
		fireEvent.click(screen.getByRole("button", { name: "Back" }));
		await waitFor(() => expect(stack(router)).toStrictEqual([group]));
		expect(router.state.location.searchStr).not.toMatch(/practiceTab|observation/u);
	});

	it("goes from a card to its observation past the filters, back to the card, and Back to the observation", async () => {
		const conversationFeedbackId = "00000000-0000-4000-8000-000000000202";
		const scrolledTo: string[] = [];
		using _scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
			this: Element,
		) {
			scrolledTo.push(this.textContent);
		});
		server.use(
			http.get(STANDINGS, () =>
				HttpResponse.json([{ ...practice, groupSlug: null, groupName: null }]),
			),
			http.get(FEEDBACK_CARDS, () =>
				HttpResponse.json([
					{
						...feedback,
						evidence: [
							{
								resultId: observation.id,
								reviewId: observation.reviewId,
								item: observation.item,
								recordedAt: observation.recordedAt,
								summary: observation.summary,
							},
						],
					},
				]),
			),
			http.get(RESULT, () =>
				HttpResponse.json({
					...observation,
					feedback: [
						["PRACTICE_PAGE", feedback.id],
						["CONVERSATION", conversationFeedbackId],
					].map(([destination, id]) => ({
						id,
						destination,
						state: "DELIVERED",
						deliveredAt: "2026-09-09T14:20:00Z",
						copies: [],
					})),
				}),
			),
		);
		const { router } = renderRouteAtWithRouter(
			pageWith([practiceEntry], "&practiceTab=results&observationOutcome=MET&observationSince=30d"),
		);
		await screen.findByText("No observations match your filters", undefined, ROUTE_RENDER_WAIT);
		fireEvent.click(screen.getByRole("tab", { name: /^Feedback/u }));
		const cards = await screen.findByRole("tabpanel", { name: /^Feedback/u });
		fireEvent.click(
			await within(cards).findByRole("button", { name: /^Open the observation on /u }),
		);

		await screen.findByText(explanation, undefined, SETTLE_WAIT);
		expect(router.state.location.search.observation).toBe(observation.id);
		expect(router.state.location.searchStr).not.toMatch(/observationOutcome|observationSince/u);
		// The observation stands on its own until its history loads and draws its row again.
		await waitFor(() => expect(screen.getAllByRole("list", { name: "Reviews" })).toHaveLength(1));
		expect(
			screen.getByRole("link", { name: "Read it in your conversation" }).getAttribute("href"),
		).toBe("/w/acme/conversation");

		scrolledTo.length = 0;
		fireEvent.click(screen.getByRole("link", { name: "Read it on this practice’s Feedback tab" }));
		await waitFor(
			() =>
				expect(screen.getByRole("tab", { name: /^Feedback/u }).getAttribute("aria-selected")).toBe(
					"true",
				),
			SETTLE_WAIT,
		);
		await waitFor(() => expect(scrolledTo.join("\n")).toContain(feedback.headline), SETTLE_WAIT);
		// The address lets go of the card on arrival, so a reload does not mark it again.
		await waitFor(() => expect(router.state.location.search.feedbackCard).toBeUndefined());

		router.history.back();
		await waitFor(() => expect(router.state.location.search.practiceTab).toBe("results"));
		await screen.findByText(explanation, undefined, SETTLE_WAIT);
	});

	it("opens the author's later observation from the problem it checked", async () => {
		server.use(linkedObservations(() => HttpResponse.json(laterObservation)));
		const { router, queryClient } = renderRouteAtWithRouter(
			pageWith([practiceEntry], `&practiceTab=results&observation=${observation.id}`),
		);
		await screen.findByText(String(laterObservation.summary), undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		const problemRow = screen.getByRole("list", { name: "Problems" }).children[0];
		assert(problemRow instanceof HTMLElement);
		fireEvent.click(within(problemRow).getByRole("link", { name: "Open later observation" }));
		await waitFor(
			() => expect(router.state.location.search.observation).toBe(laterObservation.id),
			SETTLE_WAIT,
		);
		await screen.findByText(String(laterObservation.explanation), undefined, SETTLE_WAIT);
	});

	it("removes the later observation when even an admin loses access to that work", async () => {
		server.use(
			membership("ADMIN"),
			linkedObservations(() => HttpResponse.json(laterObservation)),
		);
		const { queryClient } = renderRouteAtWithRouter(
			pageWith([practiceEntry], `&practiceTab=results&observation=${observation.id}`),
		);
		await screen.findByText(String(laterObservation.summary), undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		server.use(
			linkedObservations(() =>
				HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
			),
		);
		await act(async () => queryClient.invalidateQueries());
		await waitFor(() => expect(screen.queryByText(String(laterObservation.summary))).toBeNull());
		expect(screen.queryByRole("link", { name: "Open later observation" })).toBeNull();
		expect(screen.queryByText("This review did not report the same problem.")).toBeNull();
		screen.getByText(explanation);
	});

	it("shows nothing of an observation that belongs elsewhere or that the reader may not open", async () => {
		const canary = "UNRELATED_OBSERVATION_CANARY";
		const answers = (identity: Partial<ResultDetail>) =>
			http.get(RESULT, () =>
				HttpResponse.json({ ...observation, ...identity, explanation: canary }),
			);
		server.use(answers({ practiceSlug: "another-practice" }));
		const { queryClient } = renderRouteAtWithRouter(
			pageWith([practiceEntry], `&practiceTab=results&observation=${observation.id}`),
		);
		const elsewhere = "This observation does not belong to this practice. Open it from its review.";
		// First as a row of the practice's history, then as one that the history does not hold.
		const history = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await within(history).findByText(elsewhere, undefined, SETTLE_WAIT);
		expect(screen.queryByText(canary)).toBeNull();

		server.use(
			http.get(GROUP_REVIEWS, () => HttpResponse.json(pageOf([]))),
			answers({ id: "00000000-0000-4000-8000-00000000ffff" }),
		);
		await act(async () => queryClient.invalidateQueries());
		await waitFor(() => expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull());
		await screen.findByText(elsewhere, undefined, SETTLE_WAIT);
		expect(screen.queryByText(canary)).toBeNull();

		const key = getOwnResultQueryKey({ path: { workspaceSlug: "acme", resultId: observation.id } });
		expect(queryClient.getQueryData(key)).toMatchObject({ explanation: canary });
		server.use(
			http.get(RESULT, () =>
				HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
			),
		);
		await act(async () => queryClient.invalidateQueries());
		await screen.findByText("You do not have access to this observation", undefined, SETTLE_WAIT);
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull();
		expect(queryClient.getQueryData(key)).toBeUndefined();
	});

	it("drops what an address does not know, and says that a practice never applied to the reader's work", async () => {
		const [, neverApplied] = practiceStandings.filter(
			(each) => each.groupSlug === packagingGroup.slug,
		);
		assert(neverApplied, "The fixtures carry a second practice in the packaging group");
		const results = vi.fn(() => HttpResponse.json(observation));
		server.use(
			http.get(STANDINGS, () =>
				HttpResponse.json([
					...practiceStandings.filter((each) => each.slug !== neverApplied.slug),
					{ ...neverApplied, standing: "NO_OPPORTUNITY", doesNotApplyOnly: true },
				]),
			),
			http.get(RESULT, results),
		);
		const { router } = renderRouteAtWithRouter(
			pageWith(
				[group, `practice:${neverApplied.slug}`],
				"&practiceTab=about&observation=not-a-uuid",
			),
		);
		await screen.findByRole("heading", { name: neverApplied.name }, ROUTE_RENDER_WAIT);
		const tab = await screen.findByRole("tab", { name: /^Feedback/u }, SETTLE_WAIT);
		expect(tab.getAttribute("aria-selected")).toBe("true");
		await waitFor(() => expect(router.state.location.searchStr).not.toContain("practiceTab"));
		expect(router.state.location.search.observation).toBeUndefined();
		expect(results).not.toHaveBeenCalled();

		fireEvent.click(await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT));
		// In the tab, not the badge's own description in the level's header.
		await within(await screen.findByRole("tabpanel", { name: "Guide" })).findByText(
			"This practice has no standing from your work in the last 90 days. The observations used for your standing show that this practice did not apply to your work.",
		);

		// Its group folds it away with the practices that have no standing.
		fireEvent.click(screen.getByRole("button", { name: "Back" }));
		const fold = await screen.findByRole(
			"button",
			{ name: "Practices with no standing yet" },
			SETTLE_WAIT,
		);
		expect(fold.getAttribute("aria-expanded")).toBe("false");
		expect(screen.queryByRole("button", { name: `Open practice ${neverApplied.name}` })).toBeNull();
	});
});

describe("a feedback card", () => {
	it("saves one rating for two presses, and opens the practice's guide from Learn more", async () => {
		const written: unknown[] = [];
		const held = deferred();
		server.use(
			http.get(FEEDBACK_CARDS, () => HttpResponse.json([feedback])),
			http.get(GUIDANCE, () => HttpResponse.json(bundledGuidance)),
			http.put(
				"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/response",
				async ({ request, params }) => {
					const body = await request.json();
					written.push([params.feedbackId, body]);
					await held.promise;
					return HttpResponse.json(body);
				},
			),
		);
		const { router } = await renderProfile();
		const helpful = await screen.findByRole("button", { name: "Helpful" }, ROUTE_RENDER_WAIT);
		await userEvent.click(helpful);

		// Pressed and held before the server answers: a second press sends nothing.
		await waitFor(() => expect(helpful.getAttribute("aria-pressed")).toBe("true"));
		await waitFor(() => expect(helpful.getAttribute("aria-disabled")).toBe("true"));
		await userEvent.click(helpful);
		held.resolve();
		await waitFor(() => expect(helpful.getAttribute("aria-disabled")).not.toBe("true"));
		expect(written).toStrictEqual([[feedback.id, { usefulness: "HELPFUL", adminsMayRead: true }]]);

		fireEvent.click(screen.getByRole("button", { name: "Learn more about this practice" }));
		const guide = await screen.findByRole("tab", { name: "Guide" }, ROUTE_RENDER_WAIT);
		expect(guide.getAttribute("aria-selected")).toBe("true");
		await waitFor(() => expect(router.state.location.search.practiceTab).toBe("guide"));
		expect(stack(router)).toStrictEqual([group, practiceEntry]);
	});

	it("reads a copy only when its card is opened, and shows it without a command", async () => {
		const COPY_ONLY = "00000000-0000-4000-8000-000000000403";
		const item = {
			id: "pr-42",
			kind: "scm.pull_request",
			reference: exampleReference({
				provider: "GITHUB",
				kind: "scm.pull_request",
				id: "pr-42",
				nativeLabel: "#42",
			}),
		} as const;
		const summary = { state: "WITHDRAWN", deadline: null, removable: false };
		const cardReads: string[] = [];
		server.use(
			http.get(FEEDBACK_CARDS, () =>
				HttpResponse.json([
					{ ...feedback, copy: summary },
					{
						kind: "COPY_ONLY",
						id: COPY_ONLY,
						item,
						preparedAt: feedback.preparedAt,
						copy: summary,
						disagreeWith: null,
					},
				]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card", ({ params }) => {
				cardReads.push(String(params.feedbackId));
				return HttpResponse.json({
					copyState: "WITHDRAWN",
					item,
					words: { notes: [] },
					withdrawnAt: "2026-12-01T11:00:00Z",
					withdrawnBy: "PERSON",
				});
			}),
		);
		const copyOnlyHeading = "This page no longer shows this feedback";

		const { queryClient } = await renderProfile();
		// Closed, a card says the state from the page's own read, and reads nothing of the copy.
		await screen.findByRole("button", { name: "Copy on the work" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		expect(cardReads).toStrictEqual([]);
		expect(screen.queryByRole("article", { name: copyOnlyHeading })).toBeNull();

		const onCard = await openCopyOf(feedback.headline);
		await onCard.findByText("You took the copy off the work.", undefined, SETTLE_WAIT);
		expect(cardReads).toStrictEqual([feedback.id]);
		expect(onCard.queryByRole("button", { name: /remove|retry|take .*off/iu })).toBeNull();

		// A card whose feedback the page no longer shows is under All only.
		await userEvent.click(screen.getByRole("tab", { name: /^All/u }));
		const onCopyOnly = await openCopyOf(copyOnlyHeading);
		await onCopyOnly.findByText("You took the copy off the work.", undefined, SETTLE_WAIT);
		expect(onCopyOnly.queryByRole("button", { name: /remove|retry|take .*off/iu })).toBeNull();
	});

	it("answers the feedback on the work from a card that shows only its copy", async () => {
		const ON_WORK = "00000000-0000-4000-8000-000000000404";
		const item = {
			id: "pr-42",
			kind: "scm.pull_request",
			reference: exampleReference({
				provider: "GITHUB",
				kind: "scm.pull_request",
				id: "pr-42",
				nativeLabel: "#42",
			}),
		} as const;
		const recorded = { usefulness: "HELPFUL", comment: "Said before", adminsMayRead: true };
		const answerId = "00000000-0000-4000-8000-000000000404";
		const written: unknown[] = [];
		const answerWrites = (reply: () => HttpResponse<DefaultBodyType>) => {
			server.use(
				http.put(
					"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/response",
					async ({ request, params }) => {
						written.push([params.feedbackId, await request.json()]);
						return reply();
					},
				),
			);
		};
		server.use(
			http.get(FEEDBACK_CARDS, () =>
				HttpResponse.json([
					{
						kind: "COPY_ONLY",
						id: "00000000-0000-4000-8000-000000000403",
						item,
						preparedAt: feedback.preparedAt,
						copy: { state: "POSTED", deadline: null, removable: true },
						disagreeWith: ON_WORK,
					},
				]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card", () =>
				HttpResponse.json({
					copyState: "POSTED",
					item,
					postedAt: feedback.preparedAt,
					copies: [
						{
							id: "copy-1",
							kind: "SUMMARY",
							externalUrl: "https://github.com/acme/app/pull/42#issuecomment-1",
							postedAt: feedback.preparedAt,
						},
					],
					problems: [],
				}),
			),
			http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/response", () =>
				HttpResponse.json({ ...recorded, id: answerId }),
			),
		);
		await renderProfile();
		await userEvent.click(await screen.findByRole("tab", { name: /^All/u }, ROUTE_RENDER_WAIT));
		const confirm = async () => {
			await userEvent.click(await screen.findByRole("button", { name: "Disagree" }));
			const dialog = within(await screen.findByRole("alertdialog"));
			await dialog.findByRole("link", { name: /View it on the work/u }, SETTLE_WAIT);
			await userEvent.click(dialog.getByRole("button", { name: "Disagree and remove" }));
		};

		answerWrites(() =>
			HttpResponse.json({ detail: "This feedback was withdrawn." }, { status: 409 }),
		);
		await confirm();
		await screen.findByText("This feedback was withdrawn.", undefined, SETTLE_WAIT);
		answerWrites(() => HttpResponse.json({ ...recorded, resolution: "DISAGREE" }));
		await confirm();

		// The answer that stands keeps its rating and note: the write replaces the whole response.
		const answer = [
			ON_WORK,
			{ ...recorded, resolution: "DISAGREE", removeComment: true, replacesId: answerId },
		];
		await waitFor(() => expect(written).toStrictEqual([answer, answer]), SETTLE_WAIT);
	});
});

/** The overview of a member who has no recorded review yet, with the server's word on readiness. */
const dayOneOverview = (blocker: ReviewReadinessBlocker | null) =>
	http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
		HttpResponse.json({
			...OVERVIEW_FIXTURE,
			latestReview: null,
			reviewReadiness: { ...READY_REVIEW_READINESS, blocker },
		}),
	);

/** The member onboarding read, with the reader's AI choice and accounts as the server reports them. */
const onboardingAnswers = (overrides: Partial<WorkspaceOnboarding>) =>
	http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
		HttpResponse.json({ ...workspaceOnboarding(), ...overrides }),
	);

/** The member onboarding of one reader, whose choice the server keeps for each of their devices. */
function keepGetStartedChoice(overrides: Partial<WorkspaceOnboarding>) {
	const kept = { hidden: false };
	const answer = () =>
		HttpResponse.json({
			...workspaceOnboarding(),
			...overrides,
			getStartedHidden: kept.hidden,
		});
	server.use(
		http.get("*/workspaces/acme/onboarding/me", answer),
		http.put<never, UpdateGetStartedData["body"]>(
			"*/workspaces/acme/onboarding/me/get-started",
			async ({ request }) => {
				const { hidden } = await request.json();
				kept.hidden = hidden;
				return answer();
			},
		),
	);
	return kept;
}

/** The address of a link of the app, to read its path and search. */
const addressOf = (link: HTMLElement) =>
	new URL(String(link.getAttribute("href")), "https://app.invalid");

/** The card in the sidebar, by the count that it shows. */
const getStartedCard = async (count: string) => {
	const card = await screen.findByRole("progressbar", { name: "Steps done" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(card.getAttribute("aria-valuetext")).toBe(count));
	// The stylesheet, which jsdom does not load, shows either the card or the icon of the narrow sidebar.
	const [link] = screen.getAllByRole("link", { name: "Get started" });
	if (link === undefined) {
		throw new Error("The card has no link.");
	}
	return link;
};

/** Opens the page with every step from the card, as a reader does. */
async function openGetStarted(count: string) {
	fireEvent.click(await getStartedCard(count));
	return screen.findByRole("region", { name: "Get started" }, ROUTE_RENDER_WAIT);
}

const expectNoCard = async () =>
	waitFor(() => expect(screen.queryByRole("link", { name: "Get started" })).toBeNull());

describe("Get started", () => {
	beforeEach(() => server.use(onboardingAnswers({})));

	it("waits in the sidebar, and hides until the reader shows it again", async () => {
		server.use(dayOneOverview("NO_AI"));
		const kept = keepGetStartedChoice({
			aiOptions: [
				{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: true, models: [] },
			],
		});
		const { router, queryClient } = await renderProfile();
		const choice = addressOf(
			await screen.findByRole("link", { name: "Change your AI choice" }, ROUTE_RENDER_WAIT),
		);
		expect([choice.pathname, choice.searchParams.get("returnTo")]).toStrictEqual([
			"/w/acme/onboarding",
			PAGE,
		]);
		await getStartedCard("0 of 1");
		expect(screen.getByText("Next: Choose which AI may answer your questions")).not.toBeNull();
		const hide = screen.getByRole("button", { name: "Hide Get started" });
		act(() => hide.focus());
		fireEvent.click(hide);
		const undo = await screen.findByRole("button", { name: "Undo" });
		await expectNoCard();
		expect(kept.hidden).toBe(true);
		await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("main")));
		fireEvent.click(undo);
		await getStartedCard("0 of 1");
		expect(kept.hidden).toBe(false);

		// An update from another device must leave focus on the reader's current task.
		const changeChoice = screen.getByRole("link", { name: "Change your AI choice" });
		act(() => changeChoice.focus());
		kept.hidden = true;
		await act(async () => queryClient.invalidateQueries());
		await expectNoCard();
		expect(document.activeElement).toBe(changeChoice);
		await router.navigate({
			to: "/w/$workspaceSlug/onboarding",
			params: { workspaceSlug: "acme" },
		});
		const section = await screen.findByRole("region", { name: "Get started" }, ROUTE_RENDER_WAIT);
		fireEvent.click(within(section).getByRole("button", { name: "Show it again" }));
		await waitFor(() =>
			expect(within(section).queryByRole("button", { name: "Show it again" })).toBeNull(),
		);
		expect(kept.hidden).toBe(false);
		await router.navigate({
			to: "/w/$workspaceSlug/practices",
			params: { workspaceSlug: "acme" },
		});
		await getStartedCard("0 of 1");
	});

	it("moves from Help to the Get started heading", async () => {
		const user = userEvent.setup();
		server.use(dayOneOverview(null));
		await renderProfile();
		await getStartedCard("0 of 1");
		await user.click(screen.getByRole("button", { name: /^The Octocat/u }));
		await user.click(await screen.findByRole("menuitem", { name: "Help" }));
		await user.click(await screen.findByRole("menuitem", { name: /^Get started/u }));
		const heading = await screen.findByRole(
			"heading",
			{ level: 2, name: "Get started" },
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(document.activeElement).toBe(heading));
	});

	it("walks a new member through the example and back, without reading or changing anything of theirs", async () => {
		server.use(
			dayOneOverview(null),
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", { practicesEnabled: true }),
					workspaceListItem("lab", {
						id: 2,
						sites: [
							exampleReference({ provider: "GITLAB", kind: "site", id: "2", host: "gitlab.com" }),
						],
						practicesEnabled: true,
					}),
				]),
			),
		);
		const seen: { method: string; path: string }[] = [];
		const record = ({ request }: { request: Request }) => {
			seen.push({ method: request.method, path: new URL(request.url).pathname });
		};
		server.events.on("request:start", record);
		try {
			const { router } = renderRouteAtWithRouter("/w/acme/work");
			// The first review waits for the member's own work, so the example is the step to take.
			const enter = within(await openGetStarted("0 of 1")).getByRole("link", {
				name: "Follow an example of feedback",
			});
			expect(addressOf(enter).searchParams.get("returnTo")).toBe("/w/acme/onboarding");
			fireEvent.click(enter);
			await screen.findByRole(
				"heading",
				{ level: 2, name: "The feedback card" },
				ROUTE_RENDER_WAIT,
			);
			expect(router.state.location.pathname).toBe("/w/acme/example");
			// The example's card draws no rating, no Disagree and no comment box: nothing in it can write.
			expect(screen.queryByRole("button", { name: /useful|helpful|disagree/iu })).toBeNull();
			expect(screen.queryByRole("textbox")).toBeNull();

			await userEvent.click(screen.getByRole("link", { name: /^Next: What the review found/u }));
			const found = await screen.findByRole("heading", {
				level: 2,
				name: /^What the review found on #34/u,
			});
			await waitFor(() => expect(document.activeElement).toBe(found));

			// The example uses the new workspace’s source and switches back with the browser history.
			await act(async () =>
				router.navigate({
					to: "/w/$workspaceSlug/example",
					params: { workspaceSlug: "lab" },
					search: { view: "evidence" },
				}),
			);
			await screen.findByRole(
				"heading",
				{ level: 2, name: /^What the review found on !34/u },
				ROUTE_RENDER_WAIT,
			);
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/lab/example"));
			router.history.back();
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/example"));
			await screen.findByRole(
				"heading",
				{ level: 2, name: /^What the review found on #34/u },
				ROUTE_RENDER_WAIT,
			);

			fireEvent.click(screen.getByRole("link", { name: /^Next: The revised work/u }));
			await screen.findByRole("heading", { level: 2, name: /^The revised work/u });
			screen.getByRole("region", { name: "This is an example, not your work" });
			fireEvent.click(screen.getByRole("link", { name: "Leave the example" }));
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/onboarding"));
			// The first review is still the step to take.
			const again = await screen.findByRole("region", { name: "Get started" }, ROUTE_RENDER_WAIT);
			expect(
				within(again).getByText("Your first practice review").closest("li")?.textContent,
			).toMatch(/To do/u);
		} finally {
			server.events.removeListener("request:start", record);
		}
		// Reading the feedback feed delivers it, so it is never read; nothing is written or sent, and
		// no question goes to the AI.
		expect(seen.filter(({ method }) => method !== "GET")).toStrictEqual([]);
		expect(
			seen.filter(({ path }) => /\/practices\/feedback|\/conversation\/turns/u.test(path)),
		).toStrictEqual([]);
	});

	// A read of an admin page asks an admin without a recent confirmation for a passkey step-up. The
	// setup read does not: any member may send it.
	it("offers setup to an admin and not to a member, and reads for an admin only the workspace setup beside a member's reads", async () => {
		const reads = { member: new Set<string>(), admin: new Set<string>() };
		let reader: keyof typeof reads = "member";
		const record = ({ request }: { request: Request }) => {
			reads[reader].add(new URL(request.url).pathname);
		};
		server.use(dayOneOverview("REVIEWS_OFF"));
		server.events.on("request:start", record);
		try {
			const { router, queryClient } = await renderProfile();
			await screen.findByText("Practice reviews are off here", undefined, ROUTE_RENDER_WAIT);
			screen.getByText(/Ask a workspace admin to turn reviews on\./u);
			expect(screen.queryByRole("link", { name: "setup summary" })).toBeNull();
			await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
			expect(screen.queryByRole("link", { name: "Get started" })).toBeNull();

			reader = "admin";
			server.use(
				membership("ADMIN"),
				http.get("*/workspaces/acme/setup", () => HttpResponse.json({ open: true })),
				onboardingAnswers({
					links: [
						{
							available: false,
							connectionId: 8,
							displayName: "Slack",
							linked: false,
							providerType: "SLACK",
							reference: exampleReference({
								provider: "SLACK",
								kind: "tool",
								id: "8",
								title: "Slack",
							}),
							required: true,
						},
					],
				}),
			);
			await act(async () => {
				await queryClient.invalidateQueries();
				await router.invalidate();
			});
			const setup = await screen.findByRole("link", { name: "setup summary" }, ROUTE_RENDER_WAIT);
			expect(setup.getAttribute("href")).toBe("/w/acme/admin/settings");
			const card = await openGetStarted("0 of 2");
			within(card).getByText("Set up the workspace");
			expect(within(card).getByRole("link", { name: "Open Slack" }).getAttribute("href")).toBe(
				"/w/acme/admin/integrations",
			);
			await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		} finally {
			server.events.removeListener("request:start", record);
		}
		expect([...reads.admin].filter((path) => !reads.member.has(path))).toStrictEqual([
			"/api/workspaces/acme/setup",
		]);
	});
});
