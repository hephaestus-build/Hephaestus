import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, assert, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import {
	getFeedbackCardQueryKey,
	getMemberOnboardingQueryKey,
	getOwnPracticeStandingsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	PracticeProfileOverview,
	PracticeGuidanceDto,
	PracticeGroupStanding,
	PracticePageCard,
	PracticePageCopyOnly,
	PracticePageFeedback,
	ProfileReview,
	ProfileReviewDetail,
	ResultDetail,
	ReviewedPractice,
	UpdateGetStartedData,
	WorkspaceMembership,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { reviewRangeStart } from "@/areas/reviews/practice-profile/practice-profile-search";
import { stackInSearch } from "@/components/layout/detail-drawer/detail-stack";
import { formatDayTime } from "@/lib/dates";
import { isRecord } from "@/lib/is-record";
import { pageBridge } from "@/lib/page-tools/bridge";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { detailResult, detailReview } from "@/stories/practice-detail-story-mock-data";
import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";
import {
	groups,
	groupStandings,
	OVERVIEW_FIXTURE,
	packagingGroup,
	packagingStanding,
	practiceStandings,
	pullRequest,
	READY_REVIEW_READINESS,
} from "@/stories/practice-profile-story-mock-data";
import {
	openProfileReview,
	openProfileReviewDetail,
	profileReviews,
} from "@/stories/profile-reviews-story-mock-data";
import { STORY_NOW } from "@/stories/story-clock";
import { deferred, nextFrame } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { expectPendingRetry, holdReadRetry } from "@/test/read-retry";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter, loadRouteCode } from "@/test/router-harness";

// Mounting the real route pulls in the whole app shell and its lazy modules.

const PAGE = "/w/acme/practice-profile";

beforeAll(
	async () =>
		loadRouteCode(
			PAGE,
			"/w/acme/activity",
			"/w/acme/onboarding",
			"/w/acme/conversation",
			"/w/acme/admin/settings",
			"/w/acme/admin/practices/review",
		),
	ROUTE_RENDER_WAIT.timeout,
);

const stack = (router: { state: { location: { search: { detail?: unknown } } } }) =>
	stackInSearch(router.state.location.search.detail);

/** Long enough for a response to render once the route is up, short of the test's own timeout. */
const SETTLE_WAIT = { timeout: 5000 } as const;

const [first] = practiceStandings;
if (!first) {
	throw new Error("The fixtures carry at least one practice with a standing");
}
/** Narrowed once, so the helpers below can read it without a guard each. */
const practice = first;

const [ownResult] = detailReview.results;
if (!ownResult) {
	throw new Error("The detail review carries a result");
}

const ownSummary = ownResult.summary;
if (ownSummary === undefined) {
	throw new Error("The detail review's result has a summary");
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
const reusingDetail: ProfileReviewDetail = {
	...openProfileReviewDetail,
	results: [{ ...reused, reviewId: earlier.review.id }, ...unreused],
};

const groupReview: ProfileReview = {
	...detailReview,
	results: [{ ...ownResult, practiceSlug: practice.slug, practiceName: practice.name }],
};

const observationNextSteps = detailResult.problems
	.map((problem) => problem.nextStep)
	.filter((step) => step !== null);

const membership: WorkspaceMembership = {
	account: {
		id: "1",
		displayName: "Ada",
		status: "ACTIVE",
		identities: [{ provider: "GITHUB", login: "ada", displayName: "Ada" }],
	},
	role: "MEMBER",
	eligibleForPracticeReview: true,
	roleSource: "PROVIDER",
	publicActivityAnswered: null,
	hidden: false,
	inReviewScope: true,
	joinedAt: new Date("2026-01-01T00:00:00Z"),
	leftAt: null,
};

const reviewedPractices: ReviewedPractice[] = practiceStandings.map((standing) => ({
	slug: standing.slug,
	name: standing.name,
	group: groups.find((candidate) => candidate.slug === standing.groupSlug) ?? null,
	whyItMatters: null,
	whatGoodLooksLike: null,
}));

const plainGuidance: PracticeGuidanceDto = {
	practiceSlug: "scope-the-change",
	visual: null,
	guide: null,
};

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

const notFound = () => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });

function reviewReads(open: ProfileReviewDetail = openProfileReviewDetail) {
	return http.get(
		"*/workspaces/:workspaceSlug/practice-profile/reviews/:reviewId",
		({ params }) => {
			const found =
				params.reviewId === open.review.id ? open : reviewDetailOf(String(params.reviewId));
			return found ? HttpResponse.json(found) : notFound();
		},
	);
}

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
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(membership)),
		http.get("*/workspaces/:workspaceSlug/practices/reviewed", () =>
			HttpResponse.json(reviewedPractices),
		),
		http.get("*/workspaces/:workspaceSlug/practice-groups/standings", () =>
			HttpResponse.json(Object.values(groupStandings)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/standings", () =>
			HttpResponse.json(practiceStandings),
		),
		http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews", () =>
			HttpResponse.json(pageOf([groupReview])),
		),
		http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
			HttpResponse.json(plainGuidance),
		),
		http.get("*/workspaces/:workspaceSlug/practice-profile/reviews", () =>
			HttpResponse.json(pageOf(profileReviews)),
		),
		reviewReads(),
		http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
			HttpResponse.json(detailResult),
		),
	);
});

/** The open review, by its address, over the list of reviews. */
const OPEN_REVIEW_PAGE = `${PAGE}?detail=${encodeURIComponent(
	JSON.stringify(["reviews:all", `review:${openProfileReview.review.id}`]),
)}`;

it("keeps Retry focused while Practice profile loads standings again", async () => {
	const read = holdReadRetry("*/workspaces/acme/practices/standings", () =>
		HttpResponse.json(practiceStandings),
	);
	renderRouteAtWithRouter(PAGE);
	const main = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
	const retry = await within(main).findByRole("button", { name: "Retry" });
	try {
		await expectPendingRetry(retry, read.readCount);
	} finally {
		read.finish();
	}
	await waitFor(() => expect(retry.isConnected).toBe(false));
});

it("keeps the combined Retry focused when one read is refused", async () => {
	const refusal = holdReadRetry("*/workspaces/acme/practices/reviewed", () =>
		HttpResponse.json({ status: 403 }, { status: 403 }),
	);
	const slow = holdReadRetry("*/workspaces/acme/practices/standings", () =>
		HttpResponse.json({ status: 503 }, { status: 503 }),
	);
	const { queryClient } = renderRouteAtWithRouter(PAGE);
	const slowKey = getOwnPracticeStandingsQueryKey({ path: { workspaceSlug: "acme" } });
	const main = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
	const retry = await within(main).findByRole("button", { name: "Retry" });
	try {
		await waitFor(() => expect(queryClient.getQueryState(slowKey)?.status).toBe("error"));
		retry.focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(() => expect(refusal.readCount()).toBe(2));
		await waitFor(() => expect(slow.readCount()).toBe(2));
		refusal.finish();
		await within(main).findByText("You do not have access to your practices");
		expect(retry.isConnected).toBe(true);
		expect(document.activeElement).toBe(retry);
		expect(within(main).getByRole("button", { name: "Retrying…" })).toBe(retry);
		expect(retry.getAttribute("aria-disabled")).toBe("true");
	} finally {
		refusal.finish();
		slow.finish();
	}
	await waitFor(() => expect(retry.isConnected).toBe(false));
	expect(within(main).queryByRole("button", { name: /retry/iu })).toBeNull();
});

const openReviewRowName = `See the reviewed practices for ${openProfileReview.review.item.label}, ${formatDayTime(
	openProfileReview.review.completedAt ?? openProfileReview.review.createdAt,
	new Date(STORY_NOW),
)}`;

/** A modal dialog with one button, centered or on a side as UI SDK marks a side panel; returns the button. */
function appendModalDialog(side?: "right") {
	const dialog = document.createElement("div");
	dialog.setAttribute("role", "dialog");
	dialog.setAttribute("aria-modal", "true");
	dialog.setAttribute("aria-label", side === undefined ? "Confirm" : "Panel");
	if (side !== undefined) {
		dialog.dataset.side = side;
	}
	const button = document.createElement("button");
	button.textContent = "Cancel";
	dialog.append(button);
	document.body.append(dialog);
	return button;
}

/** Presses search (⌘K) and send feedback (⇧⌘F); each is `false` when the app took the key. */
async function pressGlobalShortcuts(target: HTMLElement) {
	let keys: boolean[] = [];
	await act(async () => {
		keys = [
			fireEvent.keyDown(target, { key: "k", code: "KeyK", ctrlKey: true }),
			fireEvent.keyDown(target, { key: "F", code: "KeyF", ctrlKey: true, shiftKey: true }),
		];
		await nextFrame();
	});
	return keys;
}

async function renderProfile(path = PAGE) {
	const { router } = renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { level: 1, name: "Practice profile" }, ROUTE_RENDER_WAIT);
	return router;
}

const openReviewsChip = async () =>
	screen.findByRole("link", { name: /^Latest review/u }, ROUTE_RENDER_WAIT);

const group = `practice-group:${packagingGroup.slug}`;
const practiceEntry = `practice:${practice.slug}`;

it("keeps the practice detail Retry focused while standings load again", async () => {
	const read = holdReadRetry("*/workspaces/acme/practices/standings", () =>
		HttpResponse.json(practiceStandings),
	);
	renderRouteAtWithRouter(`${PAGE}?detail=${encodeURIComponent(JSON.stringify([practiceEntry]))}`);
	const dialog = await screen.findByRole("dialog", {}, ROUTE_RENDER_WAIT);
	const retry = await within(dialog).findByRole("button", { name: "Retry" });
	try {
		await expectPendingRetry(retry, read.readCount);
	} finally {
		read.finish();
	}
	await waitFor(() => expect(retry.isConnected).toBe(false));
});

const emptyGroup = { ...packagingGroup, slug: "empty-group", name: "Nothing in here" };

/** A shown group with nothing reviewed in it: the standings name every shown group. */
function useEmptyGroup() {
	server.use(
		http.get("*/workspaces/:workspaceSlug/practice-groups/standings", () =>
			HttpResponse.json([
				...Object.values(groupStandings),
				{
					...packagingStanding,
					groupSlug: emptyGroup.slug,
					groupName: emptyGroup.name,
					standing: "NOT_OBSERVED",
					direction: null,
					trendSupport: null,
					results: [],
					sources: [],
					feedbackSince: null,
					feedbackSpanDays: null,
				} satisfies PracticeGroupStanding,
			]),
		),
	);
}

const hiddenGroup = { ...packagingGroup, slug: "hidden-group", name: "Hidden from developers" };

/** Through the page to the first practice's level, one level per history entry. */
async function openPractice(router: Awaited<ReturnType<typeof renderProfile>>) {
	fireEvent.click(
		await screen.findByRole("link", { name: "See all practice groups" }, ROUTE_RENDER_WAIT),
	);
	fireEvent.click(
		await screen.findByRole(
			"button",
			{ name: `Open group ${packagingGroup.name}` },
			ROUTE_RENDER_WAIT,
		),
	);
	fireEvent.click(
		await screen.findByRole(
			"button",
			{ name: `Open practice ${practice.name}` },
			ROUTE_RENDER_WAIT,
		),
	);
	await waitFor(() =>
		expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
			"practice-groups:all",
			group,
			practiceEntry,
		]),
	);
}

async function showResults() {
	fireEvent.click(
		await screen.findByRole("tab", { name: /^Observations/u, selected: false }, ROUTE_RENDER_WAIT),
	);
	await screen.findByRole("tab", { name: /^Observations/u, selected: true });
}

/**
 * What the route owns and no story can see: how the page's controls are spelled in the URL. The
 * drawer's levels are addressed by the `detail` stack, and the page's tab and the table's sort are
 * silent at their defaults so the address a reader shares is the shortest one that means the same.
 */
