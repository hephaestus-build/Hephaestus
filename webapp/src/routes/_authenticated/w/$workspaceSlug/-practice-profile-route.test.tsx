import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, assert, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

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
	LATEST_REVIEW,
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
import { STORY_NOW } from "@/stories/story-clock";
import { levelsOpenedBy } from "@/test/detail-stack";
import { ObserverStub } from "@/test/observers";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter, loadRouteCode } from "@/test/router-harness";

// Mounting the real route pulls in the whole app shell and its lazy modules.

const PAGE = "/w/acme/practices?view=yours";

beforeAll(
	async () =>
		loadRouteCode(
			PAGE,
			"/home",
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

const [reused, ...unreused] = openProfileReviewDetail.results;
if (!reused) {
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
const HOME_FEEDBACK = "*/user/home/feedback";
const HOME_CARD = `${FEEDBACK_CARDS}/:feedbackId/read`;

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
		http.get(HOME_FEEDBACK, () =>
			HttpResponse.json({ scopes: [], page: { content: [] }, unavailable: [] }),
		),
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

/** The words of the button that opens this review from the list. */
const openReviewName = ({ item, completedAt, createdAt }: ReviewRef) =>
	`See the reviewed practices for ${item.label}, ${formatDayTime(completedAt ?? createdAt, new Date(STORY_NOW))}`;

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

function servePracticeCard(card: PracticePageFeedback) {
	server.use(
		http.get(HOME_FEEDBACK, () =>
			HttpResponse.json({
				scopes: [],
				page: {
					content: [
						{
							workspace: { slug: "acme", name: "Acme" },
							feedback: {
								id: card.id,
								headline: card.headline,
								practice: card.practiceName,
								practiceSlug: card.practiceSlug,
								isNew: false,
								open: true,
								preparedAt: card.preparedAt,
							},
						},
					],
				},
				unavailable: [],
			}),
		),
		http.post(HOME_CARD, () => HttpResponse.json({ ...card, readAt: card.preparedAt })),
	);
}

/**
 * What the route owns and no story can see: which reads and writes the page makes, and how its
 * levels, tabs and filters are spelled in the address. What each level draws from its props is in
 * its stories, and what each hook does with an answer is in its own tests.
 */
describe("practice profile route", () => {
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
		const unassigned = await screen.findByRole("region", { name: "Unassigned" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("No practices set up yet")).toBeNull();
		fireEvent.click(within(unassigned).getByRole("button", { name: practice.name }));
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
		).toStrictEqual([`review:${LATEST_REVIEW.reviewId}`]);
		expect(
			levelsOpenedBy(screen.getByRole("link", { name: "Reviews of your work" })),
		).toStrictEqual(["reviews:all"]);

		expect(screen.queryByRole("tab", { name: /^Resolved/u })).toBeNull();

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
		const row = profileReviews.find((entry) => entry.review.item.label === "#890");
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
		fireEvent.click(await screen.findByRole("button", { name: /^Reset/u }));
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

		await askForAnotherReview(item.label);
		await screen.findByText("Answer not recognized", undefined, SETTLE_WAIT);
		expect(screen.queryByText("Review requested")).toBeNull();
		expect(screen.queryByRole("note")).toBeNull();

		await askForAnotherReview(item.label);
		const note = await screen.findByRole("note", undefined, SETTLE_WAIT);
		expect(asked).toStrictEqual([{ itemId: item.id }, { itemId: item.id }]);
		expect(stack(router)).toStrictEqual(["reviews:all"]);
		fireEvent.click(within(note).getByRole("link", { name: "View requested review" }));
		await waitFor(() =>
			expect(stack(router)).toStrictEqual(["reviews:all", `review:${requestedId}`]),
		);
		await screen.findByText(
			"Observations appear here as the review reaches each practice.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(screen.queryByRole("note")).toBeNull());

		// One step over the list: Back closes it onto the list and its note.
		router.history.back();
		await waitFor(() => expect(stack(router)).toStrictEqual(["reviews:all"]));
		await screen.findByRole("note", undefined, SETTLE_WAIT);

		// A review of other work is not where this ask was made.
		const opened = openProfileReview.review;
		fireEvent.click(
			await screen.findByRole("button", { name: openReviewName(opened) }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() =>
			expect(stack(router)).toStrictEqual(["reviews:all", `review:${opened.id}`]),
		);
		await reviewTable();
		await waitFor(() => expect(screen.queryByRole("note")).toBeNull());
		expect(asked).toHaveLength(2);
	});

	it("opens the exact observation of a review, returns to that review, and goes on to the earlier one", async () => {
		const results: string[] = [];
		server.use(
			http.get(REVIEW.replace(":reviewId", openProfileReview.review.id), () =>
				HttpResponse.json({
					...openProfileReviewDetail,
					results: [{ ...reused, reviewId: earlier.review.id }, ...unreused],
				}),
			),
			http.get(RESULT, ({ params }) => {
				results.push(String(params.resultId));
				return HttpResponse.json({
					...observation,
					id: reused.id,
					item: reused.item,
					practiceSlug: reused.practiceSlug,
					practiceName: reused.practiceName,
				});
			}),
		);
		const openReview = ["reviews:all", `review:${openProfileReview.review.id}`];
		const { router } = renderRouteAtWithRouter(
			pageWith(openReview, "&reviewPractice=thin&feedback=resolved"),
		);
		const link = await screen.findByRole(
			"link",
			{ name: `Open observation for ${reused.practiceName}` },
			ROUTE_RENDER_WAIT,
		);
		expect(results).toStrictEqual([]);
		fireEvent.click(link);

		await screen.findByText(explanation, undefined, ROUTE_RENDER_WAIT);
		expect(stack(router)).toStrictEqual([...openReview, `practice:${reused.practiceSlug}`]);
		// By the id of its work too, so "#15" never also keeps "#150".
		expect(router.state.location.search).toMatchObject({
			observation: reused.id,
			observationQuery: reused.item.label,
			observationWork: reused.item.id,
		});
		expect(results).toStrictEqual([reused.id]);

		router.history.back();
		await reviewTable();
		expect(stack(router)).toStrictEqual(openReview);
		expect(router.state.location.search.observation).toBeUndefined();

		fireEvent.click(await screen.findByRole("link", { name: "Open the earlier review" }));
		await waitFor(() =>
			expect(stack(router)).toStrictEqual(["reviews:all", `review:${earlier.review.id}`]),
		);
		// The filter belonged to the review it replaced; the page's own tab is the reader's still.
		expect(router.state.location.search.reviewPractice).toBeUndefined();
		expect(router.state.location.search.feedback).toBe("resolved");
		await within(await reviewTable()).findByRole(
			"button",
			{ name: "Explain each change" },
			SETTLE_WAIT,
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
		servePracticeCard({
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
		});
		server.use(
			http.get(STANDINGS, () =>
				HttpResponse.json([{ ...practice, groupSlug: null, groupName: null }]),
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
		fireEvent.click(await within(cards).findByRole("button", { name: /^Pull requests bundle/u }));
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

		fireEvent.click(screen.getByRole("link", { name: "Read it on this practice’s Feedback tab" }));
		await waitFor(
			() =>
				expect(screen.getByRole("tab", { name: /^Feedback/u }).getAttribute("aria-selected")).toBe(
					"true",
				),
			SETTLE_WAIT,
		);
		await waitFor(() => expect(router.state.location.search.feedbackCard).toBe(feedback.id));
		const card = await screen.findByRole("button", { name: /^Pull requests bundle/u });
		expect(card.getAttribute("aria-expanded")).toBe("true");

		router.history.back();
		await waitFor(() => expect(router.state.location.search.practiceTab).toBe("results"));
		await screen.findByText(explanation, undefined, SETTLE_WAIT);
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

		server.use(
			http.get(RESULT, () =>
				HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
			),
		);
		await act(async () => queryClient.invalidateQueries());
		await screen.findByText("You do not have access to this observation", undefined, SETTLE_WAIT);
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull();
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
	it("reads the copy only when opened and keeps the practice guide reachable", async () => {
		const summary = { state: "WITHDRAWN", deadline: null, removable: false } as const;
		const item = {
			id: "pr-42",
			kind: "scm.pull_request",
			label: "#42",
			provider: "GITHUB",
		} as const;
		const cardReads: string[] = [];
		servePracticeCard({ ...feedback, copy: summary });
		server.use(
			http.get(GUIDANCE, () => HttpResponse.json(bundledGuidance)),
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
		const { router } = await renderProfile(
			pageWith([group, practiceEntry], `&feedbackCard=${feedback.id}`),
		);
		await screen.findByRole("button", { name: "Copy on the work" }, ROUTE_RENDER_WAIT);
		expect(cardReads).toStrictEqual([]);
		const copy = await openCopyOf(feedback.headline);
		await copy.findByText("You took the copy off the work.", undefined, SETTLE_WAIT);
		expect(cardReads).toStrictEqual([feedback.id]);
		expect(copy.queryByRole("button")).toBeNull();

		fireEvent.click(screen.getByRole("button", { name: "Learn more about this practice" }));
		const guide = await screen.findByRole("tab", { name: "Guide" }, ROUTE_RENDER_WAIT);
		expect(guide.getAttribute("aria-selected")).toBe("true");
		await waitFor(() => expect(router.state.location.search.practiceTab).toBe("guide"));
		expect(stack(router)).toStrictEqual([group, practiceEntry]);
	});
});

const dayOneOverview = (blocker: ReviewReadinessBlocker | null) =>
	http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
		HttpResponse.json({
			...OVERVIEW_FIXTURE,
			latestReview: null,
			reviewReadiness: { ...READY_REVIEW_READINESS, blocker },
		}),
	);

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

describe("Get started", () => {
	beforeEach(() => server.use(onboardingAnswers({})));

	it("hides the first steps on Home until the reader shows them again", async () => {
		server.use(dayOneOverview("NO_AI"));
		const kept = keepGetStartedChoice({
			aiOptions: [
				{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: true, models: [] },
			],
		});
		const { router } = renderRouteAtWithRouter("/home");
		const steps = await screen.findByRole("region", { name: "First steps" }, ROUTE_RENDER_WAIT);
		const choice = addressOf(
			await within(steps).findByRole("link", {
				name: "Choose your AI",
			}),
		);
		expect([choice.pathname, choice.searchParams.get("returnTo")]).toStrictEqual([
			"/w/acme/onboarding",
			"/home",
		]);
		fireEvent.click(within(steps).getByRole("button", { name: "Hide" }));
		await waitFor(() => expect(screen.queryByRole("region", { name: "First steps" })).toBeNull());
		expect(kept.hidden).toBe(true);
		fireEvent.click(await screen.findByRole("button", { name: "Undo" }));
		await screen.findByRole("region", { name: "First steps" });
		expect(kept.hidden).toBe(false);

		await router.navigate({
			to: "/w/$workspaceSlug/onboarding",
			params: { workspaceSlug: "acme" },
		});
		await screen.findByRole("heading", { name: "Get started" }, ROUTE_RENDER_WAIT);
	});

	it("moves from the account menu to the Get started heading", async () => {
		const user = userEvent.setup();
		server.use(dayOneOverview(null));
		await renderProfile();
		await user.click(screen.getByRole("button", { name: /^Account,/u }));
		await user.click(await screen.findByRole("menuitem", { name: "Get started" }));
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
					workspaceListItem("lab", { id: 2, providerType: "GITLAB", practicesEnabled: true }),
				]),
			),
		);
		const seen: { method: string; path: string }[] = [];
		const record = ({ request }: { request: Request }) => {
			seen.push({ method: request.method, path: new URL(request.url).pathname });
		};
		server.events.on("request:start", record);
		try {
			const { router } = renderRouteAtWithRouter("/home");
			const [steps] = await screen.findAllByRole(
				"region",
				{ name: /^First steps/u },
				ROUTE_RENDER_WAIT,
			);
			assert(steps);
			const enter = await within(steps).findByRole("link", {
				name: "Follow an example of feedback",
			});
			expect(addressOf(enter).searchParams.get("returnTo")).toBe("/home");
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

			// The route stays mounted in another workspace, and the words follow that workspace's provider.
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
			screen.getByText(/A made-up merge request/u);
			router.history.back();
			await screen.findByRole(
				"heading",
				{ level: 2, name: /^What the review found on #34/u },
				ROUTE_RENDER_WAIT,
			);

			fireEvent.click(screen.getByRole("link", { name: /^Next: The revised work/u }));
			await screen.findByRole("heading", { level: 2, name: /^The revised work/u });
			screen.getByRole("region", { name: "This is an example, not your work" });
			fireEvent.click(screen.getByRole("link", { name: "Leave the example" }));
			await waitFor(() => expect(router.state.location.pathname).toBe("/home"));
			const [again] = await screen.findAllByRole(
				"region",
				{ name: /^First steps/u },
				ROUTE_RENDER_WAIT,
			);
			assert(again);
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

	it("links a workspace admin to Overview when practice reviews are off", async () => {
		server.use(dayOneOverview("REVIEWS_OFF"), membership("ADMIN"));
		await renderProfile();
		const overview = await within(screen.getByRole("navigation", { name: "Primary" })).findByRole(
			"link",
			{ name: "Overview" },
			ROUTE_RENDER_WAIT,
		);
		expect(overview.getAttribute("href")).toBe("/w/acme/overview");
		const setup = within(screen.getByRole("main")).getByRole("link", { name: "Practice setup" });
		expect(setup.getAttribute("href")).toBe("/w/acme/admin/practices");
		expect(screen.queryByRole("button", { name: /^Get started/u })).toBeNull();
	});
});
