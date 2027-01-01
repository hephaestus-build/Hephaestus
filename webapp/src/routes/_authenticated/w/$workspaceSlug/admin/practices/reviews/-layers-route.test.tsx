import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, afterEach, assert, beforeEach, describe, expect, it, vi } from "vitest";
import { resultSummary } from "@/areas/reviews/admin/practice-reviews/check-words";

import {
	feedbackDetail,
	itemTraceOf,
	practiceCounts,
	checkDetail,
	reviewDetail,
	reviewFeedback,
	reviewChecks,
	reviews,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	LINEAGE_RESULT,
	LINEAGE_REVIEW_ID,
	wholeReview,
} from "@/areas/reviews/admin/practice-reviews/lineage-fixtures";
import { forgetTraceDisplay } from "@/areas/reviews/admin/practice-reviews/trace-display";
import { reviewItem } from "@/areas/reviews/practice-trace/fixtures";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { reviewDetail as resolveReview } from "@/routes/_authenticated/w/$workspaceSlug/-workspace-details";
import {
	reviewHandlers,
	feedbackCountHandlers,
} from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { apiPathOf } from "@/test/api-path";
import { deferred, nextFrame } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme/admin/practices/reviews",
			"/w/acme/admin/practices/reviews/checks",
			"/w/acme/admin/practices/reviews/feedback",
		),
	ROUTE_RENDER_WAIT.timeout,
);

function readsOldReview(url: URL) {
	return (
		url.pathname.endsWith(`/practices/reviews/${LINEAGE_REVIEW_ID}`) ||
		url.searchParams.get("reviewId") === LINEAGE_REVIEW_ID
	);
}

function heldWorkspaceRead(until: Promise<void>) {
	return async () => {
		await until;
		return HttpResponse.json({});
	};
}

const REVIEWS = "/w/acme/admin/practices/reviews";
const REVIEW = "3f2b6c1e-8a4d-4f0b-9c7e-2d5a1b0c9e84";
const RESULT_ROW = "9a1d3c5e-7b2f-4e6a-8c0d-1f3b5d7e9a2c";
const FEEDBACK_ROW = "4c2e8a1b-6d3f-4a5c-9e7b-0f1d2c3b4a5e";
const RESULT = LINEAGE_RESULT.cache404;
const TRACE = `trace:review:${REVIEW}`;
/** The summary of the check that the tests open over the trace. */
const CACHE_404 = /A cache miss and a permission failure come back as the same 404/u;

const fixtureReview = reviews.find((review) => review.id === LINEAGE_REVIEW_ID);
const servedReview = { ...reviewDetail(LINEAGE_REVIEW_ID), id: REVIEW };
/** The work, for its other reviews, and each practice that the review planned, for its definition. */
const reviewRelatives = [
	`item:${servedReview.item.id}`,
	...servedReview.practices.map(({ practiceSlug }) => `practice:${practiceSlug}`),
];
const ITEM = `item:${reviewItem.id}`;
const servedResult = checkDetail(RESULT);
/** The review that recorded the check, and the feedback written from it. */
const resultRelatives = [
	`practice:${servedResult.practiceSlug}`,
	`review:${servedResult.reviewId}`,
	...servedResult.feedback.map((feedback) => `feedback:${feedback.id}`),
];
const [firstResultFeedback] = servedResult.feedback;
assert(firstResultFeedback);
const itemReview = reviews.find((review) => review.item.id === reviewItem.id);
assert(itemReview);
const itemReviewLevels = itemTraceOf(itemReview).reviews.map((review) => `review:${review.id}`);
const [fixtureResult] = reviewChecks;
const [fixtureFeedback] = reviewFeedback;

/** The answer of the item routes for a board, and for work that does not exist. */
function unknownItem() {
	return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
}

function page(content: unknown[]) {
	return HttpResponse.json({ content, totalElements: content.length });
}

const requested: URL[] = [];
const record = ({ request }: { request: Request }) => {
	requested.push(new URL(request.url));
};

function requestsTo(pathname: string): URL[] {
	return requested.filter((url) => apiPathOf(url) === `/workspaces/acme${pathname}`);
}