describe("practice profile route", () => {
	it("sends a reader away when this workspace does not review practices, without delivering feedback", async () => {
		const practicePage = vi.fn(() => HttpResponse.json([]));
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { practicesEnabled: false })]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", practicePage),
		);
		const { router } = renderRouteAtWithRouter(PAGE);

		// With practices off the page does not exist here, so the reader lands on the workspace home,
		// which is Activity for such a workspace, rather than on a profile with nothing to be about.
		await waitFor(() => {
			expect(router.state.location.pathname).toBe("/w/acme/activity");
			expect(router.state.status).toBe("idle");
		}, ROUTE_RENDER_WAIT);
		// Reading the cards is what delivers them: a reader who is sent away must never have their
		// unread feedback marked delivered on the way out.
		expect(practicePage).not.toHaveBeenCalled();
	});

	it("holds the global shortcuts in a centered dialog and lets them through a side panel", async () => {
		// Both overlays load their code first, so it is here before the presses.
		await Promise.all([
			import("@/routes/-CommandPaletteContainer"),
			import("@/routes/-ProductFeedbackComposer"),
		]);
		await renderProfile();
		// The guard reads the page, not a component: a modal dialog without a side holds the keys.
		const centered = appendModalDialog();
		centered.focus();

		try {
			// Taken, so the browser's own binding does not move focus out of the dialog.
			await expect(pressGlobalShortcuts(centered)).resolves.toStrictEqual([false, false]);
			expect(document.activeElement).toBe(centered);
			// A press on the backdrop leaves focus on the body, and the dialog still holds the keys.
			centered.blur();
			await expect(pressGlobalShortcuts(document.body)).resolves.toStrictEqual([false, false]);
			expect(screen.queryByRole("combobox", { name: "Search pages and actions" })).toBeNull();
			expect(screen.queryByRole("dialog", { name: /^Send feedback/u })).toBeNull();
		} finally {
			centered.closest("[role=dialog]")?.remove();
		}

		// A side panel is a place of its own, so the search may cover it.
		const inPanel = appendModalDialog("right");
		inPanel.focus();
		try {
			const search = fireEvent.keyDown(inPanel, { key: "k", code: "KeyK", ctrlKey: true });

			expect(search).toBe(false);
			await screen.findByRole("combobox", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT);
		} finally {
			inPanel.closest("[role=dialog]")?.remove();
		}
	});

	it("still opens the palette from a detail level", async () => {
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify(["practice-groups:all"]))}`,
		);
		const table = await screen.findByRole(
			"table",
			{ name: "All practice groups" },
			ROUTE_RENDER_WAIT,
		);
		const inLevel = await within(table).findByRole(
			"button",
			{ name: `Open group ${packagingGroup.name}` },
			ROUTE_RENDER_WAIT,
		);

		const search = fireEvent.keyDown(inLevel, { key: "k", code: "KeyK", ctrlKey: true });

		expect(search).toBe(false);
		await screen.findByRole("combobox", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT);
	});

	it("tells the reader that no admin opens the page and admins see results with no name", async () => {
		await renderProfile();

		await userEvent.click(screen.getByRole("button", { name: "Who can see this page" }));
		await screen.findByText(/No admin can open it\./u);
		expect(screen.queryByText(/read-only view/u)).toBeNull();
	});

	it("stacks the list, a group and a practice in the detail param, one history entry each", async () => {
		const router = await renderProfile();
		const entries = router.history.length;

		const detail = () => stackInSearch(router.state.location.search.detail);

		fireEvent.click(
			await screen.findByRole("link", { name: "See all practice groups" }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() => expect(detail()).toStrictEqual(["practice-groups:all"]));
		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: `Open group ${packagingGroup.name}` },
				ROUTE_RENDER_WAIT,
			),
		);
		await waitFor(() => expect(detail()).toStrictEqual(["practice-groups:all", group]));
		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: `Open practice ${practice.name}` },
				ROUTE_RENDER_WAIT,
			),
		);

		await waitFor(() =>
			expect(detail()).toStrictEqual(["practice-groups:all", group, practiceEntry]),
		);
		// The list, the group and the practice: three levels, and Back pops exactly one.
		expect(router.history).toHaveLength(entries + 3);
		router.history.back();
		await waitFor(() => expect(detail()).toStrictEqual(["practice-groups:all", group]));
	});

	it("lists no group without a practice", async () => {
		useEmptyGroup();
		// The drawer over the page hides the page's own heading, so the level is waited for itself.
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify(["practice-groups:all"]))}`,
		);

		const table = await screen.findByRole(
			"table",
			{ name: "All practice groups" },
			ROUTE_RENDER_WAIT,
		);
		await within(table).findByRole(
			"button",
			{ name: `Open group ${packagingGroup.name}` },
			ROUTE_RENDER_WAIT,
		);
		expect(
			within(table).queryByRole("button", { name: `Open group ${emptyGroup.name}` }),
		).toBeNull();
	});

	it("opens a link to a group without a practice on a level that says so", async () => {
		useEmptyGroup();
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify([`practice-group:${emptyGroup.slug}`]))}`,
		);

		await screen.findByText("No reviewed practices", undefined, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { name: emptyGroup.name });
		expect(screen.queryByText("We could not find this practice group")).toBeNull();
	});

	it("leaves out a hidden group even when a reviewed practice names it", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviewed", () =>
				HttpResponse.json([
					...reviewedPractices,
					{
						slug: "secret-practice",
						name: "A practice in a hidden group",
						group: hiddenGroup,
						whyItMatters: null,
						whatGoodLooksLike: null,
					} satisfies ReviewedPractice,
				]),
			),
		);
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify(["practice-groups:all"]))}`,
		);

		const table = await screen.findByRole(
			"table",
			{ name: "All practice groups" },
			ROUTE_RENDER_WAIT,
		);
		await within(table).findByRole(
			"button",
			{ name: `Open group ${packagingGroup.name}` },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByText(hiddenGroup.name)).toBeNull();
	});

	it("shows a group's own description on its level", async () => {
		const description = "Work a reviewer can start on without asking first.";
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups/standings", () =>
				HttpResponse.json([{ ...packagingStanding, groupDescription: description }]),
			),
		);
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify([`practice-group:${packagingGroup.slug}`]))}`,
		);

		await screen.findByText(description, undefined, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { name: packagingGroup.name });
	});

	it("never asks the admin-only list of practice groups", async () => {
		const adminGroups = vi.fn(() => HttpResponse.json([]));
		server.use(http.get("*/workspaces/:workspaceSlug/practice-groups", adminGroups));
		await renderProfile();
		await screen.findByRole("link", { name: "See all practice groups" }, ROUTE_RENDER_WAIT);

		expect(adminGroups).not.toHaveBeenCalled();
	});

	it("opens every review of the reader's work from the chip, then one review over it", async () => {
		const router = await renderProfile();
		const detail = () => stackInSearch(router.state.location.search.detail);

		fireEvent.click(await openReviewsChip());
		await waitFor(() => expect(detail()).toStrictEqual(["reviews:all"]));
		await screen.findByRole("heading", { name: "Reviews of your work" }, ROUTE_RENDER_WAIT);

		fireEvent.click(
			await screen.findByRole("button", { name: openReviewRowName }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() =>
			expect(detail()).toStrictEqual(["reviews:all", `review:${openProfileReview.review.id}`]),
		);
		const table = await waitFor(() => {
			const loaded = screen.getByRole("table", { name: "Every practice in this review" });
			expect(loaded.getAttribute("aria-busy")).not.toBe("true");
			return loaded;
		}, ROUTE_RENDER_WAIT);
		await within(table).findByRole("button", { name: "Thin controllers" }, SETTLE_WAIT);
		// The row under the level and the head over it.
		await waitFor(() => expect(screen.getAllByText("Review 2 of 2")).toHaveLength(2));

		// One level per history entry, so Back closes exactly one and then the drawer.
		router.history.back();
		await waitFor(() => expect(detail()).toStrictEqual(["reviews:all"]));
		router.history.back();
		await waitFor(() => expect(detail()).toStrictEqual([]));
	});

	it("asks the reviews list for a tracked work and a status, and lets go of both on Reset", async () => {
		const asked: { itemId: string | null; status: string | null }[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-profile/reviews", ({ request }) => {
				const params = new URL(request.url).searchParams;
				asked.push({ itemId: params.get("itemId"), status: params.get("status") });
				return HttpResponse.json(pageOf(profileReviews));
			}),
		);
		const tracked = openProfileReview.review.item.id;
		const { router } = renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify(["reviews:all"]))}&reviewItem=${tracked}&reviewStatus=PARTIAL`,
		);
		await screen.findByRole("heading", { name: "Reviews of your work" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(asked.at(-1)).toStrictEqual({ itemId: tracked, status: "PARTIAL" }));
		fireEvent.click(screen.getByRole("button", { name: /^Reset/u }));
		await waitFor(() => expect(router.state.location.search.reviewItem).toBeUndefined());
		expect(router.state.location.search.reviewStatus).toBeUndefined();
		await waitFor(() => expect(asked.at(-1)).toStrictEqual({ itemId: null, status: null }));
	});

	it("turns the chosen timeframe into the since the reviews list asks for", async () => {
		// Fixed at noon, so the day the bound is counted from cannot turn during the test.
		const noon = new Date(2026, 8, 22, 12, 0);
		vi.useFakeTimers({ toFake: ["Date"] });
		vi.setSystemTime(noon);
		try {
			const asked: (string | null)[] = [];
			server.use(
				http.get("*/workspaces/:workspaceSlug/practice-profile/reviews", ({ request }) => {
					asked.push(new URL(request.url).searchParams.get("since"));
					return HttpResponse.json(pageOf(profileReviews));
				}),
			);
			const router = await renderProfile();

			fireEvent.click(await openReviewsChip());
			await screen.findByRole("heading", { name: "Reviews of your work" }, ROUTE_RENDER_WAIT);
			await waitFor(() => expect(asked[0]).toBeNull());

			const user = userEvent.setup();
			await user.click(screen.getByRole("combobox", { name: "Timeframe" }));
			await user.click(await screen.findByRole("option", { name: "Last 30 days" }));

			await waitFor(() => expect(router.state.location.search.reviewSince).toBe("30d"));
			await waitFor(() =>
				expect(asked.at(-1)).toBe(reviewRangeStart(noon.getTime(), "30d").toISOString()),
			);
		} finally {
			vi.useRealTimers();
		}
	});

	it("says why a review asked for from a row was refused", async () => {
		const asked: unknown[] = [];
		server.use(
			http.post("*/workspaces/:workspaceSlug/practices/review-requests", async ({ request }) => {
				asked.push(await request.json());
				return HttpResponse.json({
					status: "REFUSED",
					reason: "REQUEST_COOLDOWN_ACTIVE",
				});
			}),
		);
		await renderProfile();
		fireEvent.click(await openReviewsChip());

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Request another review: #890" },
				ROUTE_RENDER_WAIT,
			),
		);

		await screen.findByText(
			"A review was requested recently, so another request waits.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		const failed = profileReviews.find((entry) => entry.review.item.label === "#890");
		expect(asked).toStrictEqual([{ itemId: failed?.review.item.id }]);
	});

	it("claims neither a started nor a refused review for an answer that this version does not know", async () => {
		server.use(
			http.post("*/workspaces/:workspaceSlug/practices/review-requests", () =>
				HttpResponse.json({ status: "DEFERRED" }),
			),
		);
		await renderProfile();
		fireEvent.click(await openReviewsChip());

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Request another review: #890" },
				ROUTE_RENDER_WAIT,
			),
		);

		await screen.findByText("Answer not recognized", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Review requested")).toBeNull();
		expect(screen.queryByText("Review request declined")).toBeNull();
	});

	it("opens the earlier review that recorded a reused result in place of this one, without this one's filter", async () => {
		server.use(reviewReads(reusingDetail));
		const { router } = renderRouteAtWithRouter(
			`${OPEN_REVIEW_PAGE}&reviewPractice=thin&feedback=resolved`,
		);

		fireEvent.click(
			await screen.findByRole("link", { name: "Open the earlier review" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() =>
			expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
				"reviews:all",
				`review:${earlier.review.id}`,
			]),
		);
		// The filter belonged to the review it replaced; the page's own tab is the reader's still.
		expect(router.state.location.search.reviewPractice).toBeUndefined();
		expect(router.state.location.search.feedback).toBe("resolved");
		const table = await waitFor(() => {
			const loaded = screen.getByRole("table", { name: "Every practice in this review" });
			expect(loaded.getAttribute("aria-busy")).not.toBe("true");
			return loaded;
		}, ROUTE_RENDER_WAIT);
		await within(table).findByRole("button", { name: "Explain each change" }, SETTLE_WAIT);
	});

	it("answers an old What we noticed link with every practice, and lists no recorded activity", async () => {
		server.use(
			reviewReads({
				...openProfileReviewDetail,
				trace: {
					...openProfileReviewDetail.trace,
					events: [
						{
							name: "scm.pull_request.ready",
							displayName: "Marked ready for review",
							occurredAt: new Date("2026-10-19T12:00:00Z"),
						},
					],
				},
			}),
		);
		renderRouteAtWithRouter(`${OPEN_REVIEW_PAGE}&reviewTab=noticed`);
		await screen.findByRole("table", { name: "Every practice in this review" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("tab", { name: /What we noticed/u })).toBeNull();
		expect(screen.queryByText("Marked ready for review")).toBeNull();
	});

	it("shows a review that is not the reader's as not found, without asking again", async () => {
		let reads = 0;
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-profile/reviews/:reviewId", () => {
				reads += 1;
				return notFound();
			}),
		);
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(
				JSON.stringify(["review:00000000-0000-0000-0000-00000000dead"]),
			)}`,
		);

		await screen.findByText("We could not find this review", undefined, ROUTE_RENDER_WAIT);
		expect(reads).toBe(1);
	});

	it("shows the practice's own results from its group's reviews, and no other practice's", async () => {
		const router = await renderProfile();
		await openPractice(router);
		await showResults();
		await screen.findAllByText(ownSummary, undefined, SETTLE_WAIT);
		await screen.findByRole("tab", { name: "Observations 1" }, SETTLE_WAIT);
	});

	it("loads the complete observation when its practice row opens", async () => {
		const reads: string[] = [];
		const explanation =
			"The practice was checked against the complete change, not only its problem summaries.";
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", ({ params }) => {
				reads.push(String(params.resultId));
				return HttpResponse.json({
					...detailResult,
					id: ownResult.id,
					practiceSlug: practice.slug,
					practiceName: practice.name,
					explanation,
				} satisfies ResultDetail);
			}),
		);
		const router = await renderProfile();
		await openPractice(router);
		expect(reads).toStrictEqual([]);
		await showResults();
		await screen.findByText(explanation, undefined, SETTLE_WAIT);
		expect(reads).toStrictEqual([ownResult.id]);
		for (const nextStep of observationNextSteps) {
			await screen.findByText(nextStep);
		}
	});

	it("clears the selection with the level when the level is closed forward", async () => {
		// Arrived by address: nothing behind the level to go back to, so closing writes a new one.
		// The page under the open drawer is hidden from the accessibility tree, so the level's own
		// heading is what says the route has rendered.
		const { router } = renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify([group, practiceEntry]))}&practiceTab=results`,
		);
		await screen.findByRole("heading", { name: practice.name }, ROUTE_RENDER_WAIT);
		const search = () => router.state.location.search;
		expect(search().practiceTab).toBe("results");

		fireEvent.click(screen.getByRole("button", { name: "Back" }));

		await waitFor(() => expect(stackInSearch(search().detail)).toStrictEqual([group]));
		expect(router.state.location.searchStr).not.toContain("practiceTab");
	});

	it("opens a practice tab it does not know on the feedback, and drops it from the URL", async () => {
		const { router } = renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify([group, practiceEntry]))}&practiceTab=about`,
		);
		await screen.findByRole("heading", { name: practice.name }, ROUTE_RENDER_WAIT);

		const feedback = await screen.findByRole("tab", { name: /^Feedback/u }, SETTLE_WAIT);
		expect(feedback.getAttribute("aria-selected")).toBe("true");
		await waitFor(() => expect(router.state.location.searchStr).not.toContain("practiceTab"));
	});

	it("opens a link to the guide on the introduction and picture when the practice has no long guide", async () => {
		const { visual } = bundledGuidance;
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
				HttpResponse.json({ ...plainGuidance, visual }),
			),
		);
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify([group, practiceEntry]))}&practiceTab=guide`,
		);
		// The picture is in, so the guidance has settled without a guide.
		const picture = await screen.findByRole("img", { name: visual.alt }, ROUTE_RENDER_WAIT);

		const tab = await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT);
		expect(tab.getAttribute("aria-selected")).toBe("true");
		const panel = screen.getByRole("tabpanel", { name: "Guide" });
		expect(within(panel).getByRole("region", { name: "Introduction" }).contains(picture)).toBe(
			true,
		);
		expect(within(panel).queryByRole("heading", { name: "Practice guide" })).toBeNull();
	});

	it("keeps the URL silent on the default feedback tab and spells every other one", async () => {
		const router = await renderProfile();

		fireEvent.click(await screen.findByRole("tab", { name: /^Resolved/u }));
		await waitFor(() => expect(router.state.location.search.feedback).toBe("resolved"));
		// The tab is selected once the page has read it back from the URL; a press on a tab that is
		// still selected in the DOM is not a change.
		fireEvent.click(await screen.findByRole("tab", { name: /^Open/u, selected: false }));

		await waitFor(() => expect(router.state.location.searchStr).toBe(""));
	});

	it("lets an agent pick a feedback tab, and keeps the reader's tab in the page behind it", async () => {
		const router = await renderProfile();
		await screen.findByRole("tab", { name: /^Resolved/u }, ROUTE_RENDER_WAIT);
		const { agent } = await pageBridge();
		const feedback = agent.snapshot().find((entry) => entry.label === "Feedback");
		const resolved = feedback?.items?.find((item) => item.label.startsWith("Resolved"));
		assert(resolved, "The Feedback tabs list Resolved and closed");

		const result = await agent.act({
			steps: [{ ref: "Feedback", action: "setValue", args: [resolved.value] }],
		});

		expect(result.ok, result.error?.message).toBe(true);
		await waitFor(() => expect(router.state.location.search.feedback).toBe("resolved"));
		expect(
			screen.getByRole("tabpanel", { name: /^Resolved/u }).hidden,
			"the chosen tab's own panel shows",
		).toBe(false);
		// Each tab has its own panel, so the one the reader was on stays mounted and hidden. A hidden
		// panel has no accessible name, so the Open tab finds it.
		const open = screen.getByRole("tab", { name: /^Open/u, selected: false });
		const controls = open.getAttribute("aria-controls");
		assert(controls !== null, "The Open tab names the panel it controls");
		expect(document.getElementById(controls)?.hidden).toBe(true);
	});

	it("links to itself without the default view, as the sidebar does", async () => {
		const router = await renderProfile();
		await screen.findByRole("link", { name: "See all practice groups" }, ROUTE_RENDER_WAIT);

		const location = router.buildLocation({
			to: "/w/$workspaceSlug/practice-profile",
			params: { workspaceSlug: "acme" },
		});
		expect(location.searchStr).toBe("");
	});

	it("keeps the URL silent on the default sort direction, and the level a press from dismissed", async () => {
		const router = await renderProfile(`${PAGE}?dir=asc`);

		fireEvent.click(
			await screen.findByRole("link", { name: "See all practice groups" }, ROUTE_RENDER_WAIT),
		);
		const entries = router.history.length;
		const table = await screen.findByRole("table", { name: "All practice groups" });
		const standing = () => within(table).getByRole("button", { name: /Standing/u });
		// One press flips the sort away from the default, the next lands back on it — once the
		// header has read the first press back from the URL.
		fireEvent.click(standing());
		await waitFor(() => expect(router.state.location.search.dir).toBe("desc"));
		await waitFor(() =>
			expect(standing().closest("th")?.getAttribute("aria-sort")).toBe("descending"),
		);
		fireEvent.click(standing());

		await waitFor(() =>
			expect(standing().closest("th")?.getAttribute("aria-sort")).toBe("ascending"),
		);
		expect(router.state.location.searchStr).not.toContain("dir=");
		// Sorting is a view of the open level, not a place: neither press left a history entry, and
		// the level was pushed on this one, so Back still dismisses it in a single step.
		expect(router.history).toHaveLength(entries);
		router.history.back();
		await waitFor(() =>
			expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([]),
		);
	});
});

/** A Met result of the developer's own, on a pull request the overview lists. */
const MET = {
	resultId: "0b9c6f0e-0000-4000-8000-000000000022",
	reviewId: "5d1e2a3b-0000-4000-8000-000000000022",
	item: pullRequest(22),
	practiceSlug: "ready-and-traceable-handoff",
	practiceName: "Mark the change ready and link its issue",
	summary: "The pull request is marked ready and closes its issue",
};