beforeEach(() => {
	// jsdom needs an IntersectionObserver stub for paged lists.
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	forgetTraceDisplay();
	requested.length = 0;
	server.events.on("request:start", record);
	server.use(
		// Every trace tells the whole review the fixture's records sit in.
		http.get("*/workspaces/:workspaceSlug/practices/reviews/lineage", () =>
			HttpResponse.json(wholeReview),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/tab-counts", () =>
			HttpResponse.json({ reviews: 1, checks: 1, problems: 0, feedback: 1 }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews", () =>
			page([{ ...fixtureReview, id: REVIEW }]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/checks", () =>
			page([{ ...fixtureResult, id: RESULT_ROW, reviewId: REVIEW }]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback", () =>
			page([{ ...fixtureFeedback, id: FEEDBACK_ROW, reviewId: REVIEW }]),
		),
		http.get(`*/workspaces/:workspaceSlug/practices/reviews/${REVIEW}`, () =>
			HttpResponse.json(servedReview),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/checks/:checkId", ({ params }) =>
			HttpResponse.json({ ...servedResult, id: String(params.checkId) }),
		),
		...feedbackCountHandlers(),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", ({ params }) =>
			HttpResponse.json({
				...feedbackDetail(String(fixtureFeedback?.id)),
				id: String(params.feedbackId),
			}),
		),
		http.get("*/workspaces/:workspaceSlug/runs/:run/events", () =>
			HttpResponse.json({ content: [] }),
		),
		...reviewHandlers(),
	);
});

afterEach(() => {
	server.events.removeListener("request:start", record);
});

/** The trace in front: the wide sheet with the story of the record it was opened for. */
async function traceSheet() {
	const story = await screen.findByRole(
		"group",
		{ name: "How this came about" },
		ROUTE_RENDER_WAIT,
	);
	const sheet = story.closest<HTMLElement>('[role="dialog"]');
	assert(sheet);
	return sheet;
}

/** The addressed front level, after its parent has entered and its own heading is visible. */
async function frontSheet(levels: number) {
	return waitFor(() => {
		const sheet = document.querySelector<HTMLElement>(
			`[role="dialog"][data-detail-depth="${levels - 1}"]`,
		);
		assert(sheet);
		expect(within(sheet).getAllByRole("heading", { level: 2 }).length).toBeGreaterThan(0);
		return sheet;
	}, ROUTE_RENDER_WAIT);
}

/** Read both the workspace review address and the list’s detail stack. */
function linkedLevels(url: URL): string[] {
	const itemPath = "/w/acme/work/items/";
	if (url.pathname.startsWith(itemPath) && url.hash === "#reviews") {
		return [`item:${url.pathname.slice(itemPath.length)}`];
	}
	const prefix = "/w/acme/reviews/";
	if (url.pathname.startsWith(prefix) && url.searchParams.get("view") === "workspace") {
		return [`review:${url.pathname.slice(prefix.length)}`];
	}
	return url.searchParams
		.getAll("detail")
		.flatMap((raw) => stackInSearch(raw.startsWith("[") ? (JSON.parse(raw) as unknown) : raw));
}

/**
 * A sheet links out to the provider or to a setting, and inside Practice reviews only to its own
 * relatives: one check or problem level in its place (a check's problems, a problem's check,
 * the checks and problems a feedback rests on), its own feedback, reviews or practices, or one of
 * its own lists scoped to its review. It
 * never opens a trace: the wider history is told there, not on a sheet.
 */
function expectNoStrayRecordLinks(sheet: HTMLElement, relatedLevels: readonly string[] = []) {
	expect(strayRecordLinks(sheet, relatedLevels)).toStrictEqual([]);
	const renderedRelatedLevels = within(sheet)
		.queryAllByRole("link")
		.flatMap((link) =>
			linkedLevels(new URL(String(link.getAttribute("href")), "https://hephaestus.invalid")).slice(
				-1,
			),
		)
		.filter((level) => relatedLevels.includes(level));
	expect(new Set(renderedRelatedLevels)).toStrictEqual(new Set(relatedLevels));
}

/** The links of a sheet into Practice reviews that open neither a relative nor its own list. */
function strayRecordLinks(sheet: HTMLElement, relatedLevels: readonly string[]): string[] {
	return within(sheet)
		.queryAllByRole("link")
		.map((link) => String(link.getAttribute("href")))
		.filter((href) => {
			const url = new URL(href, "https://hephaestus.invalid");
			if (
				!url.pathname.includes("/admin/practices/reviews") &&
				!url.pathname.startsWith("/w/acme/reviews/")
			) {
				return false;
			}
			// A trace may stay under the level a link opens, as the sheet's own layer; never in front.
			const front = linkedLevels(url).at(-1);
			return front === undefined
				? !url.searchParams.has("reviewId")
				: !/^(?:check|problem):/u.test(front) && !relatedLevels.includes(front);
		});
}

/** Escape where focus is, as a reader presses it. */
function pressEscape() {
	fireEvent.keyDown(document.activeElement ?? document.body, { key: "Escape" });
}

/** Where the reader started: the key of the step marked "You started here", whose control is current. */
function startedAt(sheet: HTMLElement): string | undefined {
	return sheet.querySelector<HTMLElement>('[data-step-key]:has(> [aria-current="step"])')?.dataset
		.stepKey;
}

/** One of the trace's "Show" toggles. */
function showToggle(sheet: HTMLElement, name: string): HTMLElement {
	return within(within(sheet).getByRole("group", { name: "Show" })).getByRole("button", { name });
}

describe("review panel access", () => {
	const personal = { pathname: `/w/acme/reviews/${REVIEW}`, hash: "", search: {} };
	const workspace = { ...personal, search: { view: "workspace" } };

	it("keeps the personal view available and reserves the workspace view for admins", () => {
		expect(resolveReview(personal, "acme", false)).toBeDefined();
		expect(resolveReview(personal, "acme", true)).toBeDefined();
		expect(resolveReview(workspace, "acme", false)).toBeUndefined();
		expect(resolveReview(workspace, "acme", true)).toBeDefined();
	});

	it("keeps a nonmember instance administrator inside the verified admin workspace", async () => {
		server.use(
			http.get("*/user", () => HttpResponse.json(currentUser)),
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("other")])),
			http.get("*/workspaces/acme", () =>
				HttpResponse.json(workspaceListItem("acme", { practicesEnabled: true })),
			),
			http.get("*/workspaces/acme/members/me", () =>
				HttpResponse.json({ status: 403 }, { status: 403 }),
			),
		);
		renderRouteAtWithRouter(REVIEWS);
		const [open] = await screen.findAllByRole(
			"link",
			{ name: /^Open review of Hephaestus#/u },
			ROUTE_RENDER_WAIT,
		);
		assert(open);
		const address = new URL(String(open.getAttribute("href")), "https://hephaestus.invalid");
		expect(address.pathname).toBe(REVIEWS);
		expect(linkedLevels(address)).toStrictEqual([`review:${REVIEW}`]);
	});

	it("leaves other workspaces and invalid review addresses to the route guards", () => {
		expect(resolveReview(workspace, "other", true)).toBeUndefined();
		expect(
			resolveReview({ ...personal, pathname: "/w/acme/reviews/invalid" }, "acme", true),
		).toBeUndefined();
		expect(resolveReview({ ...personal, search: { view: "admin" } }, "acme", true)).toBeUndefined();
	});
});

describe("a row's own record and its menu", () => {
	/**
	 * Closing both levels at once from the sheet's path goes back past both entries they were opened
	 * with, so the browser's Back afterwards does not open them again.
	 */
	it("opens a review, then its trace, from its row; the path closes the trace and the sheet over it", async () => {
		const { router } = renderRouteAtWithRouter(REVIEWS);
		const [open] = await screen.findAllByRole(
			"link",
			{ name: /^Open review of Hephaestus#/u },
			ROUTE_RENDER_WAIT,
		);
		assert(open);
		await userEvent.click(open);
		await waitFor(() => {
			expect(router.history.location.pathname).toBe(`/w/acme/reviews/${REVIEW}`);
			expect(new URLSearchParams(router.history.location.search).get("view")).toBe("workspace");
		});
		// A review with workflow runs opens as the live page of the review.
		await screen.findByRole("region", { name: "Summary" }, ROUTE_RENDER_WAIT);
		await act(async () => router.history.back());
		await waitFor(() => expect(router.history.location.pathname).toBe(REVIEWS), ROUTE_RENDER_WAIT);

		const [menu] = await screen.findAllByRole(
			"button",
			{ name: /^Actions for review of .*#/u },
			ROUTE_RENDER_WAIT,
		);
		assert(menu);
		await userEvent.click(menu);
		await userEvent.click(await screen.findByRole("menuitem", { name: /^Show trace/u }));
		await waitFor(() =>
			expect(router.state.location.search).toMatchObject({
				detail: TRACE,
				reviewId: REVIEW,
				selected: true,
			}),
		);
		const sheet = await traceSheet();
		expect(sheet.querySelector("[data-trace-verdict]")).not.toBeNull();
		within(sheet).getByText("You started here");
		expect(startedAt(sheet)).toBe("review");
		// The tables behind it are narrowed to the review it traces.
		await screen.findByRole("group", { name: "Selection", hidden: true }, ROUTE_RENDER_WAIT);
		await userEvent.click(showToggle(sheet, "Times"));
		expect(showToggle(sheet, "Times").getAttribute("aria-pressed")).toBe("false");

		await userEvent.click(within(sheet).getByRole("button", { name: CACHE_404 }));
		const over = await screen.findByRole("dialog", { name: CACHE_404 }, ROUTE_RENDER_WAIT);
		expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
			TRACE,
			`check:${RESULT}`,
		]);
		// The mark stays where the reader started.
		expect(startedAt(sheet)).toBe("review");
		expect(sheet.querySelector<HTMLElement>('[data-here="true"]')?.dataset.stepKey).toBe("review");

		await userEvent.click(
			within(within(over).getByRole("list", { name: "Path" })).getByText("Reviews"),
		);
		await waitFor(
			() => expect(router.state.location.search).not.toHaveProperty("detail"),
			ROUTE_RENDER_WAIT,
		);
		router.history.back();
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(router.state.location.search).not.toHaveProperty("detail");

		// The next trace shows what the reader chose in this one.
		await act(async () =>
			router.history.push(`${REVIEWS}/feedback?detail=trace:feedback:${FEEDBACK_ROW}`),
		);
		const next = await traceSheet();
		expect(showToggle(next, "Times").getAttribute("aria-pressed")).toBe("false");
	});

	/** Show trace is an item of a menu, which is gone when the trace closes. */
	it("gives focus back to the menu of the row when a trace that it opened closes", async () => {
		renderRouteAtWithRouter(REVIEWS);
		const [menu] = await screen.findAllByRole(
			"button",
			{ name: /^Actions for review of .*#/u },
			ROUTE_RENDER_WAIT,
		);
		assert(menu);
		const name = menu.getAttribute("aria-label");
		menu.focus();
		// The menu opens on Track; Show trace is its second action.
		await userEvent.keyboard("{Enter}{ArrowDown}{Enter}");
		await traceSheet();
		pressEscape();
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
		// While the trace was open, the list was narrowed to its review and drew the row again.
		expect(menu.isConnected).toBe(false);
		await waitFor(
			() => expect(document.activeElement?.getAttribute("aria-label")).toBe(name),
			ROUTE_RENDER_WAIT,
		);
	});

	it("gives focus to the heading of the page when a trace that the address opened closes", async () => {
		renderRouteAtWithRouter(`${REVIEWS}?detail=${TRACE}`);
		await traceSheet();
		pressEscape();
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
		await waitFor(
			() => expect(document.activeElement).toBe(screen.getByRole("heading", { level: 1 })),
			ROUTE_RENDER_WAIT,
		);
	});

	it("keeps the mark where it started when every step opens", async () => {
		renderRouteAtWithRouter(`${REVIEWS}?detail=${TRACE}`);
		const sheet = await traceSheet();
		await userEvent.click(within(sheet).getByRole("button", { name: "Expand all" }));
		await within(sheet).findByRole("button", { name: "Collapse all" });
		expect(startedAt(sheet)).toBe("review");
	});

	it("tracks a check from its row, and traces a piece of feedback from its own", async () => {
		const first = { ...fixtureResult, id: RESULT_ROW, reviewId: REVIEW };
		assert(fixtureResult);
		const { router } = renderRouteAtWithRouter(`${REVIEWS}/checks`);
		// The loading table is replaced by the loaded one, so the row is found first and its table after.
		const menu = await screen.findByRole(
			"button",
			{ name: `Actions for check ${resultSummary(fixtureResult)}` },
			ROUTE_RENDER_WAIT,
		);
		expect(menu.closest("table")?.getAttribute("aria-label")).toBe("Checks");
		await userEvent.click(menu);
		await userEvent.click(await screen.findByRole("menuitem", { name: /^Track/u }));

		await waitFor(() =>
			expect(router.state.location.search).toMatchObject({
				checkId: first.id,
				reviewId: first.reviewId,
				selected: true,
			}),
		);
		expect(router.state.location.search).not.toHaveProperty("detail");
		const bar = await screen.findByRole("group", { name: "Selection" }, ROUTE_RENDER_WAIT);
		within(bar).getByText("Tracking:");
		await within(bar).findByText(CACHE_404, undefined, ROUTE_RENDER_WAIT);
		// The tracked row is marked. The list is read again for the narrowed scope, so the row is found afresh.
		await waitFor(() =>
			expect(
				screen
					.getByRole("button", {
						name: `Actions for check ${resultSummary(fixtureResult)}, tracked`,
					})
					.closest("tr")?.dataset.variant,
			).toBe("highlighted"),
		);
		await waitFor(() =>
			expect(requestsTo("/practices/reviews/checks").at(-1)?.searchParams.get("reviewId")).toBe(
				first.reviewId,
			),
		);

		await act(async () => router.history.push(`${REVIEWS}/feedback`));
		// The loading table is replaced by the loaded one, so the row is found first and its table after.
		const [feedbackMenu] = await screen.findAllByRole(
			"button",
			{ name: /^Actions for feedback /u },
			ROUTE_RENDER_WAIT,
		);
		assert(feedbackMenu);
		expect(feedbackMenu.closest("table")?.getAttribute("aria-label")).toBe("Feedback");
		await userEvent.click(feedbackMenu);
		await userEvent.click(await screen.findByRole("menuitem", { name: /^Show trace/u }));

		await waitFor(() =>
			expect(router.state.location.search).toMatchObject({
				selected: true,
			}),
		);
		expect(router.state.location.search).toMatchObject({
			detail: `trace:feedback:${FEEDBACK_ROW}`,
			feedbackId: FEEDBACK_ROW,
			reviewId: REVIEW,
		});
		await traceSheet();
	});
});

describe("the trace and a record over it", () => {
	it("opens a check's own feedback over the trace, Back restores it, and Escape closes each layer", async () => {
		const { router } = renderRouteAtWithRouter(`${REVIEWS}?detail=${TRACE}`);
		const sheet = await traceSheet();
		const dot = within(sheet).getByRole("button", {
			name: CACHE_404,
		});
		await userEvent.click(dot);

		await waitFor(() =>
			expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
				TRACE,
				`check:${RESULT}`,
			]),
		);
		const over = await screen.findByRole("dialog", { name: CACHE_404 }, ROUTE_RENDER_WAIT);
		expect(within(over).queryByRole("group", { name: "How this came about" })).toBeNull();
		expectNoStrayRecordLinks(over, resultRelatives);
		await within(over).findByRole("button", { name: "Mark incorrect" }, ROUTE_RENDER_WAIT);
		const [feedbackLink] = within(
			within(over).getByRole("list", { name: "Feedback written from this check" }),
		).getAllByRole("link");
		assert(feedbackLink);
		await userEvent.click(feedbackLink);
		await waitFor(() =>
			expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
				TRACE,
				`feedback:${firstResultFeedback.id}`,
			]),
		);
		const feedbackSheet = await screen.findByRole("dialog", { name: /^For /u }, ROUTE_RENDER_WAIT);
		expect(requestsTo(`/practices/reviews/feedback/${firstResultFeedback.id}`)).not.toHaveLength(0);
		expect(within(feedbackSheet).queryByRole("group", { name: "How this came about" })).toBeNull();
		router.history.back();
		await waitFor(() =>
			expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
				TRACE,
				`check:${RESULT}`,
			]),
		);
		const restored = await screen.findByRole("dialog", { name: CACHE_404 }, ROUTE_RENDER_WAIT);
		await within(restored).findByRole("button", { name: "Mark incorrect" }, ROUTE_RENDER_WAIT);

		pressEscape();
		await waitFor(
			() => expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([TRACE]),
			ROUTE_RENDER_WAIT,
		);
		await traceSheet();

		pressEscape();
		await waitFor(
			() => expect(router.state.location.search).not.toHaveProperty("detail"),
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	});

	/**
	 * Another workspace and person, with its replies held: neither the last workspace's tab counts nor
	 * its chain stand in, and the last chain's review is not read under the new workspace.
	 */
	it("shows no counts or chain of the last workspace while the next one's replies are held", async () => {
		const OTHER = "/workspaces/other";
		const held = deferred<undefined>();
		server.use(
			http.get(`*${OTHER}/practices/reviews/tab-counts`, heldWorkspaceRead(held.promise)),
			http.get(`*${OTHER}/practices/reviews`, heldWorkspaceRead(held.promise)),
			http.get(`*${OTHER}/practices/reviews/checks`, heldWorkspaceRead(held.promise)),
			http.get(`*${OTHER}/practices/reviews/feedback`, heldWorkspaceRead(held.promise)),
			http.get(`*${OTHER}/practices/reviews/lineage`, heldWorkspaceRead(held.promise)),
		);
		try {
			const { router } = renderRouteAtWithRouter(REVIEWS);
			await screen.findByRole("link", { name: "All reviews, 1" }, ROUTE_RENDER_WAIT);
			await act(async () => router.history.push(`${REVIEWS}?detail=${TRACE}`));
			within(await traceSheet()).getByText("You started here");
			await act(async () =>
				router.history.push(`/w/other/admin/practices/reviews?detail=${TRACE}&from=2026-09-01`),
			);
			const otherReads = () => requested.filter((url) => apiPathOf(url).startsWith(`${OTHER}/`));
			await waitFor(() => {
				expect(otherReads().some((url) => url.pathname.endsWith("/lineage"))).toBe(true);
				expect(
					otherReads().filter((url) => apiPathOf(url) === `${OTHER}/practices/reviews/tab-counts`),
				).not.toHaveLength(0);
			}, ROUTE_RENDER_WAIT);
			const tabs = document.querySelector('nav[aria-label="Reviews"]');
			assert(tabs);
			expect(tabs.querySelector('[aria-label^="All reviews,"]')).toBeNull();
			expect(tabs.querySelectorAll('[aria-label$=", 1"]')).toHaveLength(0);
			expect(screen.queryByText("You started here")).toBeNull();
			expect(otherReads().filter(readsOldReview)).toStrictEqual([]);
		} finally {
			await act(async () => held.resolve(undefined));
		}
	});
});