describe("a met result", () => {
	const metReview: ProfileReviewDetail = {
		...openProfileReviewDetail,
		review: { ...openProfileReviewDetail.review, id: MET.reviewId, item: MET.item },
		results: [
			...openProfileReviewDetail.results,
			{
				...ownResult,
				id: MET.resultId,
				reviewId: MET.reviewId,
				item: MET.item,
				practiceSlug: MET.practiceSlug,
				practiceName: MET.practiceName,
				outcome: "MET",
				severity: undefined,
				summary: MET.summary,
				problems: [],
			},
		],
	};

	it("gets no section of its own: the feedback follows the header", async () => {
		await renderProfile();
		await screen.findByRole(
			"heading",
			{ level: 2, name: "Your recurring feedback patterns" },
			ROUTE_RENDER_WAIT,
		);
		// The header still counts the practices going well; only the section is gone.
		expect(practiceStandings.some((entry) => entry.standing === "STRENGTH")).toBe(true);
		expect(screen.queryByRole("region", { name: "Going well" })).toBeNull();
	});

	it("opens in its own review, at that result, from a link to it", async () => {
		const reviewsRead: string[] = [];
		const resultsRead: string[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-profile/reviews/:reviewId", ({ params }) => {
				reviewsRead.push(String(params.reviewId));
				return HttpResponse.json(metReview);
			}),
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", ({ params }) => {
				resultsRead.push(String(params.resultId));
				return HttpResponse.json({
					...detailResult,
					id: MET.resultId,
					reviewId: MET.reviewId,
					item: MET.item,
					practiceSlug: MET.practiceSlug,
					practiceName: MET.practiceName,
					outcome: "MET",
					severity: null,
					summary: MET.summary,
					problems: [],
					explanation:
						"The description opens with Closes #41 and the pull request left draft first.",
				} satisfies ResultDetail);
			}),
		);
		const detail = encodeURIComponent(JSON.stringify([`review:${MET.reviewId}`]));
		const { router } = renderRouteAtWithRouter(`${PAGE}?detail=${detail}`);
		await waitFor(() => expect(reviewsRead).toContain(MET.reviewId), SETTLE_WAIT);
		await screen.findByRole("table", { name: "Every practice in this review" }, ROUTE_RENDER_WAIT);
		fireEvent.click(screen.getByRole("link", { name: `Open observation for ${MET.practiceName}` }));
		await waitFor(
			() => expect(router.state.location.search.observation).toBe(MET.resultId),
			SETTLE_WAIT,
		);
		await waitFor(() => expect(resultsRead).toStrictEqual([MET.resultId]), SETTLE_WAIT);
		await screen.findByRole("list", { name: "Reviews" }, SETTLE_WAIT);
		// The link filters the practice's observations to its work instead of pinning a second copy.
		expect(router.state.location.search.observationQuery).toBe(MET.item.label);
		// It narrows to that one work by id, so "#15" never also keeps "#150".
		expect(router.state.location.search.observationWork).toBe(MET.item.id);
		const search = await screen.findByRole(
			"searchbox",
			{ name: "Search observations" },
			SETTLE_WAIT,
		);
		assert(search instanceof HTMLInputElement);
		expect(search.value).toBe(MET.item.label);
		await screen.findByText(
			"The description opens with Closes #41 and the pull request left draft first.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
			`review:${MET.reviewId}`,
			`practice:${MET.practiceSlug}`,
		]);
		expect(router.state.location.search.observation).toBe(MET.resultId);
		expect(reviewsRead).toContain(MET.reviewId);
		expect(resultsRead).toStrictEqual([MET.resultId]);
	});
});

// The self endpoint owns evidence visibility; this route may show only the fields it returns.
describe("own result", () => {
	it("shows a result whose evidence was withheld without inventing proof", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json({
					...detailResult,
					id: reused.id,
					// The detail of the same observation: its work is the one the link filters to.
					item: reused.item,
					practiceSlug: reused.practiceSlug,
					explanation: null,
					evidence: null,
					example: null,
					coverage: null,
					problems: detailResult.problems.map((problem) => ({
						...problem,
						explanation: null,
						citations: [],
					})),
				} satisfies ResultDetail),
			),
		);
		const { router } = renderRouteAtWithRouter(OPEN_REVIEW_PAGE);
		fireEvent.click(
			await screen.findByRole(
				"link",
				{ name: `Open observation for ${reused.practiceName}` },
				ROUTE_RENDER_WAIT,
			),
		);

		await screen.findByText(
			"The caching change hides inside the package move",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.search.observation).toBe(reused.id);
		expect(screen.queryByText(/PracticeCatalogLoader/u)).toBeNull();
		expect(screen.queryByText(/so a reviewer cannot tell which hunk/u)).toBeNull();
	});
});

const completeObservation: ResultDetail = {
	...detailResult,
	id: ownResult.id,
	practiceSlug: practice.slug,
	practiceName: practice.name,
};
const observationPage = (id = completeObservation.id, slug = practice.slug) =>
	`${PAGE}?detail=${encodeURIComponent(JSON.stringify([`practice:${slug}`]))}&practiceTab=results&observation=${id}`;

describe("complete practice observations", () => {
	it("shows every problem, available next step, evidence and recorded feedback link together", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json(completeObservation),
			),
		);
		const { router } = renderRouteAtWithRouter(observationPage());
		await waitFor(
			() => expect(router.state.location.search.observation).toBe(completeObservation.id),
			SETTLE_WAIT,
		);
		const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		for (const problem of completeObservation.problems) {
			await within(selected).findByText(problem.summary);
		}
		expect(completeObservation.problems).toHaveLength(3);
		expect(observationNextSteps).toHaveLength(2);
		for (const nextStep of observationNextSteps) {
			await within(selected).findByText(nextStep);
		}
		expect(selected.textContent).toContain(
			'@Cacheable(cacheNames = "practice-catalog", key = "#workspaceId")',
		);
		expect(within(selected).getAllByRole("link", { name: /^Read comment \d/u })).toHaveLength(2);
		// The observation lists the feedback it gave and where; it is answered where it is, not here.
		within(selected).getByRole("list", { name: "Feedback from this observation" });
		expect(
			within(selected).queryByRole("group", { name: /Your response to the feedback/u }),
		).toBeNull();
	});

	it("shows the workspace admin’s reason in the open observation", async () => {
		server.use(
			http.get(`*/workspaces/acme/practices/results/${completeObservation.id}`, () =>
				HttpResponse.json({
					...completeObservation,
					markedIncorrectAt: new Date(STORY_NOW).toISOString(),
					markedIncorrectReason: "The change already has a regression test.",
				}),
			),
		);
		renderRouteAtWithRouter(observationPage());
		const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await within(selected).findByText("A workspace admin marked this observation as incorrect.");
		await within(selected).findByText(/The change already has a regression test\./u);
	});

	it("does not read a closed older row until it is expanded", async () => {
		const olderId = "00000000-0000-0000-0000-00000000abcd";
		const reads: string[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews", () =>
				HttpResponse.json(
					pageOf([
						groupReview,
						{
							...groupReview,
							review: earlier.review,
							feedback: [],
							results: [
								{
									...ownResult,
									practiceSlug: practice.slug,
									practiceName: practice.name,
									id: olderId,
									reviewId: earlier.review.id,
									item: earlier.review.item,
									summary: "The older observation waits for expansion",
								},
							],
						},
					]),
				),
			),
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", ({ params }) => {
				const id = String(params.resultId);
				reads.push(id);
				return HttpResponse.json({ ...completeObservation, id });
			}),
		);
		const router = await renderProfile();
		await openPractice(router);
		await showResults();
		assert(completeObservation.explanation !== null);
		await screen.findByText(completeObservation.explanation, undefined, ROUTE_RENDER_WAIT);
		expect(reads).toStrictEqual([ownResult.id]);
		fireEvent.click(
			screen.getByRole("button", { name: /^The older observation waits for expansion/u }),
		);
		await waitFor(() => expect(reads).toStrictEqual([ownResult.id, olderId]));
	});

	it("opens an exact older observation without fetching missing feed pages, then keeps one copy when history arrives", async () => {
		const reads: string[] = [];
		const pages: (string | null)[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", ({ params }) => {
				reads.push(String(params.resultId));
				return HttpResponse.json(completeObservation);
			}),
			// The newest page holds no review of this practice; the next one holds the selected observation.
			http.get(
				"*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews",
				({ request }) => {
					pages.push(new URL(request.url).searchParams.get("page"));
					return HttpResponse.json({ ...pageOf([]), totalPages: 2, totalElements: 1 });
				},
				{ once: true },
			),
			http.get("*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews", ({ request }) => {
				pages.push(new URL(request.url).searchParams.get("page"));
				return HttpResponse.json({ ...pageOf([groupReview]), page: 1, totalPages: 2 });
			}),
		);
		renderRouteAtWithRouter(observationPage());
		const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		assert(completeObservation.explanation !== null);
		await within(selected).findByText(completeObservation.explanation);
		expect(reads).toStrictEqual([completeObservation.id]);
		expect(pages).toStrictEqual(["0"]);
		fireEvent.click(screen.getByRole("button", { name: "View earlier reviews" }));
		await waitFor(() => expect(pages).toStrictEqual(["0", "1"]));
		await waitFor(() =>
			expect(screen.queryByRole("button", { name: "View earlier reviews" })).toBeNull(),
		);
		expect(screen.getAllByText(ownSummary)).toHaveLength(1);
		expect(pages).toStrictEqual(["0", "1"]);
		expect(reads).toStrictEqual([completeObservation.id]);
	});

	it("uses the exact reused observation link and returns to the same review with browser Back", async () => {
		const reads: string[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", ({ params }) => {
				reads.push(String(params.resultId));
				return HttpResponse.json({
					...completeObservation,
					id: reused.id,
					item: reused.item,
					practiceSlug: reused.practiceSlug,
					practiceName: reused.practiceName,
				});
			}),
		);
		const { router } = renderRouteAtWithRouter(OPEN_REVIEW_PAGE);
		const link = await screen.findByRole(
			"link",
			{ name: `Open observation for ${reused.practiceName}` },
			ROUTE_RENDER_WAIT,
		);
		expect(reads).toStrictEqual([]);
		expect(screen.queryByRole("button", { name: /^Show evidence/u })).toBeNull();
		expect(link.getAttribute("href")).toContain(reused.id);
		fireEvent.click(link);
		await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.search.observation).toBe(reused.id);
		expect(reads).toStrictEqual([reused.id]);
		router.history.back();
		await screen.findByRole("table", { name: "Every practice in this review" }, ROUTE_RENDER_WAIT);
		expect(stack(router)).toStrictEqual(["reviews:all", `review:${openProfileReview.review.id}`]);
		expect(router.state.location.search.observation).toBeUndefined();
	});

	it("keeps the filter in the address and lets go of the linked observation once the reader types", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json(completeObservation),
			),
		);
		const { router } = renderRouteAtWithRouter(observationPage());
		const search = await screen.findByRole(
			"searchbox",
			{ name: "Search observations" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.change(search, { target: { value: "#1" } });
		await waitFor(() => expect(router.state.location.search.observationQuery).toBe("#1"));
		expect(router.state.location.search.observation).toBeUndefined();
		expect(router.state.location.search.observationWork).toBeUndefined();
		fireEvent.click(screen.getByRole("button", { name: "Reset" }));
		await waitFor(() => expect(router.state.location.search.observationQuery).toBeUndefined());
	});

	it("keeps the linked observation open when the reader changes the level's timeframe", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json(completeObservation),
			),
		);
		const { router } = renderRouteAtWithRouter(observationPage());
		await screen.findByRole("searchbox", { name: "Search observations" }, ROUTE_RENDER_WAIT);

		const user = userEvent.setup();
		await user.click(screen.getByRole("combobox", { name: "Timeframe" }));
		await user.click(await screen.findByRole("option", { name: "Last 30 days" }));

		await waitFor(() => expect(router.state.location.search.observationSince).toBe("30d"));
		expect(router.state.location.search.observation).toBe(completeObservation.id);
		expect(router.state.location.search.practiceTab).toBe("results");
	});

	it("reads a selected observation for a practice with no standing or group", async () => {
		const slug = "retained-practice";
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json({ ...completeObservation, practiceSlug: slug }),
			),
		);
		renderRouteAtWithRouter(observationPage(completeObservation.id, slug));
		assert(completeObservation.explanation !== null);
		await screen.findByText(completeObservation.explanation, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("No observations yet")).toBeNull();
	});

	it("rejects a malformed observation UUID before making a detail request", async () => {
		let reads = 0;
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () => {
				reads += 1;
				return HttpResponse.json(completeObservation);
			}),
		);
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews", () =>
				HttpResponse.json(pageOf([])),
			),
		);
		const { router } = renderRouteAtWithRouter(observationPage("not-a-uuid"));
		await screen.findByRole("heading", { name: practice.name }, ROUTE_RENDER_WAIT);
		// The feed can legitimately read its newest observation; give it no row so the malformed selection is isolated.
		expect(router.state.location.search.observation).toBeUndefined();
		expect(reads).toBe(0);
	});

	it.each([
		{ id: "00000000-0000-0000-0000-00000000ffff", practiceSlug: practice.slug },
		{ id: completeObservation.id, practiceSlug: "another-practice" },
	])(
		"refuses detail whose identity differs from the selected practice or UUID: $id/$practiceSlug",
		async (identity) => {
			server.use(
				http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
					HttpResponse.json({
						...completeObservation,
						...identity,
						explanation: "UNRELATED_OBSERVATION_CANARY",
					}),
				),
			);
			renderRouteAtWithRouter(observationPage());
			await screen.findByText(
				"This observation does not belong to this practice. Open it from its review.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			expect(screen.queryByText("UNRELATED_OBSERVATION_CANARY")).toBeNull();
		},
	);

	it("shows no detail or retry when the own endpoint refuses access", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
			),
		);
		renderRouteAtWithRouter(observationPage());
		await screen.findByText(
			"You do not have access to this observation",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull();
	});

	it("restores the exact selected observation after reloading its address", async () => {
		let reads = 0;
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () => {
				reads += 1;
				return HttpResponse.json(completeObservation);
			}),
		);
		const { router } = renderRouteAtWithRouter(observationPage());
		await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		const address = router.state.location.href;
		cleanup();
		renderRouteAtWithRouter(address);
		await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		expect(reads).toBe(2);
	});

	it("leads with the selected observation and keeps it through a visit to the Guide tab", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
				HttpResponse.json(bundledGuidance),
			),
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json(completeObservation),
			),
		);
		const { router } = renderRouteAtWithRouter(observationPage());
		const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		const observations = screen.getByRole("tabpanel", { name: /^Observations/u });
		expect(within(observations).getByRole("list", { name: "Reviews" })).toBe(selected);
		// The guidance carries a picture and a guide; neither stands above the observation.
		const guideTab = await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT);
		expect(screen.queryByRole("region", { name: "Introduction" })).toBeNull();

		fireEvent.click(guideTab);
		const intro = await screen.findByRole("region", { name: "Introduction" }, SETTLE_WAIT);
		await within(intro).findByRole("img", { name: bundledGuidance.visual.alt }, SETTLE_WAIT);
		screen.getByRole("heading", { level: 4, name: "How to do it" });
		await waitFor(() => expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull());
		await waitFor(() => expect(router.state.location.search.practiceTab).toBe("guide"));
		expect(router.state.location.search.observation).toBe(completeObservation.id);

		fireEvent.click(screen.getByRole("tab", { name: /^Observations/u }));
		const back = await screen.findByRole("list", { name: "Reviews" }, SETTLE_WAIT);
		assert(completeObservation.explanation !== null);
		await within(back).findByText(completeObservation.explanation);
		expect(router.state.location.search.observation).toBe(completeObservation.id);
		// The Guide panel leaves a frame after the Observations panel arrives.
		await waitFor(() => expect(screen.queryByRole("region", { name: "Introduction" })).toBeNull());
	});

	it("does not invent explanation or evidence when the retained detail makes them unavailable", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json({
					...completeObservation,
					outcome: "COULD_NOT_DETERMINE",
					explanation: null,
					problems: [],
					evidence: null,
					example: null,
					feedback: [],
					severity: null,
				}),
			),
		);
		renderRouteAtWithRouter(observationPage());
		const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await within(selected).findByText(
			"No explanation, evidence or feedback is available for this observation.",
		);
		expect(within(selected).queryByText("Next step")).toBeNull();
		expect(within(selected).queryByText(/PracticeCatalogLoader/u)).toBeNull();
	});

	it("keeps a failed observation read retryable and replaces it with the complete detail after recovery", async () => {
		let reads = 0;
		server.use(
			http.get(
				"*/workspaces/:workspaceSlug/practices/results/:resultId",
				() => {
					reads += 1;
					return HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 });
				},
				{ once: true },
			),
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () => {
				reads += 1;
				return HttpResponse.json(completeObservation);
			}),
		);
		renderRouteAtWithRouter(observationPage());
		await screen.findByText("We could not load this observation", undefined, ROUTE_RENDER_WAIT);
		const failedReads = reads;
		expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		expect(reads).toBe(failedReads + 1);
	});

	it.each(["MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE"] as const)(
		"keeps the complete explanation for %s without fabricating a problem",
		async (outcome) => {
			server.use(
				http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
					HttpResponse.json({ ...completeObservation, outcome, problems: [], severity: null }),
				),
			);
			renderRouteAtWithRouter(observationPage());
			const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
			assert(completeObservation.explanation !== null);
			await within(selected).findByText(completeObservation.explanation);
			expect(within(selected).queryByText("Problems")).toBeNull();
			expect(within(selected).queryByText("Next step")).toBeNull();
		},
	);
});

/** One piece of feedback on the page, about the practice the level opens. */
const feedback: PracticePageFeedback = {
	kind: "FEEDBACK",
	unverifiedHistory: false,
	id: "00000000-0000-0000-0000-000000000201",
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

/** The practice's own picture and guide, as the server returns them for the open practice. */
const guidance = bundledGuidance satisfies PracticeGuidanceDto;

const PRACTICE_PAGE = `${PAGE}?detail=${encodeURIComponent(JSON.stringify([group, practiceEntry]))}`;

describe("the feedback an observation gave", () => {
	afterEach(() => {
		vi.restoreAllMocks();
	});

	// The address takes a card's id as a UUID, as the server writes them.
	const pageCard: PracticePageFeedback = {
		...feedback,
		id: "00000000-0000-4000-8000-000000000201",
	};

	/** The open observation, with one delivered piece at `destination`. */
	const withFeedback = (destination: "PRACTICE_PAGE" | "CONVERSATION") => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json({
					...completeObservation,
					feedback: [
						{
							id: pageCard.id,
							destination,
							state: "DELIVERED",
							deliveredAt: "2026-09-09T14:20:00Z",
							copies: [],
						},
					],
				}),
			),
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
				HttpResponse.json([pageCard]),
			),
		);
	};

	it("opens its card on the Feedback tab, and Back finds the observation open again", async () => {
		withFeedback("PRACTICE_PAGE");
		const scrolledTo: string[] = [];
		vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (this: Element) {
			scrolledTo.push(this.textContent);
		});
		const { router } = renderRouteAtWithRouter(observationPage());
		const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await within(selected).findByRole(
			"link",
			{ name: "Read it on this practice’s Feedback tab" },
			SETTLE_WAIT,
		);
		// The observation stands on its own until its history loads and draws its row again, so the
		// link is read once the history is the one list.
		await waitFor(() => expect(screen.getAllByRole("list", { name: "Reviews" })).toHaveLength(1));
		fireEvent.click(screen.getByRole("link", { name: "Read it on this practice’s Feedback tab" }));
		// The Feedback tab is the default, so the address leaves it out.
		await waitFor(() => {
			expect(screen.getByRole("tab", { name: /^Feedback/u }).getAttribute("aria-selected")).toBe(
				"true",
			);
		}, SETTLE_WAIT);
		// The card the link named scrolls into view as it arrives.
		await waitFor(() => expect(scrolledTo.join("\n")).toContain(pageCard.headline), SETTLE_WAIT);
		// The address lets go of the card on arrival, so a reload or a later visit does not mark it again.
		await waitFor(() => expect(router.state.location.search.feedbackCard).toBeUndefined());
		expect(router.state.location.search.observation).toBe(completeObservation.id);

		router.history.back();
		await waitFor(() => expect(router.state.location.search.practiceTab).toBe("results"));
		const back = await screen.findByRole("list", { name: "Reviews" }, SETTLE_WAIT);
		assert(completeObservation.explanation !== null);
		await within(back).findByText(completeObservation.explanation, undefined, SETTLE_WAIT);
	});

	it("opens the observation behind a card's clean work, and keeps its refusal", async () => {
		const refused = "00000000-0000-4000-8000-000000000301";
		const reads: string[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
				HttpResponse.json([
					{
						...pageCard,
						cleanWork: [
							{
								resultId: refused,
								reviewId: "00000000-0000-4000-8000-000000000302",
								item: completeObservation.item,
								recordedAt: new Date("2026-09-10T09:00:00Z"),
							},
						],
					},
				]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", ({ params }) => {
				reads.push(String(params.resultId));
				return notFound();
			}),
		);
		const { router } = renderRouteAtWithRouter(PAGE);
		const open = await screen.findByRole(
			"button",
			{ name: /^Open the observation on /u },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(open);
		// The own read refuses it as not found, and the level says so rather than showing anything of it.
		await screen.findByText("We could not find this observation", undefined, SETTLE_WAIT);
		expect(router.state.location.search.observation).toBe(refused);
		expect(router.state.location.search.practiceTab).toBe("results");
		expect(reads).toContain(refused);
		assert(completeObservation.explanation !== null);
		expect(screen.queryByText(completeObservation.explanation)).toBeNull();
	});

	it("shows the linked observation when the practice filters would hide it", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/standings", () =>
				HttpResponse.json([{ ...practice, groupSlug: null, groupName: null }]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
				HttpResponse.json([
					{
						...pageCard,
						evidence: [
							{
								resultId: completeObservation.id,
								reviewId: completeObservation.reviewId,
								item: completeObservation.item,
								recordedAt: completeObservation.recordedAt,
								summary: completeObservation.summary,
							},
						],
					},
				]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", () =>
				HttpResponse.json(completeObservation),
			),
		);
		const { router } = renderRouteAtWithRouter(
			`${PAGE}?detail=${practiceEntry}&practiceTab=results&observationOutcome=MET&observationSince=30d`,
		);
		await screen.findByText("No observations match your filters", undefined, ROUTE_RENDER_WAIT);
		fireEvent.click(screen.getByRole("tab", { name: /^Feedback/u }));
		const feedbackPanel = await screen.findByRole("tabpanel", { name: /^Feedback/u });
		const open = await within(feedbackPanel).findByRole("button", {
			name: /^Open the observation on /u,
		});
		fireEvent.click(open);

		const observations = await screen.findByRole("tabpanel", { name: /^Observations/u });
		const reviews = await within(observations).findByRole("list", { name: "Reviews" }, SETTLE_WAIT);
		assert(completeObservation.explanation !== null);
		await within(reviews).findByText(completeObservation.explanation);
		expect(router.state.location.search.observation).toBe(completeObservation.id);
		expect(router.state.location.searchStr).not.toContain("observationOutcome");
		expect(router.state.location.searchStr).not.toContain("observationSince");
	});

	it("links feedback raised in conversation to the conversation with Hephaestus", async () => {
		withFeedback("CONVERSATION");
		renderRouteAtWithRouter(observationPage());
		const selected = await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		const link = await within(selected).findByRole(
			"link",
			{ name: "Read it in your conversation" },
			SETTLE_WAIT,
		);
		expect(link.getAttribute("href")).toBe("/w/acme/conversation");
	});

	it("turns the observations' timeframe into the since the group's reviews ask for", async () => {
		const noon = new Date(2026, 8, 22, 12, 0);
		vi.useFakeTimers({ toFake: ["Date"] });
		vi.setSystemTime(noon);
		try {
			const asked: (string | null)[] = [];
			server.use(
				http.get(
					"*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews",
					({ request }) => {
						asked.push(new URL(request.url).searchParams.get("since"));
						return HttpResponse.json(pageOf([groupReview]));
					},
				),
			);
			renderRouteAtWithRouter(`${PRACTICE_PAGE}&practiceTab=results&observationSince=30d`);
			await waitFor(
				() => expect(asked.at(-1)).toBe(reviewRangeStart(noon.getTime(), "30d").toISOString()),
				SETTLE_WAIT,
			);
		} finally {
			vi.useRealTimers();
		}
	});
});

describe("practice introduction", () => {
	let guidanceAsked: unknown[] = [];

	beforeEach(() => {
		guidanceAsked = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", ({ params }) => {
				guidanceAsked.push(params.practiceSlug);
				return HttpResponse.json(guidance);
			}),
		);
	});
	it("asks for the guidance only for the practice that is open", async () => {
		const router = await renderProfile();
		expect(guidanceAsked).toStrictEqual([]);

		await openPractice(router);

		// The level opens on its feedback; the introduction and its picture are the Guide tab's.
		const tab = await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT);
		expect(screen.queryByRole("region", { name: "Introduction" })).toBeNull();
		fireEvent.click(tab);
		const intro = await screen.findByRole("region", { name: "Introduction" }, SETTLE_WAIT);
		await within(intro).findByRole("img", { name: guidance.visual.alt }, SETTLE_WAIT);
		expect(guidanceAsked).toStrictEqual([practice.slug]);
	});

	it("opens a feedback card's Learn more on the practice's introduction and picture", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
				HttpResponse.json([feedback]),
			),
		);
		const { router } = renderRouteAtWithRouter(PAGE);

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Learn more about this practice" },
				ROUTE_RENDER_WAIT,
			),
		);

		const tab = await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT);
		expect(tab.getAttribute("aria-selected")).toBe("true");
		await waitFor(() => expect(router.state.location.search.practiceTab).toBe("guide"));
		expect(stackInSearch(router.state.location.search.detail)).toContain(practiceEntry);
		const intro = await screen.findByRole("region", { name: "Introduction" }, SETTLE_WAIT);
		await within(intro).findByRole("img", { name: guidance.visual.alt }, SETTLE_WAIT);
	});

	it("opens the guide a link asks for, in the practice's Guide tab", async () => {
		renderRouteAtWithRouter(`${PRACTICE_PAGE}&practiceTab=guide`);
		await screen.findByRole("heading", { name: practice.name }, ROUTE_RENDER_WAIT);

		const tab = await screen.findByRole("tab", { name: "Guide" }, SETTLE_WAIT);
		expect(tab.getAttribute("aria-selected")).toBe("true");
		screen.getByRole("heading", { level: 4, name: "How to do it" });
	});

	it("says a practice with no standing is loading until its guidance answers", async () => {
		const answer = deferred();
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviewed", () =>
				HttpResponse.json([
					...reviewedPractices,
					{
						slug: "pair-on-schema-changes",
						name: "Pair on schema changes",
						group: null,
						whyItMatters: null,
						whatGoodLooksLike: null,
					} satisfies ReviewedPractice,
				]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", async () => {
				await answer.promise;
				return HttpResponse.json({
					...plainGuidance,
					practiceSlug: "pair-on-schema-changes",
				} satisfies PracticeGuidanceDto);
			}),
		);
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify(["practice:pair-on-schema-changes"]))}`,
		);
		const onlyGuidance = "This practice offers guidance without automated review.";
		try {
			const level = await screen.findByRole(
				"dialog",
				{ name: "Pair on schema changes" },
				ROUTE_RENDER_WAIT,
			);
			await within(level).findByText("Loading this practice…", undefined, SETTLE_WAIT);
			expect(within(level).queryByText(onlyGuidance)).toBeNull();

			answer.resolve();
			await within(level).findByText(onlyGuidance, undefined, SETTLE_WAIT);
			expect(within(level).queryByText("Loading this practice…")).toBeNull();
		} finally {
			answer.resolve();
		}
	});

	it("shows a practice with no standing from its catalog words and guide, with no result made up", async () => {
		const sentence = "We pair on every schema change before it reaches review.";
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviewed", () =>
				HttpResponse.json([
					...reviewedPractices,
					{
						slug: "pair-on-schema-changes",
						name: "Pair on schema changes",
						group: null,
						whyItMatters: sentence,
						whatGoodLooksLike: null,
					} satisfies ReviewedPractice,
				]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
				HttpResponse.json({
					...plainGuidance,
					practiceSlug: "pair-on-schema-changes",
					guide: guidance.guide,
				} satisfies PracticeGuidanceDto),
			),
		);
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify(["practice:pair-on-schema-changes"]))}`,
		);

		await screen.findByText(
			"This practice offers guidance without automated review.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		screen.getByText(sentence);
		screen.getByRole("heading", { name: "Pair on schema changes" });
		screen.getByRole("heading", { level: 4, name: "How to do it" });
		expect(screen.queryByRole("tab", { name: /^Observations/u })).toBeNull();
		// The page behind counts its own practices by standing; the level makes up none for this one.
		const level = screen.getByRole("dialog", { name: "Pair on schema changes" });
		expect(within(level).queryByText("Not reviewed")).toBeNull();
	});
});

/**
 * An accepted ask names the review it created. The reader's own detail of it answers before it
 * records anything — its own status, nothing listed yet — so the way to it is a link to their own
 * review, followed only when they choose.
 */
describe("the way to a review an accepted ask created", () => {
	const NEW_ID = "0f2b7c1e-9a3d-4c5b-8e1f-2d6a7b8c9d01";

	/** The server's answer for a review the reader just asked for, before it records anything. */
	function requestedDetail(item: ProfileReviewDetail["review"]["item"]): ProfileReviewDetail {
		const review: ProfileReviewDetail["review"] = {
			...openProfileReview.review,
			id: NEW_ID,
			item,
			origin: "REQUEST",
			status: "QUEUED",
			completedAt: undefined,
		};
		return {
			...openProfileReviewDetail,
			review,
			results: [],
			feedback: [],
			trace: { item, review, events: [], results: [] },
			practiceOutcomes: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
		};
	}

	/** Accepts every ask as the new review and serves that review; counts the asks and its reads. */
	function acceptAsks(item: ProfileReviewDetail["review"]["item"]) {
		const asked: unknown[] = [];
		let reads = 0;
		server.use(
			http.post("*/workspaces/:workspaceSlug/practices/review-requests", async ({ request }) => {
				asked.push(await request.json());
				return HttpResponse.json({ status: "SUBMITTED", reviewId: NEW_ID });
			}),
			http.get(`*/workspaces/:workspaceSlug/practice-profile/reviews/${NEW_ID}`, () => {
				reads += 1;
				return HttpResponse.json(requestedDetail(item));
			}),
		);
		return { asked, reads: () => reads };
	}

	const STILL_EMPTY = "Observations appear here as the review reaches each practice.";

	it("answers a row with the new review opened over the list, and says it on no other work's review", async () => {
		const row = profileReviews.find((entry) => entry.review.item.label === "#890");
		assert(row, "The fixtures carry a review of #890");
		expect(row.review.item.id).not.toBe(openProfileReview.review.item.id);
		const { asked, reads } = acceptAsks(row.review.item);
		const router = await renderProfile();
		fireEvent.click(await openReviewsChip());
		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Request another review: #890" },
				ROUTE_RENDER_WAIT,
			),
		);

		const note = await screen.findByRole("note", undefined, SETTLE_WAIT);
		expect(asked).toStrictEqual([{ itemId: row.review.item.id }]);
		expect(stack(router)).toStrictEqual(["reviews:all"]);
		fireEvent.click(within(note).getByRole("link", { name: "View requested review" }));

		await waitFor(() => expect(stack(router)).toStrictEqual(["reviews:all", `review:${NEW_ID}`]));
		await screen.findByText(STILL_EMPTY, undefined, ROUTE_RENDER_WAIT);
		expect(reads()).toBeGreaterThan(0);
		await waitFor(() => expect(screen.queryByRole("note")).toBeNull());

		// One step over the list: Back closes it onto the list and its note.
		router.history.back();
		await waitFor(() => expect(stack(router)).toStrictEqual(["reviews:all"]));
		await screen.findByRole("note", undefined, SETTLE_WAIT);

		// A review of other work is not where this ask was made.
		fireEvent.click(
			await screen.findByRole("button", { name: openReviewRowName }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() =>
			expect(stack(router)).toStrictEqual(["reviews:all", `review:${openProfileReview.review.id}`]),
		);
		await screen.findByRole("table", { name: "Every practice in this review" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(screen.queryByRole("note")).toBeNull());
		expect(asked).toHaveLength(1);
	});
});

const responseControls = async () => {
	const router = await renderProfile();
	await screen.findByText(feedback.headline, undefined, ROUTE_RENDER_WAIT);
	const ratings = screen.queryAllByRole("button", { name: "Helpful" }).length;
	const answers = screen.queryAllByRole("button", { name: "I fixed this" }).length;
	await openPractice(router);
	await showResults();
	await screen.findAllByText(ownSummary, undefined, ROUTE_RENDER_WAIT);
	return {
		ratings,
		answers,
		responses: screen.queryAllByRole("group", { name: /^Your response to the feedback/u }).length,
	};
};

describe("practice profile response controls", () => {
	beforeEach(() => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
				HttpResponse.json([feedback]),
			),
		);
	});

	it("offers the developer a rating and an answer on the card, and no response inside an observation", async () => {
		// The feedback is answered where it is; the observation only says where it went.
		await expect(responseControls()).resolves.toStrictEqual({
			ratings: 1,
			answers: 1,
			responses: 0,
		});
	});

	it.each([
		["a rating", "Helpful", "What worked about this feedback?", { usefulness: "HELPFUL" }],
		["a disagreement", "Disagree", "What is wrong in this feedback?", { resolution: "DISAGREE" }],
	])("keeps the note under %s when it does not save", async (_, name, label, answer) => {
		const note = "The rename was separate.";
		const path = "*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/response";
		const sent: unknown[] = [];
		let saved: object | null = null;
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
				HttpResponse.json([{ ...feedback, response: saved }]),
			),
			http.put(path, async ({ request }) => {
				const body = await request.json();
				assert(isRecord(body));
				sent.push(body);
				saved = { ...body, createdAt: feedback.preparedAt };
				return HttpResponse.json(saved);
			}),
		);
		await renderProfile();
		await userEvent.click(await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT));
		const field = await screen.findByRole<HTMLInputElement>("textbox", { name: label });
		await waitFor(() => expect(field.disabled).toBe(false));
		await userEvent.type(field, note);

		// The press on a rating saved it; only the note meets the failing server.
		sent.length = 0;
		server.use(
			http.put(
				path,
				async ({ request }) => {
					sent.push(await request.json());
					return HttpResponse.json(
						{ status: 500, detail: "The server is restarting." },
						{ status: 500 },
					);
				},
				{ once: true },
			),
		);
		await userEvent.click(screen.getByRole("button", { name: "Send" }));
		await screen.findByText("The server is restarting.");
		expect(screen.getByRole<HTMLInputElement>("textbox", { name: label }).value).toBe(note);

		await userEvent.click(screen.getByRole("button", { name: "Send" }));
		await waitFor(() => expect(screen.queryByRole("textbox", { name: label })).toBeNull());
		expect(sent).toStrictEqual([
			{ ...answer, comment: note },
			{ ...answer, comment: note },
		]);
	});

	it.each([
		["a rating", "Helpful", { usefulness: "HELPFUL" }],
		["an answer", "I fixed this", { resolution: "ADDRESSED" }],
	])("saves %s at one press and keeps its name while it saves", async (_, name, expected) => {
		const written: unknown[] = [];
		const held = deferred();
		server.use(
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
		await renderProfile();
		const control = await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT);
		expect(control.getAttribute("aria-pressed")).toBe("false");

		await userEvent.click(control);

		// Pressed and held before the server answers: a second press sends nothing.
		await waitFor(() => expect(control.getAttribute("aria-pressed")).toBe("true"));
		await waitFor(() => expect(control.getAttribute("aria-disabled")).toBe("true"));
		expect(control).toBe(screen.getByRole("button", { name }));
		expect(document.activeElement).toBe(control);
		await userEvent.click(control);
		held.resolve();
		await waitFor(() => expect(control.getAttribute("aria-disabled")).not.toBe("true"));
		expect(written).toStrictEqual([[feedback.id, expected]]);
	});
});