/**
 * A sheet's body and footer as markup, without the ids React generates, which differ between two
 * renders of the same sheet.
 */
function sheetMarkup(sheet: HTMLElement): string {
	return (
		[
			sheet.id === "reviews" ? sheet.innerHTML : "",
			// The title: a practice sheet's introduction has headings of its own.
			sheet.querySelector('[data-slot="drawer-title"]')?.textContent ?? "",
			sheet.querySelector('[data-slot="drawer-body"]')?.outerHTML ?? "",
			sheet.querySelector('[data-slot="drawer-footer"]')?.outerHTML ?? "",
		]
			.join("\n")
			.replaceAll(/ (?:id|for|aria-labelledby|aria-describedby|aria-controls)="[^"]*"/gu, "")
			// A link to a relative opens it on the sheet's own layer, so its address names that layer.
			.replaceAll(/ href="[^"]*detail=[^"]*"/gu, "")
	);
}

describe("a record's sheet", () => {
	/**
	 * The trace is the one place a record's story is told, so no sheet renders a story, a verdict or a
	 * Trace action, and it links only its own relatives. Over a trace it is the same sheet as from its
	 * row: only the layer differs, which the header's path and its Back or Close say.
	 */
	it("is the record alone, and the same sheet from its row and over a trace", async () => {
		const { queryClient, router } = renderRouteAtWithRouter(REVIEWS);
		const sheetAt = async (detail: string[], relatedLevels: readonly string[]) => {
			await act(async () =>
				router.history.push(`${REVIEWS}?detail=${encodeURIComponent(JSON.stringify(detail))}`),
			);
			const sheet = await openedRecord(detail);
			const settled = () => {
				expect(sheet.querySelector('[data-slot="skeleton"]')).toBeNull();
				expect(queryClient.isFetching()).toBe(0);
				expect(router.state.status).toBe("idle");
			};
			await waitFor(settled, ROUTE_RENDER_WAIT);
			// A read that the last render enabled, such as a review's verdicts, has started one frame later.
			await nextFrame();
			await waitFor(settled, ROUTE_RENDER_WAIT);

			expect(sheet.querySelector("[data-trace-verdict]")).toBeNull();
			expect(sheet.querySelector("[data-step-key]")).toBeNull();
			expect(within(sheet).queryByRole("button", { name: /^Actions for /u })).toBeNull();
			expect(within(sheet).queryByText("You started here")).toBeNull();
			expectNoStrayRecordLinks(sheet, relatedLevels);
			const markup = sheetMarkup(sheet);

			await act(async () => router.history.push(REVIEWS));
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
			// The next sheet reads everything it shows itself.
			queryClient.removeQueries({ type: "inactive" });
			return markup;
		};

		for (const [level, relatedLevels] of [
			[`review:${REVIEW}`, reviewRelatives],
			[`check:${RESULT_ROW}`, resultRelatives],
			[`feedback:${FEEDBACK_ROW}`, []],
			[ITEM, [...itemReviewLevels, `review:${REVIEW}`]],
			[`practice:${String(practiceCounts[0]?.practiceSlug)}`, []],
		] as const) {
			const alone = await sheetAt([level], relatedLevels);
			expect(alone, level).toContain("data-sheet-section");
			await expect(sheetAt([TRACE, level], relatedLevels), level).resolves.toBe(alone);
		}
	});
});