const pullRequestEvidence = (number: number) => ({
	resultId: `0b9c6f0e-0000-4000-8000-0000000090${number}`,
	reviewId: `5d1e2a3b-0000-4000-8000-0000000090${number}`,
	recordedAt: "2026-09-08T10:00:00Z",
	summary: null,
	item: {
		kind: "scm.pull_request",
		id: String(9000 + number),
		label: `#${number}`,
		title: `Pull request ${number}`,
		provider: "GITHUB" as const,
	},
});

/** A practice of the open group that every review so far found not to apply. */
const neverApplied = practiceStandings.find(
	(each) => each.groupSlug === packagingGroup.slug && each.slug !== practice.slug,
);
if (!neverApplied) {
	throw new Error("The fixtures carry a second practice in the packaging group");
}
const withNeverApplied = practiceStandings.map((each) =>
	each.slug === neverApplied.slug
		? { ...each, standing: "NO_OPPORTUNITY" as const, doesNotApplyOnly: true }
		: each,
);

/** Every practice of the packaging group never applied. */
const packagingNeverApplied = practiceStandings.map((each) =>
	each.groupSlug === packagingGroup.slug
		? { ...each, standing: "NO_OPPORTUNITY" as const, doesNotApplyOnly: true }
		: each,
);
/** The server reads such a group as NO_OPPORTUNITY. */
const packagingGroupNothingToReport = Object.values(groupStandings).map((each) =>
	each.groupSlug === packagingGroup.slug ? { ...each, standing: "NO_OPPORTUNITY" as const } : each,
);