describe("a trace without a chain", () => {
	const trace = itemTraceOf(servedReview);
	const [event] = trace.events;
	assert(event);
	const waiting = {
		...trace,
		reviews: [],
		events: [
			{
				...event,
				reviewId: null,
				state: "WAITING",
				reason: "PRACTICES_DISABLED",
			},
		],
	};

	it("says that work with no review waits, without asking for a chain, and says where no trace is listed", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
			),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/trace", () =>
				HttpResponse.json(waiting),
			),
		);
		const { router } = renderRouteAtWithRouter(
			`${REVIEWS}?detail=${encodeURIComponent(JSON.stringify([`trace:${ITEM}`]))}`,
		);
		const sheet = await traceSheet();
		await waitFor(() =>
			expect(sheet.querySelector("[data-trace-verdict]")?.textContent).toBe(
				"No review has started on this work yet: it waits before a review starts.",
			),
		);
		expect(sheet.textContent).not.toMatch(/turned off/u);
		expect(requestsTo("/practices/reviews/lineage")).toHaveLength(0);

		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews/lineage", () =>
				HttpResponse.json({ status: 404 }, { status: 404 }),
			),
		);
		await act(async () => router.history.push(`${REVIEWS}?detail=${TRACE}`));
		await screen.findByText("No trace listed", undefined, ROUTE_RENDER_WAIT);
	});
});