describe("practice profile pattern label and folds", () => {
	const patterned = {
		...feedback,
		evidence: [pullRequestEvidence(21), pullRequestEvidence(22)],
	};
	const groupPage = `${PAGE}?detail=${encodeURIComponent(JSON.stringify([group]))}`;

	it("folds a practice that never applied under its group's table, with no standing yet", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/standings", () =>
				HttpResponse.json(withNeverApplied),
			),
		);
		const openNeverApplied = { name: `Open practice ${neverApplied.name}` };
		const fold = { name: "Practices with no standing yet" };

		renderRouteAtWithRouter(groupPage);
		const folded = await screen.findByRole("button", fold, ROUTE_RENDER_WAIT);
		expect(folded.getAttribute("aria-expanded")).toBe("false");
		expect(screen.queryByRole("button", openNeverApplied)).toBeNull();
		cleanup();

		// Its own level says the same, in place of "Nothing to report yet"; why stays behind the badge.
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify([group, `practice:${neverApplied.slug}`]))}`,
		);
		await expect(
			screen.findAllByRole("button", { name: "No standing yet" }, ROUTE_RENDER_WAIT),
		).resolves.not.toHaveLength(0);
		expect(screen.queryByText("Does not apply to your work yet")).toBeNull();
	});

	it("says on the practice's Guide tab that it never applied to the reader's work", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/standings", () =>
				HttpResponse.json(withNeverApplied),
			),
		);
		renderRouteAtWithRouter(
			`${PAGE}?detail=${encodeURIComponent(JSON.stringify([group, `practice:${neverApplied.slug}`]))}&practiceTab=guide`,
		);

		const tab = await screen.findByRole("tab", { name: "Guide" }, ROUTE_RENDER_WAIT);
		expect(tab.getAttribute("aria-selected")).toBe("true");
		// In the tab, not the badge's own description in the level's header.
		within(screen.getByRole("tabpanel", { name: "Guide" })).getByText(
			"This practice has no standing from your work in the last 90 days. The observations that count say that it did not apply to your work. This is not a gap.",
		);
	});

	it("names a group whose every practice never applied as having no standing yet", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/standings", () =>
				HttpResponse.json(packagingNeverApplied),
			),
			http.get("*/workspaces/:workspaceSlug/practice-groups/standings", () =>
				HttpResponse.json(packagingGroupNothingToReport),
			),
		);
		renderRouteAtWithRouter(groupPage);
		await expect(
			screen.findAllByRole("button", { name: "No standing yet" }, ROUTE_RENDER_WAIT),
		).resolves.not.toHaveLength(0);
		expect(screen.queryByText("Nothing to report yet")).toBeNull();
		expect(screen.queryByText("Does not apply to your work yet")).toBeNull();
	});

	it("shows the pattern as a plain label in the group's table", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
				HttpResponse.json([patterned]),
			),
		);
		renderRouteAtWithRouter(groupPage);
		const label = await screen.findByText(/^Has open feedback/u, {}, ROUTE_RENDER_WAIT);
		expect(label.closest("button")).toBeNull();
	});
});

/** The reader's own membership in the workspace, with the given role. */
const ownMembership = (role: WorkspaceMembership["role"]) =>
	http.get("*/workspaces/:workspaceSlug/members/me", () =>
		HttpResponse.json({ ...membership, role }),
	);

/** The paths a blocked profile asks for until its reason shows, for a reader with the given role. */
async function pathsOfBlockedProfile(role: WorkspaceMembership["role"]): Promise<Set<string>> {
	const paths = new Set<string>();
	const record = ({ request }: { request: Request }) => {
		paths.add(new URL(request.url).pathname);
	};
	server.use(
		dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "REVIEWS_OFF" }),
		ownMembership(role),
	);
	server.events.on("request:start", record);
	try {
		await renderProfile();
		await screen.findByText("Practice reviews are off here", undefined, ROUTE_RENDER_WAIT);
	} finally {
		server.events.removeListener("request:start", record);
	}
	return paths;
}

/** The overview of a member who has no recorded review yet, with the server's word on readiness. */
const dayOneOverview = (reviewReadiness: PracticeProfileOverview["reviewReadiness"]) =>
	http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
		HttpResponse.json({ ...OVERVIEW_FIXTURE, latestReview: null, reviewReadiness }),
	);

/** The member onboarding read, with the reader's AI choice and accounts as the server reports them. */
const onboardingAnswers = (overrides: Partial<WorkspaceOnboarding>) =>
	http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
		HttpResponse.json({ ...workspaceOnboarding(), ...overrides }),
	);

const GITLAB_LINK = {
	available: true,
	connectionId: 3,
	displayName: "GitLab",
	linked: false,
	providerType: "GITLAB",
	required: true,
};

/** The Get started popover, once it is open. */
const getStartedCard = async () =>
	screen.findByRole("dialog", { name: "Get started" }, ROUTE_RENDER_WAIT);

/** The sidebar button, by the count it names. */
const getStartedPill = async (count: string) =>
	screen.findByRole("button", { name: `Get started ${count} done` }, ROUTE_RENDER_WAIT);

/** Opens the popover from the sidebar button, as a reader does. */
async function openGetStarted(count: string) {
	fireEvent.click(await getStartedPill(count));
	return getStartedCard();
}

/** The member onboarding of one reader, whose choice the server keeps for each of their devices. */
function keepGetStartedChoice(hidden: boolean) {
	const kept = { hidden };
	server.use(
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({ ...workspaceOnboarding(), getStartedHidden: kept.hidden }),
		),
		http.put<never, UpdateGetStartedData["body"]>(
			"*/workspaces/acme/onboarding/me/get-started",
			async ({ request }) => {
				const { hidden: asked } = await request.json();
				kept.hidden = asked;
				return HttpResponse.json({ ...workspaceOnboarding(), getStartedHidden: kept.hidden });
			},
		),
	);
	return kept;
}

describe("Get started", () => {
	beforeEach(() => server.use(onboardingAnswers({})));

	it("waits in the sidebar while a step is open, opens nothing by itself, and Continue leads to the step", async () => {
		server.use(
			dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "NOT_ELIGIBLE" }),
			onboardingAnswers({
				enabled: true,
				links: [GITLAB_LINK],
				aiOptions: [
					{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: true, models: [] },
				],
			}),
		);
		await renderProfile();
		await getStartedPill("0 of 3");
		expect(screen.queryByRole("dialog", { name: "Get started" })).toBeNull();
		const card = await openGetStarted("0 of 3");
		const next = within(card).getByRole("link", {
			name: "Continue: Choose which AI may answer your questions",
		});
		const href = new URL(String(next.getAttribute("href")), "https://app.invalid");
		expect(href.pathname).toBe("/w/acme/onboarding");
		expect(href.searchParams.get("returnTo")).toBe(PAGE);
		// The review waits for the account above it, so it offers no second way on.
		within(card).getByText("Cannot start yet");
	});

	it("hides when the reader says so, on their next device too, and comes back with Undo", async () => {
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		const kept = keepGetStartedChoice(false);
		await renderProfile();
		const card = await openGetStarted("0 of 1");
		fireEvent.click(within(card).getByRole("button", { name: "Hide" }));
		const undo = await screen.findByRole("button", { name: "Undo" });
		await waitFor(() => expect(screen.queryByRole("button", { name: /^Get started/u })).toBeNull());
		expect(kept.hidden).toBe(true);
		fireEvent.click(undo);
		await getStartedPill("0 of 1");
		expect(kept.hidden).toBe(false);
	});

	it("stays hidden when a read from before the save answers after it", async () => {
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		keepGetStartedChoice(false);
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		const card = await openGetStarted("0 of 1");
		const asked = deferred();
		const answer = deferred();
		server.use(
			http.get("*/workspaces/acme/onboarding/me", async () => {
				asked.resolve();
				await answer.promise;
				return HttpResponse.json({ ...workspaceOnboarding(), getStartedHidden: false });
			}),
		);
		const queryKey = getMemberOnboardingQueryKey({ path: { workspaceSlug: "acme" } });
		const lateRead = queryClient.refetchQueries({ queryKey });
		await asked.promise;
		fireEvent.click(within(card).getByRole("button", { name: "Hide" }));
		await screen.findByRole("button", { name: "Undo" });
		answer.resolve();
		await lateRead;
		expect(queryClient.getQueryData(queryKey)).toMatchObject({ getStartedHidden: true });
		expect(screen.queryByRole("button", { name: /^Get started/u })).toBeNull();
	});

	it("sends the next answer only after the server answered the one before", async () => {
		const media = window.matchMedia.bind(window);
		using _narrow = vi
			.spyOn(window, "matchMedia")
			.mockImplementation((query) =>
				Object.assign(media(query), { matches: query === "(max-width: 767px)" }),
			);
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		const firstAnswer = deferred();
		const asked: boolean[] = [];
		server.use(
			http.get("*/workspaces/acme/onboarding/me", () =>
				HttpResponse.json({ ...workspaceOnboarding(), getStartedHidden: false }),
			),
			http.put<never, UpdateGetStartedData["body"]>(
				"*/workspaces/acme/onboarding/me/get-started",
				async ({ request }) => {
					const { hidden } = await request.json();
					asked.push(hidden);
					if (asked.length === 1) {
						await firstAnswer.promise;
					}
					return HttpResponse.json({ ...workspaceOnboarding(), getStartedHidden: hidden });
				},
			),
		);
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		const hide = await screen.findByRole("button", { name: "Hide Get started" }, ROUTE_RENDER_WAIT);
		fireEvent.click(hide);
		fireEvent.click(hide);
		await waitFor(() => expect(asked).toHaveLength(1));
		expect(queryClient.isMutating()).toBe(2);
		await nextFrame();
		expect(asked).toEqual([true]);
		firstAnswer.resolve();
		await waitFor(() => expect(queryClient.isMutating()).toBe(0));
		expect(asked).toEqual([true, true]);
	});

	it("shows again from the Get started page on a device where the reader never hid it", async () => {
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		const kept = keepGetStartedChoice(true);
		const { router } = renderRouteAtWithRouter("/w/acme/onboarding");
		const section = await screen.findByRole("region", { name: "Get started" }, ROUTE_RENDER_WAIT);
		fireEvent.click(within(section).getByRole("button", { name: "Show it again" }));
		await waitFor(() =>
			expect(within(section).queryByRole("button", { name: "Show it again" })).toBeNull(),
		);
		expect(kept.hidden).toBe(false);
		await router.navigate({
			to: "/w/$workspaceSlug/practice-profile",
			params: { workspaceSlug: "acme" },
		});
		await getStartedPill("0 of 1");
	});

	it("stays when the server did not save that it is hidden", async () => {
		server.use(
			dayOneOverview(READY_REVIEW_READINESS),
			http.put("*/workspaces/acme/onboarding/me/get-started", () =>
				HttpResponse.json({ status: 503 }, { status: 503 }),
			),
		);
		await renderProfile();
		const card = await openGetStarted("0 of 1");
		fireEvent.click(within(card).getByRole("button", { name: "Hide" }));
		await screen.findByText("We could not hide Get started");
		await getStartedPill("0 of 1");
		expect(screen.queryByRole("button", { name: "Undo" })).toBeNull();
	});

	it("opens the page from an old guided-tour link, and the link's tour opens nothing", async () => {
		const { router } = renderRouteAtWithRouter(`${PAGE}?tour=how-it-works`);
		await screen.findByRole("heading", { level: 1, name: "Practice profile" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe(PAGE);
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	it("leaves no Get started for a review that only an admin can unblock", async () => {
		server.use(dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "REVIEWS_OFF" }));
		await renderProfile();
		await screen.findByText("Practice reviews are off here", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /^Get started/u })).toBeNull();
	});

	it("is one line in the page on a narrow window, and its link moves focus to the Get started page", async () => {
		const media = window.matchMedia.bind(window);
		using _narrow = vi
			.spyOn(window, "matchMedia")
			.mockImplementation((query) =>
				Object.assign(media(query), { matches: query === "(max-width: 767px)" }),
			);
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		const { router } = renderRouteAtWithRouter(PAGE);
		const entry = await screen.findByRole(
			"link",
			{ name: /^Get started 0 of 1 done/u },
			ROUTE_RENDER_WAIT,
		);
		// The line is in the main content, before the page; the sidebar has no button, and nothing floats.
		const main = screen.getByRole("main");
		expect(main.contains(entry)).toBe(true);
		expect(screen.queryByRole("button", { name: /^Get started/u })).toBeNull();
		expect(screen.queryByRole("dialog", { name: "Get started" })).toBeNull();

		fireEvent.click(entry);
		const heading = await screen.findByRole(
			"heading",
			{ level: 2, name: "Get started" },
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe("/w/acme/onboarding");
		expect(router.state.location.hash).toBe("get-started");
		await waitFor(() => expect(document.activeElement).toBe(heading));
	});

	it("offers Ask Hephaestus only where Hephaestus can answer", async () => {
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		await renderProfile();
		const ask = within(await openGetStarted("0 of 1")).getByRole("link", {
			name: "Ask Hephaestus a question",
		});
		expect(ask.getAttribute("href")).toBe("/w/acme/conversation");

		cleanup();
		server.use(onboardingAnswers({ conversationRefusal: "UNAVAILABLE" }));
		await renderProfile();
		const card = await openGetStarted("0 of 1");
		expect(within(card).queryByRole("link", { name: "Ask Hephaestus a question" })).toBeNull();
	});

	it("walks a new member through the example from a deep link and back, without opening their feedback", async () => {
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		const seen: { method: string; path: string }[] = [];
		const record = ({ request }: { request: Request }) => {
			seen.push({ method: request.method, path: new URL(request.url).pathname });
		};
		server.events.on("request:start", record);
		try {
			// A deep link to Activity: the member has no review yet, and Get started waits in the sidebar.
			const { router } = renderRouteAtWithRouter("/w/acme/activity?range=all");
			const card = await openGetStarted("0 of 1");
			// The first review waits for the member's own work, so Continue offers the example.
			const enter = within(card).getByRole("link", {
				name: "Continue: Follow an example of feedback",
			});
			const entry = new URL(String(enter.getAttribute("href")), "https://app.invalid");
			expect(entry.pathname).toBe("/w/acme/example");
			expect(entry.searchParams.get("returnTo")).toBe("/w/acme/activity?range=all");
			// The link preloads on intent; the example's route has no loader, so a preload reads nothing.
			await router.preloadRoute({
				to: "/w/$workspaceSlug/example",
				params: { workspaceSlug: "acme" },
				search: { returnTo: "/w/acme/activity?range=all" },
			});
			fireEvent.click(enter);

			await screen.findByRole(
				"heading",
				{ level: 2, name: "The feedback card" },
				ROUTE_RENDER_WAIT,
			);
			expect(router.state.location.pathname).toBe("/w/acme/example");
			expect(screen.queryByRole("dialog", { name: "Get started" })).toBeNull();
			screen.getByRole("region", { name: "This is an example, not your work" });
			screen.getByText("Bug fixes arrive without a test that would catch the bug again");
			// The example's card draws no rating, no Disagree and no comment box: nothing in it can write.
			expect(screen.queryByRole("button", { name: /useful/iu })).toBeNull();
			expect(screen.queryByRole("button", { name: "Disagree" })).toBeNull();
			expect(screen.queryByRole("textbox")).toBeNull();

			fireEvent.click(screen.getByRole("link", { name: /^Next: What the review found/u }));
			const found = await screen.findByRole("heading", {
				level: 2,
				name: /^What the review found on #34/u,
			});
			await waitFor(() => expect(document.activeElement).toBe(found));
			screen.getByText("No test covers a discounted total");
			// The problem cites the changed lines, as a figure named by its file.
			screen.getByRole("figure", { name: /total\.ts/u });

			fireEvent.click(screen.getByRole("link", { name: /^Next: The revised work/u }));
			await screen.findByRole("heading", { level: 2, name: /^The revised work/u });
			screen.getByText("A test now checks the discounted total from the bug report");
			screen.getByRole("figure", { name: /total\.test\.ts/u });

			// Browser Back through the example's steps, then out of it, to the member's real page.
			for (const _ of ["revision", "evidence", "card"]) {
				router.history.back();
			}
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/activity"));
			expect(router.state.location.search).toMatchObject({ range: "all" });
			// The real waiting state is unchanged: the first review is still the step to take.
			const again = await openGetStarted("0 of 1");
			const review = within(again).getByText("Your first practice review").closest("li");
			expect(review?.textContent).toMatch(/To do/u);
		} finally {
			server.events.removeListener("request:start", record);
		}
		// Reading the feedback feed delivers it, so it is never read; nothing is written or sent, and
		// no question goes to the AI.
		expect(seen.filter(({ path }) => path.includes("/practices/feedback"))).toStrictEqual([]);
		expect(seen.filter(({ path }) => path.includes("/conversation/turns"))).toStrictEqual([]);
		expect(seen.filter(({ method }) => method !== "GET")).toStrictEqual([]);
	});

	it("names the work in the words of the workspace that the reader moves to", async () => {
		server.use(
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
			const { router } = renderRouteAtWithRouter("/w/acme/example?view=evidence");
			await screen.findByRole(
				"heading",
				{ level: 2, name: /^What the review found on #34/u },
				ROUTE_RENDER_WAIT,
			);
			// The same route stays mounted: only the workspace changes.
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/example",
					params: { workspaceSlug: "lab" },
					search: { view: "evidence" },
				});
			});
			await screen.findByRole(
				"heading",
				{ level: 2, name: /^What the review found on !34/u },
				ROUTE_RENDER_WAIT,
			);
			// And back: the words follow the workspace both ways.
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/example",
					params: { workspaceSlug: "acme" },
					search: { view: "evidence" },
				});
			});
			await screen.findByRole(
				"heading",
				{ level: 2, name: /^What the review found on #34/u },
				ROUTE_RENDER_WAIT,
			);
		} finally {
			server.events.removeListener("request:start", record);
		}
		expect(seen.filter(({ path }) => path.includes("/practices/feedback"))).toStrictEqual([]);
		expect(seen.filter(({ method }) => method !== "GET")).toStrictEqual([]);
	});

	it("leaves the example by its own link for the page it came from", async () => {
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		const { router } = renderRouteAtWithRouter(
			"/w/acme/example?view=evidence&returnTo=%2Fw%2Facme%2Factivity%3Frange%3Dall",
		);
		await screen.findByRole(
			"heading",
			{ level: 2, name: /^What the review found/u },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(screen.getByRole("link", { name: "Leave the example" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/activity"));
		expect(router.state.location.search).toMatchObject({ range: "all" });

		cleanup();
		// An address outside the workspace, or the example itself, leads to the workspace's home.
		renderRouteAtWithRouter("/w/acme/example?returnTo=https%3A%2F%2Fevil.example%2F");
		const leave = await screen.findByRole("link", { name: "Leave the example" }, ROUTE_RENDER_WAIT);
		expect(leave.getAttribute("href")).toBe("/w/acme");
	});
});

/** The overview after a review that recorded a result about the reader and now has this status. */
const afterReview = (status: string) =>
	http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
		HttpResponse.json({
			...OVERVIEW_FIXTURE,
			// The overview leaves out of `activeReview` a review that already recorded a result.
			activeReview: null,
			latestReview: { ...OVERVIEW_FIXTURE.latestReview, status },
			reviewReadiness: READY_REVIEW_READINESS,
		}),
	);

/** The first-review step's text in the open card, and the count on the button. */
async function reviewStep(count: string) {
	const card = await openGetStarted(count);
	const step = within(card).getByText("Your first practice review").closest("li");
	return { card, text: step?.textContent ?? "" };
}

describe("Get started's first review", () => {
	beforeEach(() => server.use(onboardingAnswers({})));

	it("keeps the blocker in the profile and Get started after a stopped review", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
				HttpResponse.json({
					...OVERVIEW_FIXTURE,
					reviewReadiness: { ...READY_REVIEW_READINESS, blocker: "ON_REQUEST_ONLY" },
					latestReview: { ...OVERVIEW_FIXTURE.latestReview, status: "FAILED" },
					finishedWithoutObservations: {
						...OVERVIEW_FIXTURE.latestReview,
						reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
						status: "CANCELLED",
					},
				}),
			),
		);
		await renderProfile();
		await screen.findByText("Reviews here start only on request", undefined, ROUTE_RENDER_WAIT);
		const card = await openGetStarted("0 of 1");
		const text = within(card).getByRole("list", { name: "Set up" }).textContent;
		expect(text).toContain("Reviews here start only on request");
		expect(text).not.toContain("stopped before the first observation");
		expect(text).not.toContain("did not finish");
	});

	it("shows a review in progress beside the link to the latest observation", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
				HttpResponse.json({
					...OVERVIEW_FIXTURE,
					activeReview: {
						...OVERVIEW_FIXTURE.latestReview,
						reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
						status: "RUNNING",
					},
				}),
			),
		);
		await renderProfile();
		await openReviewsChip();
		screen.getByText("Review running");
		expect(screen.queryByRole("link", { name: /Review running/u })).toBeNull();
	});

	it("keeps a failed first attempt visible without counting an observation", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
				HttpResponse.json({
					...OVERVIEW_FIXTURE,
					reviewReadiness: READY_REVIEW_READINESS,
					latestReview: null,
					activeReview: null,
					finishedWithoutObservations: { ...OVERVIEW_FIXTURE.latestReview, status: "FAILED" },
				}),
			),
		);
		await renderProfile();
		await screen.findByText("Review failed", undefined, ROUTE_RENDER_WAIT);
		screen.getByText("Your review stopped before the first observation");
		expect(screen.queryByText("No review recorded yet")).toBeNull();
		expect(screen.queryByRole("link", { name: /Review failed/u })).toBeNull();
		const { text } = await reviewStep("0 of 1");
		expect(text).toContain("To do");
		expect(text).toContain("Your review stopped before the first observation");
		expect(text).not.toContain("has reviewed your work");
	});

	it.each([
		{ status: "FAILED", label: "To do", says: /Your latest review did not finish/u },
		{ status: "CANCELLED", label: "To do", says: /Your latest review did not finish/u },
		{
			status: "RUNNING",
			label: "In progress",
			says: /Its result appears on your Practice profile/u,
		},
		{
			status: "QUEUED",
			label: "In progress",
			says: /Its result appears on your Practice profile/u,
		},
	])(
		"never says that Hephaestus reviewed the work after a $status review, and keeps the step open",
		async ({ status, label, says }) => {
			server.use(afterReview(status));
			await renderProfile();
			const { card, text } = await reviewStep("0 of 1");
			expect(text).toMatch(label);
			expect(text).toMatch(says);
			expect(card.textContent).not.toMatch(/has reviewed your work/u);
		},
	);

	it("says that a partial review covers only the work it reached", async () => {
		server.use(afterReview("PARTIAL"));
		// Every step is done, so the sidebar button leaves; the Get started page still shows the step.
		renderRouteAtWithRouter("/w/acme/onboarding#get-started");
		const section = await screen.findByRole("region", { name: "Get started" }, ROUTE_RENDER_WAIT);
		const step = within(section).getByText("Your first practice review").closest("li");
		expect(step?.textContent).toMatch(/Done/u);
		expect(step?.textContent).toMatch(/the part of your work that it reached/u);
		expect(section.textContent).not.toMatch(/has reviewed your work/u);
	});

	it("says that Hephaestus reviewed the work only after a complete review", async () => {
		server.use(afterReview("COMPLETE"));
		renderRouteAtWithRouter("/w/acme/onboarding#get-started");
		const section = await screen.findByRole("region", { name: "Get started" }, ROUTE_RENDER_WAIT);
		const step = within(section).getByText("Your first practice review").closest("li");
		expect(step?.textContent).toMatch(/Done/u);
		expect(step?.textContent).toMatch(/Hephaestus has reviewed your work\./u);
	});
});

/** The workspace list with acme's source-control provider, or none without a connection. */
const acmeWithProvider = (providerType: "GITHUB" | undefined) =>
	http.get("*/workspaces", () =>
		HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true, providerType })]),
	);

describe("Get started by role", () => {
	beforeEach(() => server.use(onboardingAnswers({})));

	it("gives the admin of a new workspace the setup step, from their own membership, and Continue leads to the setup summary", async () => {
		server.use(
			dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "NO_PRACTICE" }),
			ownMembership("ADMIN"),
		);
		await renderProfile();
		const card = await openGetStarted("0 of 1");
		const next = within(card).getByRole("link", { name: "Continue: Your first practice review" });
		expect(new URL(String(next.getAttribute("href")), "https://app.invalid").pathname).toBe(
			"/w/acme/admin/settings",
		);
	});

	it("offers workspace setup to an admin when no provider is connected", async () => {
		server.use(
			dayOneOverview(READY_REVIEW_READINESS),
			onboardingAnswers({ workspaceSetupOpen: true }),
			ownMembership("ADMIN"),
			acmeWithProvider(undefined),
		);
		await renderProfile();
		const card = await openGetStarted("0 of 2");
		const step = within(within(card).getByRole("list", { name: "Set up" }))
			.getByText("Set up the workspace")
			.closest("li");
		expect(step?.textContent).toMatch(/To do/u);
		expect(step?.textContent).toMatch(/Connect GitHub or GitLab/u);
		const next = within(card).getByRole("link", { name: "Continue: Set up the workspace" });
		expect(new URL(String(next.getAttribute("href")), "https://app.invalid").pathname).toBe(
			"/w/acme/admin/settings",
		);
	});

	it("guides an admin with source control to add or include a repository", async () => {
		server.use(
			dayOneOverview(READY_REVIEW_READINESS),
			onboardingAnswers({ workspaceSetupOpen: true }),
			ownMembership("ADMIN"),
			acmeWithProvider("GITHUB"),
		);
		await renderProfile();
		const card = await openGetStarted("0 of 2");
		const step = within(within(card).getByRole("list", { name: "Set up" }))
			.getByText("Set up the workspace")
			.closest("li");
		expect(step?.textContent).toMatch(/Add a repository, or include one in Review scope/u);
	});

	it("hides workspace setup for a member", async () => {
		// The server sends the fact only to an admin; a member's read has no such key.
		server.use(dayOneOverview(READY_REVIEW_READINESS), ownMembership("MEMBER"));
		await renderProfile();
		const card = await openGetStarted("0 of 1");
		expect(within(card).queryByText("Set up the workspace")).toBeNull();
	});

	it("hides workspace setup after an admin has scoped a repository", async () => {
		server.use(
			dayOneOverview(READY_REVIEW_READINESS),
			onboardingAnswers({ workspaceSetupOpen: false }),
			ownMembership("ADMIN"),
		);
		await renderProfile();
		const card = await openGetStarted("0 of 1");
		expect(within(card).queryByText("Set up the workspace")).toBeNull();
	});

	it("gives an admin the step to reconnect a required integration that does not work, and a member no row", async () => {
		const slack = {
			...GITLAB_LINK,
			connectionId: 8,
			displayName: "Slack",
			providerType: "SLACK",
			available: false,
		};
		server.use(
			dayOneOverview(READY_REVIEW_READINESS),
			onboardingAnswers({ links: [slack] }),
			ownMembership("ADMIN"),
		);
		await renderProfile();
		const card = await openGetStarted("0 of 2");
		const next = within(card).getByRole("link", { name: "Continue: Reconnect Slack" });
		expect(new URL(String(next.getAttribute("href")), "https://app.invalid").pathname).toBe(
			"/w/acme/admin/integrations/slack",
		);

		cleanup();
		server.use(ownMembership("MEMBER"));
		await renderProfile();
		const member = await openGetStarted("0 of 1");
		expect(within(member).queryByText("Reconnect Slack")).toBeNull();
	});
});

describe("a profile without feedback", () => {
	it("says what starts a first review, from the server's events", async () => {
		server.use(dayOneOverview(READY_REVIEW_READINESS));
		await renderProfile();
		await screen.findByText("No review recorded for your work yet", undefined, ROUTE_RENDER_WAIT);
		screen.getByText(/ready for review$/u);
	});

	it("names why no review runs and opens the AI choice, returning to the profile", async () => {
		server.use(dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "NO_AI" }));
		await renderProfile();
		const link = await screen.findByRole(
			"link",
			{ name: "Change your AI choice" },
			ROUTE_RENDER_WAIT,
		);
		const href = new URL(String(link.getAttribute("href")), "https://app.invalid");
		expect(href.pathname).toBe("/w/acme/onboarding");
		expect(href.searchParams.get("returnTo")).toBe("/w/acme/practice-profile");
		expect(screen.queryByText("No review recorded for your work yet")).toBeNull();
	});

	it("shows a workspace admin the way to the setup summary, from their own membership", async () => {
		server.use(
			dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "REVIEWS_OFF" }),
			ownMembership("ADMIN"),
		);
		await renderProfile();
		const link = await screen.findByRole("link", { name: "setup summary" }, ROUTE_RENDER_WAIT);
		expect(link.getAttribute("href")).toBe("/w/acme/admin/settings");
		expect(screen.queryByText(/Ask a workspace admin/u)).toBeNull();
	});

	// An admin read on a member page asks an admin without a recent confirmation for a passkey step-up.
	it("asks nothing for a workspace admin that it does not ask for a member", async () => {
		const memberPaths = await pathsOfBlockedProfile("MEMBER");
		cleanup();
		const adminPaths = await pathsOfBlockedProfile("ADMIN");
		screen.getByRole("link", { name: "setup summary" });

		expect([...adminPaths].filter((path) => !memberPaths.has(path))).toStrictEqual([]);
	});

	it("sends a workspace admin whose work is outside the scope to the review scope", async () => {
		server.use(
			dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "OUTSIDE_REVIEW_SCOPE" }),
			ownMembership("ADMIN"),
		);
		await renderProfile();
		const link = await screen.findByRole("link", { name: "review scope" }, ROUTE_RENDER_WAIT);
		expect(link.getAttribute("href")).toBe(
			"/w/acme/admin/practices/review?section=automated-review",
		);
	});

	it("offers a member no admin page for a reason only an admin can change", async () => {
		server.use(dayOneOverview({ ...READY_REVIEW_READINESS, blocker: "REVIEWS_OFF" }));
		await renderProfile();
		await screen.findByText("Practice reviews are off here", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: "setup summary" })).toBeNull();
		screen.getByText(/Ask a workspace admin if you expected them\./u);
	});
});

/** Waits as long as the behavior under test lasts: a settled command is read no more. */
/* oxlint-disable promise/avoid-new, no-restricted-globals -- The elapsed time is the behavior: nothing arrives in it. */
const elapsed = async (ms: number) =>
	new Promise<void>((resolve) => {
		setTimeout(resolve, ms);
	});
/* oxlint-enable promise/avoid-new, no-restricted-globals */

const problem = (status: number, code: string) =>
	HttpResponse.json(
		{ type: "about:blank", title: "Conflict", status, label: { code, text: "Not now" } },
		{ status, headers: { "Content-Type": "application/problem+json" } },
	);

/** A command of the card's own confirmation, as the server returns it. */
const commandOf = (body: Record<string, unknown>, rest: Record<string, unknown>) => ({
	operationId: body.operationId,
	command: body.command,
	confirmedAt: "2026-12-01T12:00:00Z",
	...rest,
});

/** The page's summary of a card read: its state and a staged copy's deadline, or none for a 404. */
function summaryOf(read: unknown) {
	if (!isRecord(read)) {
		return null;
	}
	return {
		state: String(read.copyState),
		deadline: typeof read.deadlineAt === "string" ? read.deadlineAt : null,
	};
}

/** A card of the page, and the control that opens its copy on the work. */
async function copyCard(headline = feedback.headline) {
	const article = await screen.findByRole("article", { name: headline }, ROUTE_RENDER_WAIT);
	const toggle = within(article).getByRole("button", { name: "Copy on the work" });
	return { article, toggle };
}

/** The card's section, which the reader opens first if it is closed. */
async function copySection(headline = feedback.headline) {
	const { article, toggle } = await copyCard(headline);
	if (toggle.getAttribute("aria-expanded") !== "true") {
		await userEvent.click(toggle);
	}
	return within(await within(article).findByRole("region", { name: "Copy on the work" }));
}

const card = (id: string, headline: string): PracticePageFeedback => ({
	...feedback,
	id,
	headline,
});

/** Previews a command and confirms it in its dialog. */
async function confirm(section: Awaited<ReturnType<typeof copySection>>, label: string) {
	await userEvent.click(await section.findByRole("button", { name: label }));
	const dialog = await screen.findByRole("alertdialog");
	await userEvent.click(within(dialog).getByRole("button", { name: label }));
}

/**
 * The copy of a feedback card on the work, with its commands. The route owns the wire: which reads a
 * card makes, what a confirmation sends, and how a command is read until it settles.
 */
describe("the copy on the work of a feedback card", () => {
	const REVISION = "rev-1";
	const WORK = { id: "pr-42", kind: "PULL_REQUEST", label: "#42" };
	const WORDS = { summary: "The tests cover the new refund path.", notes: [] };

	/** The card as the server writes it, in each state a command starts from. */
	const posted = {
		copyState: "POSTED",
		revision: REVISION,
		allowedCommands: ["WITHDRAW"],
		item: WORK,
		postedAt: "2026-12-01T10:00:00Z",
		copies: [{ id: "c-1", kind: "REVIEW", postedAt: "2026-12-01T10:00:00Z" }],
		problems: [],
	};
	const deadlinePassed = {
		copyState: "DEADLINE_PASSED",
		revision: REVISION,
		allowedCommands: ["POST_EXACT", "REQUEST_NEW_COPY"],
		item: WORK,
		words: WORDS,
	};
	const withdrawn = {
		copyState: "WITHDRAWN",
		revision: "rev-2",
		allowedCommands: ["POST_EXACT"],
		item: WORK,
		words: WORDS,
		withdrawnAt: "2026-12-01T11:00:00Z",
		withdrawnBy: "PERSON",
	};
	const stagedCopy = {
		copyState: "STAGED",
		revision: REVISION,
		allowedCommands: [],
		item: WORK,
		deadlineAt: "2026-09-10T14:00:00Z",
		words: WORDS,
		problems: [],
	};
	const OPERATION_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/u;

	const FIRST = "00000000-0000-4000-8000-000000000401";
	const SECOND = "00000000-0000-4000-8000-000000000402";

	interface CardWire {
		/** What each card read returns now, by feedback id; a missing id is the uniform 404. */
		cards: Map<string, unknown>;
		/** A summary that the page states instead of its card's, by feedback id. */
		summaries: Map<string, PracticePageCard["copy"]>;
		/** How often the page was read. */
		pageReads: number;
		/** The bodies of every confirmation. */
		posts: { feedbackId: string; body: Record<string, unknown> }[];
		/** The ids of every card read. */
		cardReads: string[];
		/** The operation ids of every command read. */
		commandReads: string[];
		/**
		 * What each command read returns, as the fields after the command's own: the last answer repeats.
		 * A command that no answer names is unknown, the uniform 404.
		 */
		commandAnswers: Record<string, unknown>[];
		/** Runs after the nth command read, to move the card as the server would. */
		afterCommandRead: Record<number, () => void>;
		/** While set, every card read waits for it. */
		cardGate?: Promise<void>;
		/** What a confirmation returns. */
		confirmation: (body: Record<string, unknown>) => Response | Promise<Response>;
		/** The command that every command read names. */
		command: string;
	}

	/** Serves the page's cards, their card reads and the command endpoints. */
	function serveCards(feedbackCards: PracticePageCard[], initial: Record<string, unknown>) {
		const wire: CardWire = {
			cards: new Map(Object.entries(initial)),
			summaries: new Map(),
			pageReads: 0,
			posts: [],
			cardReads: [],
			commandReads: [],
			commandAnswers: [],
			confirmation: () => new Response(null, { status: 500 }),
			command: "WITHDRAW",
			afterCommandRead: {},
		};
		server.use(
			// As the server does, the page states of each card what its card read returns.
			http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () => {
				wire.pageReads += 1;
				return HttpResponse.json(
					feedbackCards.map((item) => ({
						...item,
						copy: wire.summaries.get(item.id) ?? summaryOf(wire.cards.get(item.id)),
					})),
				);
			}),
			http.get(
				"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card",
				async ({ params }) => {
					const feedbackId = String(params.feedbackId);
					wire.cardReads.push(feedbackId);
					await wire.cardGate;
					const read = wire.cards.get(feedbackId);
					return read === undefined ? notFound() : HttpResponse.json(read);
				},
			),
			http.post(
				"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card/commands",
				async ({ params, request }) => {
					const sent = await request.json();
					const body = isRecord(sent) ? sent : {};
					wire.posts.push({ feedbackId: String(params.feedbackId), body });
					return wire.confirmation(body);
				},
			),
			http.get(
				"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card/commands/:operationId",
				({ params }) => {
					wire.commandReads.push(String(params.operationId));
					const reads = wire.commandReads.length;
					const answer = wire.commandAnswers[Math.min(reads, wire.commandAnswers.length) - 1];
					wire.afterCommandRead[reads]?.();
					return answer === undefined
						? notFound()
						: HttpResponse.json(
								commandOf({ operationId: params.operationId, command: wire.command }, answer),
							);
				},
			),
		);
		return wire;
	}

	const settledAt = "2026-12-01T12:00:05Z";

	it.each([
		["WITHDRAW", "Withdraw", posted],
		["POST_EXACT", "Post these exact words", deadlinePassed],
		["REQUEST_NEW_COPY", "Request a new copy", deadlinePassed],
	] as const)(
		"sends %s once, with the revision the preview showed",
		async (command, label, from) => {
			const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: from });
			wire.command = command;
			wire.confirmation = (body) =>
				HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
			wire.commandAnswers = [{ state: "DONE", settledAt }];
			renderRouteAtWithRouter(PAGE);

			await confirm(await copySection(), label);

			await waitFor(() => expect(wire.posts).toHaveLength(1), SETTLE_WAIT);
			expect(wire.posts.map(({ feedbackId }) => feedbackId)).toStrictEqual([FIRST]);
			const [sent] = wire.posts.map(({ body }) => body);
			expect(String(sent?.operationId)).toMatch(OPERATION_ID);
			// Only these three: a command on the whole copy names no problem.
			expect(sent).not.toHaveProperty("problemId");
			expect(sent).toMatchObject({ revision: REVISION, command });
			// Settled at its first read, the command is read no more, and the card is read again.
			await waitFor(() => expect(wire.commandReads).toHaveLength(1), SETTLE_WAIT);
			expect(wire.commandReads[0]).toBe(wire.posts[0]?.body.operationId);
			await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(1), SETTLE_WAIT);
		},
	);

	it("shows what the card read says while a command runs, and reads the card until it settles", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = (body) => {
			wire.cards.set(FIRST, {
				...posted,
				revision: "rev-2",
				allowedCommands: [],
				pendingCommand: commandOf(body, { state: "PENDING" }),
			});
			return HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		};
		wire.commandAnswers = [{ state: "DONE", settledAt }];
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();

		await confirm(section, "Withdraw");

		// What the card read says: a command runs, and nothing else is offered meanwhile.
		await section.findByText("Taking the copy off the work…", undefined, SETTLE_WAIT);
		expect(section.queryByRole("button", { name: "Withdraw" })).toBeNull();
		// The card is read again while it lists the command, and the command itself is not read.
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(2), { timeout: 15_000 });
		expect(wire.commandReads).toHaveLength(0);
		// It settles, and the card moves with it.
		wire.cards.set(FIRST, withdrawn);
		await section.findByText("You took the copy off the work.", undefined, { timeout: 15_000 });
		await waitFor(() => expect(wire.commandReads).toHaveLength(1), SETTLE_WAIT);
		// It settled: nothing is read again, and nothing was sent again.
		const reads = wire.cardReads.length;
		await elapsed(2500);
		expect(wire.cardReads).toHaveLength(reads);
		expect(wire.commandReads).toHaveLength(1);
		expect(wire.posts).toHaveLength(1);
	});

	it("resumes the command that the card says is open, and sends nothing", async () => {
		const operationId = "00000000-0000-4000-8000-0000000000aa";
		const wire = serveCards([card(FIRST, feedback.headline)], {
			[FIRST]: {
				...posted,
				allowedCommands: [],
				pendingCommand: commandOf({ operationId, command: "WITHDRAW" }, { state: "PENDING" }),
			},
		});
		renderRouteAtWithRouter(PAGE);

		const section = await copySection();

		await section.findByText("Taking the copy off the work…", undefined, SETTLE_WAIT);
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(1), { timeout: 15_000 });
		expect(wire.posts).toHaveLength(0);
		// It settles in another tab: the card shows it, and this one never sent the command.
		wire.cards.set(FIRST, withdrawn);
		await section.findByText("You took the copy off the work.", undefined, { timeout: 15_000 });
		expect(wire.posts).toHaveLength(0);
		expect(wire.commandReads).toHaveLength(0);
	});

	it("says the copy cannot change now, and reads the card again", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = () => problem(409, "card-command.rejected.not-allowed-now");
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();
		await waitFor(() => expect(wire.cardReads).toHaveLength(1), SETTLE_WAIT);

		await confirm(section, "Withdraw");

		await section.findByText(
			"This is not possible now. The card shows what you can do.",
			undefined,
			SETTLE_WAIT,
		);
		// The card is read again, which is the fresh preview. No command is read: none started.
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(1), SETTLE_WAIT);
		expect(wire.commandReads).toStrictEqual([]);
		expect(wire.posts).toHaveLength(1);
	});

	it("says a command is not available yet", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: deadlinePassed });
		wire.confirmation = () => problem(409, "card-command.rejected.not-yet-available");
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();

		await confirm(section, "Request a new copy");

		await section.findByText("This is not available yet.", undefined, SETTLE_WAIT);
		expect(wire.posts).toHaveLength(1);
		expect(wire.commandReads).toStrictEqual([]);
	});

	it("says only that it could not confirm, for a refusal this build has no words for", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = () => problem(409, "card-command.rejected.something-new");
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();

		await confirm(section, "Withdraw");

		await section.findByText("We could not confirm this. Try again.", undefined, SETTLE_WAIT);
	});

	it("names why a command that settled refused did not change the copy", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = (body) =>
			HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		wire.commandAnswers = [{ state: "REFUSED", reason: "attempt-limit", settledAt }];
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();

		await confirm(section, "Withdraw");

		await section.findByText("Hephaestus stopped after too many attempts.", undefined, SETTLE_WAIT);
	});

	/**
	 * A confirmed post that waits. The next command read answers that it was refused because the work
	 * moved on, which leaves the card with no copy.
	 */
	async function postThatWillBeRefused() {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: deadlinePassed });
		wire.command = "POST_EXACT";
		wire.confirmation = (body) =>
			HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		wire.commandAnswers = [
			{ state: "PENDING" },
			{ state: "REFUSED", reason: "work-moved-on", settledAt },
		];
		wire.afterCommandRead = {
			2: () => {
				wire.cards.set(FIRST, {
					copyState: "NONE",
					revision: "rev-2",
					allowedCommands: [],
					item: WORK,
				});
			},
		};
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		await confirm(await copySection(), "Post these exact words");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), SETTLE_WAIT);
		await waitFor(() => expect(wire.commandReads).toHaveLength(1), SETTLE_WAIT);
		const { pageReads } = wire;
		return {
			/** The page has read again, and says that the card has no copy. */
			pageReadAgain: async () => {
				await waitFor(() => expect(wire.pageReads).toBeGreaterThan(pageReads), {
					timeout: 15_000,
				});
				await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
			},
		};
	}
	const WORK_MOVED_ON = "The work was merged, closed or updated first, so nothing was posted.";

	it("keeps why a post was refused on the open copy when the refusal leaves no copy", async () => {
		const { pageReadAgain } = await postThatWillBeRefused();

		await pageReadAgain();

		const { toggle } = await copyCard();
		expect(toggle.getAttribute("aria-expanded")).toBe("true");
		const section = await copySection();
		await section.findByText(WORK_MOVED_ON, undefined, SETTLE_WAIT);
	});

	it("says why a post was refused when the reader opens the copy again after the refusal", async () => {
		const { pageReadAgain } = await postThatWillBeRefused();
		const { toggle } = await copyCard();
		await userEvent.click(toggle);

		await pageReadAgain();

		expect(toggle.getAttribute("aria-expanded")).toBe("false");
		const section = await copySection();
		await section.findByText(WORK_MOVED_ON, undefined, SETTLE_WAIT);
	});

	it("says only that there is no copy to show when an admin took an opened copy off the work", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		const section = await copySection();
		await section.findByText("The copy is on the work.", undefined, SETTLE_WAIT);

		// The server keeps the admin's decision from the person: the card reads as having no copy.
		wire.cards.set(FIRST, {
			copyState: "NONE",
			revision: "rev-2",
			allowedCommands: [],
			item: WORK,
		});
		await queryClient.invalidateQueries();

		await section.findByText("There is no copy on the work to show.", undefined, SETTLE_WAIT);
		const { article, toggle } = await copyCard();
		await userEvent.click(toggle);
		await within(article).findByText(
			"There is no copy on the work to show.",
			undefined,
			SETTLE_WAIT,
		);
		expect(within(article).queryByText(/admin|review put/iu)).toBeNull();
	});

	it.each(["SOMETHING_NEW", "APPROVAL_REQUIRED"])(
		"shows the generic state for the copy state %s, and offers no command",
		async (copyState) => {
			serveCards([card(FIRST, feedback.headline)], {
				[FIRST]: { copyState, revision: REVISION, allowedCommands: [], item: WORK },
			});
			renderRouteAtWithRouter(PAGE);

			const section = await copySection();

			await section.findByText(
				"The copy on the work has a state that this page cannot show.",
				undefined,
				SETTLE_WAIT,
			);
			expect(section.queryByRole("button")).toBeNull();
			expect(screen.queryByText(/approv/iu)).toBeNull();
		},
	);

	it("keeps reading the card while it lists a command in a state this build does not know, then stops", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = (body) => {
			wire.cards.set(FIRST, {
				...posted,
				allowedCommands: [],
				pendingCommand: commandOf(body, { state: "CANCELLED" }),
			});
			return HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		};
		wire.commandAnswers = [{ state: "CANCELLED", settledAt }];
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();

		await confirm(section, "Withdraw");

		// The card lists the command, so it is not an end. A state that nothing here knows says only that a
		// change runs, whatever command the card names.
		await section.findByText("A change to the copy is running…", undefined, SETTLE_WAIT);
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(2), { timeout: 15_000 });
		expect(section.queryByText("Taking the copy off the work…")).toBeNull();
		// The card stops listing it: nothing is left to wait for.
		wire.cards.set(FIRST, withdrawn);
		await section.findByText("You took the copy off the work.", undefined, { timeout: 15_000 });
		await waitFor(() => expect(wire.commandReads).toHaveLength(1), SETTLE_WAIT);
		const reads = wire.cardReads.length;
		await elapsed(2500);
		expect(wire.cardReads).toHaveLength(reads);
		// No refusal is claimed for a state that nothing says is one.
		expect(screen.queryByText(/did not work|could not confirm|stopped/iu)).toBeNull();
	});

	it("says there is no copy to show for a card the reader has no copy for", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], {});
		// The page read saw a copy that the card read no longer knows.
		wire.summaries.set(FIRST, { state: "POSTED", deadline: null });
		renderRouteAtWithRouter(PAGE);
		const { article, toggle } = await copyCard();

		await userEvent.click(toggle);

		await within(article).findByText(
			"There is no copy on the work to show.",
			undefined,
			SETTLE_WAIT,
		);
		expect(wire.cardReads).toStrictEqual([FIRST]);
		expect(within(article).queryByRole("region", { name: "Copy on the work" })).toBeNull();
	});

	it("says the state of each copy on a cold load and reads no card", async () => {
		const wire = serveCards(
			[
				card(FIRST, "Pull requests bundle a fix with a refactor"),
				card(SECOND, "Tests miss the empty case"),
			],
			{ [FIRST]: stagedCopy, [SECOND]: posted },
		);
		const { queryClient } = renderRouteAtWithRouter(PAGE);

		const staged = await copyCard("Pull requests bundle a fix with a refactor");
		const onTheWork = await copyCard("Tests miss the empty case");
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);

		expect(staged.toggle.getAttribute("aria-expanded")).toBe("false");
		within(staged.article).getByText(/If posting has not started by .+, the copy is not posted\./u);
		within(onTheWork.article).getByText("The copy is on the work.");
		expect(wire.cardReads).toStrictEqual([]);
	});

	it("opens a staged copy that has a deadline and reads the page no second time", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: stagedCopy });
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		await copyCard();
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		const { pageReads } = wire;

		const section = await copySection();

		await section.findByText(WORDS.summary, undefined, SETTLE_WAIT);
		section.getByText(/If posting has not started by .+, the copy is not posted\./u);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		expect(wire.cardReads).toStrictEqual([FIRST]);
		expect(wire.pageReads).toBe(pageReads);
	});

	it("updates the closed line when a command settles after the reader closed the copy", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = (body) => {
			wire.cards.set(FIRST, {
				...posted,
				allowedCommands: [],
				pendingCommand: commandOf(body, { state: "PENDING" }),
			});
			return HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		};
		wire.commandAnswers = [{ state: "PENDING" }, { state: "DONE", settledAt }];
		// The copy is off the work when the command says that it is done.
		wire.afterCommandRead = {
			2: () => {
				wire.cards.set(FIRST, withdrawn);
			},
		};
		renderRouteAtWithRouter(PAGE);
		await confirm(await copySection(), "Withdraw");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), SETTLE_WAIT);
		const { article, toggle } = await copyCard();

		await userEvent.click(toggle);
		const cardReads = wire.cardReads.length;

		await within(article).findByText("You took the copy off the work.", undefined, {
			timeout: 15_000,
		});
		expect(toggle.getAttribute("aria-expanded")).toBe("false");
		expect(wire.cardReads).toHaveLength(cardReads);
	});

	it.each([
		{ summary: "is null", reads: {} },
		{
			summary: "says that the review put none",
			reads: {
				[FIRST]: { copyState: "NONE", revision: REVISION, allowedCommands: [], item: WORK },
			},
		},
	])("shows nothing about a copy on a card whose summary $summary", async ({ reads }) => {
		const wire = serveCards([card(FIRST, feedback.headline)], reads);
		renderRouteAtWithRouter(PAGE);

		const article = await screen.findByRole(
			"article",
			{ name: feedback.headline },
			ROUTE_RENDER_WAIT,
		);

		expect(within(article).queryByRole("button", { name: "Copy on the work" })).toBeNull();
		expect(within(article).queryByText(/copy/iu)).toBeNull();
		expect(wire.cardReads).toStrictEqual([]);
	});

	it("reads no card on a cold load, and only the card that the reader opens", async () => {
		const wire = serveCards(
			[
				card(FIRST, "Pull requests bundle a fix with a refactor"),
				card(SECOND, "Tests miss the empty case"),
			],
			{ [FIRST]: posted, [SECOND]: posted },
		);
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		const bundled = await copyCard("Pull requests bundle a fix with a refactor");
		await copyCard("Tests miss the empty case");
		// Every read that the page's own content asks for has come back.
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		expect(wire.cardReads).toStrictEqual([]);

		await userEvent.click(bundled.toggle);

		const section = await copySection("Pull requests bundle a fix with a refactor");
		await section.findByText("The copy is on the work.", undefined, SETTLE_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), SETTLE_WAIT);
		expect(wire.cardReads).toStrictEqual([FIRST]);

		// Closed and opened again, it shows the copy as it is now.
		await userEvent.click(bundled.toggle);
		await waitFor(() =>
			expect(
				within(bundled.article).queryByRole("region", { name: "Copy on the work" }),
			).toBeNull(),
		);
		wire.cards.set(FIRST, withdrawn);
		await userEvent.click(bundled.toggle);

		const again = await copySection("Pull requests bundle a fix with a refactor");
		await again.findByText("You took the copy off the work.", undefined, SETTLE_WAIT);
		expect(wire.cardReads).toStrictEqual([FIRST, FIRST]);

		// Closed, the card says what that read found, not what the page said on load.
		await userEvent.click(bundled.toggle);
		await within(bundled.article).findByText(
			"You took the copy off the work.",
			undefined,
			SETTLE_WAIT,
		);
		expect(within(bundled.article).queryByText("The copy is on the work.")).toBeNull();
	});

	it("updates the two cards of one review together after a command on one", async () => {
		const wire = serveCards(
			[
				card(FIRST, "Pull requests bundle a fix with a refactor"),
				card(SECOND, "Tests miss the empty case"),
			],
			{ [FIRST]: posted, [SECOND]: posted },
		);
		wire.confirmation = (body) => {
			// One copy on the work: both cards read the same state, a command running.
			const running = {
				...posted,
				allowedCommands: [],
				pendingCommand: commandOf(body, { state: "PENDING" }),
			};
			wire.cards.set(FIRST, running);
			wire.cards.set(SECOND, running);
			return HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		};
		wire.commandAnswers = [{ state: "DONE", settledAt }];
		renderRouteAtWithRouter(PAGE);
		const onFirst = await copySection("Pull requests bundle a fix with a refactor");
		const onSecond = await copySection("Tests miss the empty case");
		await onSecond.findByRole("button", { name: "Withdraw" }, SETTLE_WAIT);

		await confirm(onFirst, "Withdraw");

		await onSecond.findByText("Taking the copy off the work…", undefined, SETTLE_WAIT);
		// The copy moves as the command settles.
		wire.cards.set(FIRST, withdrawn);
		wire.cards.set(SECOND, withdrawn);
		await onFirst.findByText("You took the copy off the work.", undefined, { timeout: 15_000 });
		await onSecond.findByText("You took the copy off the work.", undefined, { timeout: 15_000 });
		// One confirmation, from the first card; the second only read its card again.
		expect(wire.posts.map(({ feedbackId }) => feedbackId)).toStrictEqual([FIRST]);
		expect(wire.cardReads.filter((id) => id === SECOND).length).toBeGreaterThan(1);
	});

	it("refuses a command that the second card of one copy sends from a read before the first", async () => {
		const wire = serveCards(
			[
				card(FIRST, "Pull requests bundle a fix with a refactor"),
				card(SECOND, "Tests miss the empty case"),
			],
			{ [FIRST]: posted, [SECOND]: posted },
		);
		const answer = deferred();
		// The first confirmation waits.
		wire.confirmation = async (body) => {
			await answer.promise;
			return HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		};
		renderRouteAtWithRouter(PAGE);
		const onFirst = await copySection("Pull requests bundle a fix with a refactor");
		const onSecond = await copySection("Tests miss the empty case");
		await onSecond.findByRole("button", { name: "Withdraw" }, SETTLE_WAIT);
		await confirm(onFirst, "Withdraw");
		await waitFor(() => expect(wire.posts).toHaveLength(1), SETTLE_WAIT);
		// The copy has moved on: the server refuses the revision that the second card still showed.
		wire.confirmation = () => problem(409, "card-command.rejected.stale-revision");

		await confirm(onSecond, "Withdraw");

		// Each card sent its own command, and the server refused the second. The card says so, and says
		// to look again: it makes no claim about the first command.
		await onSecond.findByText(
			"The copy changed while you looked at it. Check it again, then confirm.",
			undefined,
			SETTLE_WAIT,
		);
		expect(wire.posts.map(({ feedbackId }) => feedbackId)).toStrictEqual([FIRST, SECOND]);
		answer.resolve();
	});

	it("follows a command that another tab starts after this card's own command settled", async () => {
		const operationB = "00000000-0000-4000-8000-0000000000bb";
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = (body) =>
			HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		wire.commandAnswers = [{ state: "DONE", settledAt }];
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		const section = await copySection();
		wire.cards.set(FIRST, withdrawn);
		await confirm(section, "Withdraw");
		await section.findByText("You took the copy off the work.", undefined, SETTLE_WAIT);
		await waitFor(() => expect(wire.commandReads).toHaveLength(1), SETTLE_WAIT);
		const [operationA] = wire.commandReads;

		// Another tab confirms a command, and this card reads the copy again while it runs.
		wire.cards.set(FIRST, {
			...withdrawn,
			allowedCommands: [],
			pendingCommand: commandOf(
				{ operationId: operationB, command: "POST_EXACT" },
				{ state: "PENDING" },
			),
		});
		await queryClient.invalidateQueries({
			queryKey: getFeedbackCardQueryKey({ path: { workspaceSlug: "acme", feedbackId: FIRST } }),
		});

		await section.findByText("Posting these words…", undefined, SETTLE_WAIT);
		// It settles, which moves the card, and this tab sent nothing and read nothing of it.
		wire.cards.set(FIRST, posted);
		await section.findByText("The copy is on the work.", undefined, { timeout: 15_000 });
		expect(wire.commandReads).toStrictEqual([operationA]);
		expect(wire.posts).toHaveLength(1);
	});

	it("drops a refusal that a newer card read contradicts", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = (body) =>
			HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		wire.commandAnswers = [{ state: "REFUSED", reason: "attempt-limit", settledAt }];
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		const section = await copySection();
		await confirm(section, "Withdraw");
		await section.findByText("Hephaestus stopped after too many attempts.", undefined, SETTLE_WAIT);

		// Another tab changes the copy, and the next card read says so.
		wire.cards.set(FIRST, withdrawn);
		await queryClient.invalidateQueries({
			queryKey: getFeedbackCardQueryKey({ path: { workspaceSlug: "acme", feedbackId: FIRST } }),
		});

		await section.findByText("You took the copy off the work.", undefined, SETTLE_WAIT);
		expect(section.queryByText("Hephaestus stopped after too many attempts.")).toBeNull();
	});

	it("hides the copy when a command's own read is the uniform 404, until a card read returns", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = (body) =>
			HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		// No answer: the command read is the uniform 404.
		wire.commandAnswers = [];
		const gate = deferred();
		// The card read that follows the 404 is held.
		wire.afterCommandRead[1] = () => {
			wire.cardGate = gate.promise;
		};
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();

		await confirm(section, "Withdraw");

		await waitFor(() => expect(wire.commandReads).toHaveLength(1), SETTLE_WAIT);
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(2), SETTLE_WAIT);
		// The card is read from nothing, and nothing of the copy is drawn until a read returns.
		await waitFor(
			() => expect(screen.queryByRole("region", { name: "Copy on the work" })).toBeNull(),
			SETTLE_WAIT,
		);
		// The card read returns, and brings the copy back.
		gate.resolve();
		await section.findByText("The copy is on the work.", undefined, SETTLE_WAIT);
	});

	it("hides the copy when a confirmation is answered with the uniform 404, and names no refusal", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		wire.confirmation = () => notFound();
		const section = await (async () => {
			renderRouteAtWithRouter(PAGE);
			return copySection();
		})();
		const gate = deferred();
		wire.cardGate = gate.promise;

		await confirm(section, "Withdraw");

		await waitFor(() => expect(wire.posts).toHaveLength(1), SETTLE_WAIT);
		await waitFor(
			() => expect(screen.queryByRole("region", { name: "Copy on the work" })).toBeNull(),
			SETTLE_WAIT,
		);
		gate.resolve();
		const again = await copySection();
		await again.findByText("The copy is on the work.", undefined, SETTLE_WAIT);
		expect(again.queryByText("We could not confirm this. Try again.")).toBeNull();
	});

	it("offers no command while a confirmation is on its way, and until the card has been read again", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		const answer = deferred();
		wire.confirmation = async (body) => {
			await answer.promise;
			wire.cards.set(FIRST, withdrawn);
			return HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		};
		wire.commandAnswers = [{ state: "DONE", settledAt }];
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();

		await confirm(section, "Withdraw");

		// The POST is slow: the old card's command is gone, and the card says so.
		await waitFor(() => expect(wire.posts).toHaveLength(1), SETTLE_WAIT);
		await section.findByText("Sending your command…", undefined, SETTLE_WAIT);
		expect(section.queryByRole("button")).toBeNull();
		// It lands, and the card read that follows is held: still nothing to press.
		const gate = deferred();
		wire.cardGate = gate.promise;
		answer.resolve();
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(1), SETTLE_WAIT);
		expect(section.queryByRole("button")).toBeNull();
		expect(wire.posts).toHaveLength(1);
		gate.resolve();
		await section.findByRole("button", { name: "Post these exact words" }, SETTLE_WAIT);
		expect(wire.posts).toHaveLength(1);
	});

	/** The heading of a card that shows only its copy on the work. */
	const COPY_ONLY = "This page no longer shows this feedback";

	/** A card whose words the page cannot show: only its work and the copy on it. */
	const copyOnly = (id: string): PracticePageCopyOnly => ({
		kind: "COPY_ONLY",
		id,
		item: { ...WORK, provider: "GITHUB" },
		preparedAt: new Date("2026-09-09T14:10:00Z"),
		copy: { state: "POSTED", deadline: null },
	});

	it("shows only the work and its copy on a copy-only card, and takes the copy off the work from it", async () => {
		const wire = serveCards([copyOnly(FIRST)], { [FIRST]: posted });
		wire.confirmation = (body) =>
			HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		wire.commandAnswers = [{ state: "DONE", settledAt }];
		renderRouteAtWithRouter(`${PAGE}?feedback=all`);
		const { article } = await copyCard(COPY_ONLY);

		within(article).getByText("#42");
		within(article).getByText("The copy is on the work.");
		expect(within(article).queryByText("Why this was raised")).toBeNull();
		expect(within(article).queryByText("Next step")).toBeNull();
		expect(within(article).queryByRole("button", { name: "Helpful" })).toBeNull();
		expect(within(article).queryByRole("button", { name: "I fixed this" })).toBeNull();
		expect(within(article).queryByRole("button", { name: "Disagree" })).toBeNull();
		expect(within(article).queryByText("New")).toBeNull();

		const section = await copySection(COPY_ONLY);
		await userEvent.click(await section.findByRole("button", { name: "Withdraw" }));
		const dialog = await screen.findByRole("alertdialog");
		// The page no longer shows this feedback, so the preview says only what leaves the work.
		within(dialog).getByText("These copies are removed from the work.");
		expect(within(dialog).queryByText(/practice page keeps/u)).toBeNull();
		await userEvent.click(within(dialog).getByRole("button", { name: "Withdraw" }));

		await waitFor(() => expect(wire.posts).toHaveLength(1), SETTLE_WAIT);
		expect(wire.posts.map(({ feedbackId }) => feedbackId)).toStrictEqual([FIRST]);
		expect(wire.posts[0]?.body).toMatchObject({ revision: REVISION, command: "WITHDRAW" });
	});

	it("puts the copy back from a copy-only card after the reader took it off the work", async () => {
		const wire = serveCards(
			[{ ...copyOnly(FIRST), copy: { state: "WITHDRAWN", deadline: null } }],
			{
				// A copy-only card's read carries none of the copy's words.
				[FIRST]: { ...withdrawn, words: { notes: [] } },
			},
		);
		wire.command = "POST_EXACT";
		wire.confirmation = (body) =>
			HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		wire.commandAnswers = [{ state: "DONE", settledAt }];
		renderRouteAtWithRouter(`${PAGE}?feedback=all`);
		const { article } = await copyCard(COPY_ONLY);
		within(article).getByText("You took the copy off the work.");
		const section = await copySection(COPY_ONLY);
		expect(section.queryByText(/practice page keeps/u)).toBeNull();
		// The reader never saw the words on this card, so the restore speaks of the copy.
		expect(section.queryByRole("button", { name: "Post these exact words" })).toBeNull();

		await userEvent.click(
			await section.findByRole("button", { name: "Put the copy back on the work" }),
		);
		const dialog = await screen.findByRole("alertdialog", {
			name: "Put the copy back on the work?",
		});
		expect(within(dialog).queryByText(/words/u)).toBeNull();
		await userEvent.click(
			within(dialog).getByRole("button", { name: "Put the copy back on the work" }),
		);

		await waitFor(() => expect(wire.posts).toHaveLength(1), SETTLE_WAIT);
		expect(wire.posts[0]?.body).toMatchObject({ revision: "rev-2", command: "POST_EXACT" });
	});

	it("lists a copy-only card among all the feedback only", async () => {
		serveCards([card(FIRST, feedback.headline), copyOnly(SECOND)], {
			[FIRST]: posted,
			[SECOND]: posted,
		});
		renderRouteAtWithRouter(PAGE);
		await copyCard();
		expect(screen.queryByRole("article", { name: COPY_ONLY })).toBeNull();

		await userEvent.click(screen.getByRole("tab", { name: /^All/u }));

		await copyCard(COPY_ONLY);
		await copyCard();
	});

	it("offers no answer on a replaced card, and keeps its copy and its words", async () => {
		serveCards([{ ...card(FIRST, feedback.headline), kind: "REPLACED" }], { [FIRST]: posted });
		renderRouteAtWithRouter(`${PAGE}?feedback=all`);
		const { article } = await copyCard();

		within(article).getByText("Reviewers had to follow two intentions in one diff.");
		expect(within(article).queryByRole("button", { name: "Helpful" })).toBeNull();
		expect(within(article).queryByRole("button", { name: "I fixed this" })).toBeNull();
		expect(within(article).queryByRole("button", { name: "Disagree" })).toBeNull();
		const section = await copySection();
		await section.findByRole("button", { name: "Withdraw" }, SETTLE_WAIT);
	});

	it("sends one confirmation for a double click on Confirm", async () => {
		const wire = serveCards([card(FIRST, feedback.headline)], { [FIRST]: posted });
		const answer = deferred();
		wire.confirmation = async (body) => {
			// A slow answer: the second click arrives while the first is in flight.
			await answer.promise;
			return HttpResponse.json(commandOf(body, { state: "PENDING" }), { status: 202 });
		};
		wire.commandAnswers = [{ state: "DONE", settledAt }];
		renderRouteAtWithRouter(PAGE);
		const section = await copySection();
		await userEvent.click(await section.findByRole("button", { name: "Withdraw" }));
		const dialog = await screen.findByRole("alertdialog");
		const button = within(dialog).getByRole("button", { name: "Withdraw" });

		await userEvent.dblClick(button);
		await waitFor(() => expect(wire.posts).toHaveLength(1), SETTLE_WAIT);
		answer.resolve();

		await elapsed(600);
		expect(wire.posts).toHaveLength(1);
	});
});