async function openedRecord(detail: string[]) {
	return detail.at(-1) === ITEM ? workHistory() : frontSheet(detail.length);
}
async function workHistory() {
	const toggle = await screen.findByRole(
		"button",
		{ name: "Review history and requests", expanded: true },
		ROUTE_RENDER_WAIT,
	);
	const section = toggle.closest<HTMLElement>("#reviews");
	assert(section);
	return section;
}
describe("the reviews of a piece of work", () => {
	it("lists them on the sheet of the work, and each opens its review", async () => {
		server.use(http.get("*/workspaces/:workspaceSlug/practices/reviews", () => page([itemReview])));
		const { router } = renderRouteAtWithRouter(`${REVIEWS}?detail=${ITEM}`);
		const list = await within(await workHistory()).findByRole(
			"list",
			{ name: "Reviews of this work" },
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe(`/w/acme/work/items/${reviewItem.id}`);
		expect(router.state.location.hash).toBe("reviews");
		const [link] = within(list).getAllByRole("link");
		assert(link);
		expect(link.getAttribute("href")).toBe(`/w/acme/reviews/${itemReview.id}?view=workspace`);
		const asked = requestsTo("/practices/reviews").at(-1)?.searchParams;
		expect([asked?.get("itemId"), asked?.get("size")]).toStrictEqual([reviewItem.id, "20"]);
		expect(screen.queryByText(/^A review of other work/u)).toBeNull();
	});

	it("keeps the review on the page when only the history of its run fails, and reads it again", async () => {
		let reads = 0;
		server.use(
			http.get("*/workspaces/:workspaceSlug/runs/:run/events", () => {
				reads += 1;
				return HttpResponse.json({ status: 500, detail: "Run history" }, { status: 500 });
			}),
		);
		renderRouteAtWithRouter(`/w/acme/reviews/${REVIEW}?view=workspace`);

		await screen.findByRole("region", { name: "Summary" }, ROUTE_RENDER_WAIT);
		await screen.findByText("Couldn’t load the workflow runs", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Couldn’t load this review")).toBeNull();
		expect(screen.queryByRole("heading", { name: "Review checks" })).toBeNull();

		const before = reads;
		await userEvent.click(screen.getByRole("button", { name: /^Retry/u }));
		await waitFor(() => expect(reads).toBeGreaterThan(before), ROUTE_RENDER_WAIT);
	});

	it("keeps the recorded outcomes of a review whose run history the server no longer gives", async () => {
		const [run] = servedReview.runs;
		const practice = { practiceId: 7, practiceVersionId: 9, run: run?.run };
		server.use(
			http.get(`*/workspaces/:workspaceSlug/practices/reviews/${REVIEW}`, () =>
				HttpResponse.json({
					...servedReview,
					outcomes: [
						{ ...practice, target: "a", practiceName: "Add tests", state: "ended", verdict: "MET" },
						{ ...practice, target: "b", practiceName: "Keep it small", state: "queued" },
					],
				}),
			),
			http.get("*/workspaces/:workspaceSlug/runs/:run/events", () =>
				HttpResponse.json({ status: 404 }, { status: 404 }),
			),
		);
		renderRouteAtWithRouter(`/w/acme/reviews/${REVIEW}?view=workspace`);
		await screen.findByText(/^The steps of .+ not available\.$/u, undefined, ROUTE_RENDER_WAIT);
		const checks = within(screen.getByRole("table", { name: "Review checks" }));
		checks.getByRole("button", { name: /^Add tests .*Met$/u });
		// Without the history nobody can say whether this one waits or was skipped.
		expect(checks.queryByText("Keep it small")).toBeNull();
		expect(screen.queryByRole("button", { name: /^Retry/u })).toBeNull();
	});

	it.each([403, 404])("shows nothing of a review that answers %i", async (status) => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId", () =>
				HttpResponse.json({ status }, { status }),
			),
		);
		renderRouteAtWithRouter(`/w/acme/reviews/${REVIEW}?view=workspace`);
		await screen.findByRole("alert", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("region", { name: "Summary" })).toBeNull();
		expect(screen.queryByRole("table")).toBeNull();
	});

	it("lists the reviews of work whose item routes answer 404", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews", () => page([itemReview])),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/trace", unknownItem),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/facts", unknownItem),
		);
		renderRouteAtWithRouter(`${REVIEWS}?detail=${ITEM}`);
		const sheet = await workHistory();
		await within(sheet).findByRole("list", { name: "Reviews of this work" }, ROUTE_RENDER_WAIT);
		expect(within(sheet).queryByRole("alert")).toBeNull();
		expect(within(sheet).queryByRole("heading", { name: "State and history" })).toBeNull();
	});

	it("names a review of other work that also includes this work", async () => {
		const trace = itemTraceOf(itemReview);
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews", () => page([])),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/trace", () =>
				HttpResponse.json({
					...trace,
					reviews: trace.reviews.map((review) => ({
						...review,
						item: { ...review.item, id: "9999" },
					})),
				}),
			),
		);
		renderRouteAtWithRouter(`${REVIEWS}?detail=${ITEM}`);
		await screen.findByText(/^A review of other work/u, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("No reviews of this work to show.")).toBeNull();
	});

	it("does not list the reviews when the work fails to load for another reason", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews", () => page([itemReview])),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/trace", () =>
				HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
			),
		);
		renderRouteAtWithRouter(`${REVIEWS}?detail=${ITEM}`);
		await within(await workHistory()).findByRole("alert", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("list", { name: "Reviews of this work" })).toBeNull();
	});

	it("says that work which does not exist did not load", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews", () => page([])),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/trace", unknownItem),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/facts", unknownItem),
		);
		renderRouteAtWithRouter(`${REVIEWS}?detail=${ITEM}`);
		await screen.findByText(/find this work/u, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("list", { name: "Reviews of this work" })).toBeNull();
	});
});
