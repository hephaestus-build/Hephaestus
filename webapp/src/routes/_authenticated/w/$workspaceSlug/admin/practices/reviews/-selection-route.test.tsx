import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import { parseSearch } from "@/lib/router-search";

import {
	checkDetail,
	reviewDetail,
	reviews,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { server } from "@/mocks/server";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { deferred } from "@/test/async";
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

const REVIEWS = "/w/acme/admin/practices/reviews";
const REVIEWS_TAB = REVIEWS;

const REVIEW = "3f2b6c1e-8a4d-4f0b-9c7e-2d5a1b0c9e84";
const RESULT = "9a1d3c5e-7b2f-4e6a-8c0d-1f3b5d7e9a2c";
const FIXTURE_REVIEW = "11111111-1111-1111-1111-111111111111";
const FIXTURE_RESULT = "55555555-5555-5555-5555-555555555555";
const ITEM = "42";

const fixtureReview = reviews.find((review) => review.id === FIXTURE_REVIEW);

/**
 * Every list request, recorded, over the review fixture served under the ids above. The list that a
 * review narrows waits for `narrowed`.
 */
function recordRequests(narrowed?: Promise<void>) {
	const urls = { reviews: [] as URL[], feedback: [] as URL[] };
	const emptyPage = {
		content: [],
		page: 0,
		size: 25,
		totalElements: 0,
		totalPages: 0,
	};
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/reviews", async ({ request }) => {
			const url = new URL(request.url);
			urls.reviews.push(url);
			if (url.searchParams.has("reviewId")) {
				await narrowed;
			}
			return HttpResponse.json({
				...emptyPage,
				content: [{ ...fixtureReview, id: REVIEW }],
				totalElements: 1,
				totalPages: 1,
			});
		}),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback", ({ request }) => {
			urls.feedback.push(new URL(request.url));
			return HttpResponse.json(emptyPage);
		}),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId", ({ params }) =>
			params.reviewId === REVIEW
				? HttpResponse.json({ ...reviewDetail(FIXTURE_REVIEW), id: REVIEW })
				: undefined,
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/checks/:checkId", ({ params }) =>
			params.checkId === RESULT
				? HttpResponse.json({ ...checkDetail(FIXTURE_RESULT), id: RESULT, reviewId: REVIEW })
				: undefined,
		),
		...reviewHandlers(),
	);
	return urls;
}

async function selectionBar() {
	return screen.findByRole("group", { name: "Selection", hidden: true }, ROUTE_RENDER_WAIT);
}

function pathOf(link: HTMLElement) {
	return new URL(String(link.getAttribute("href")), window.location.origin).pathname;
}

function carriedSearch(link: HTMLElement) {
	return parseSearch(new URL(String(link.getAttribute("href")), window.location.origin).search);
}

describe("the selection across practice review tabs", () => {
	/**
	 * Track in a row's menu writes the selection to the address without opening the row; the bar names it,
	 * and every tab link carries it.
	 */
	it("tracks a review from its row and carries it to every tab", async () => {
		recordRequests();
		const { router } = renderRouteAtWithRouter(REVIEWS_TAB);

		const menu = await screen.findByRole(
			"button",
			{ name: /^Actions for review of Hephaestus#1423, .+\d:\d{2}/u },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(menu);
		await userEvent.click(await screen.findByRole("menuitem", { name: /^Track/u }));

		await waitFor(() =>
			expect(router.state.location.search).toMatchObject({ reviewId: REVIEW, selected: true }),
		);
		expect(router.state.location.search).not.toHaveProperty("detail");
		const bar = await selectionBar();
		await within(bar).findByText("Hephaestus#1423");
		const navigation = screen.getByRole("navigation", { name: "Reviews" });
		for (const tab of ["Checks", "Findings", "Feedback"]) {
			expect(
				carriedSearch(within(navigation).getByRole("link", { name: new RegExp(`^${tab}`, "u") })),
			).toStrictEqual({ reviewId: REVIEW, selected: true });
		}
	});

	/**
	 * The list reads again when the tracked review narrows it. The rows stay meanwhile, marked stale,
	 * so the menu that gave the command keeps the focus.
	 */
	it("keeps the focus on the menu of the row when Track comes from the keyboard", async () => {
		const narrowed = deferred();
		const urls = recordRequests(narrowed.promise);
		renderRouteAtWithRouter(REVIEWS_TAB);

		const menu = await screen.findByRole(
			"button",
			{ name: /^Actions for review of Hephaestus#1423, .+\d:\d{2}/u },
			ROUTE_RENDER_WAIT,
		);
		menu.focus();
		await userEvent.keyboard("{Enter}");
		const track = await screen.findByRole("menuitem", { name: /^Track/u });
		track.focus();
		await userEvent.keyboard("{Enter}");

		await waitFor(() =>
			expect(urls.reviews.some((url) => url.searchParams.get("reviewId") === REVIEW)).toBe(true),
		);
		await waitFor(() => expect(menu.closest('[aria-busy="true"]')).not.toBeNull());
		expect(document.activeElement).toBe(menu);

		narrowed.resolve();
		await waitFor(() => expect(menu.closest('[aria-busy="true"]')).toBeNull());
		expect(document.activeElement).toBe(menu);
	});

	/**
	 * The same review without `selected` — what a "See all" link writes — is a filter: the list
	 * narrows the same way, the toolbar names it as a pill, and there is no selection bar.
	 */
	it("shows a review the address filters by as a pill, not as the selection", async () => {
		const urls = recordRequests();
		const { router } = renderRouteAtWithRouter(`${REVIEWS}/feedback?reviewId=${REVIEW}`);

		await screen.findByTitle(/^Review: Hephaestus#1423 · /u, {}, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(urls.feedback.at(-1)?.searchParams.get("reviewId")).toBe(REVIEW));
		expect(screen.queryByRole("group", { name: "Selection" })).toBeNull();
		await userEvent.click(
			screen.getByRole("button", { name: /^Clear review filter \(Hephaestus#1423/u }),
		);
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("reviewId"));
	});

	it("narrows the reviews to a tracked item, and Show trace opens its trace", async () => {
		const urls = recordRequests();
		renderRouteAtWithRouter(`${REVIEWS_TAB}?itemId=${ITEM}&selected=true`);

		const bar = await selectionBar();
		await waitFor(() => expect(urls.reviews.at(-1)?.searchParams.get("itemId")).toBe(ITEM));
		const trace = await within(bar).findByRole("link", { name: "Show trace" });
		expect(pathOf(trace)).toBe(REVIEWS_TAB);
		expect(carriedSearch(trace)).toMatchObject({
			itemId: ITEM,
			selected: true,
			detail: `trace:item:${ITEM}`,
		});
	});

	it("narrows the feedback to a selected check's review", async () => {
		const urls = recordRequests();
		const selected = `reviewId=${REVIEW}&checkId=${RESULT}&selected=true`;
		renderRouteAtWithRouter(`${REVIEWS}/feedback?${selected}`);

		const bar = await selectionBar();
		await within(bar).findByText("The controller delegates before it does anything else");
		await waitFor(() => expect(urls.feedback.at(-1)?.searchParams.get("reviewId")).toBe(REVIEW));
		expect(urls.feedback.at(-1)?.searchParams.has("checkId")).toBe(false);
		const trace = within(bar).getByRole("link", { name: "Show trace" });
		expect(pathOf(trace)).toBe(`${REVIEWS}/feedback`);
		expect(carriedSearch(trace)).toMatchObject({
			reviewId: REVIEW,
			checkId: RESULT,
			selected: true,
			detail: `trace:check:${RESULT}`,
		});
	});

	it("clears the selection from the bar and from the address", async () => {
		recordRequests();
		const { router } = renderRouteAtWithRouter(
			`${REVIEWS}/checks?reviewId=${REVIEW}&selected=true`,
		);

		const bar = await selectionBar();
		await userEvent.click(
			await within(bar).findByRole("button", {
				name: /^Stop tracking \(Review of Hephaestus#1423/u,
			}),
		);

		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("reviewId"));
		expect(router.state.location.search).not.toHaveProperty("selected");
		await waitFor(() => expect(screen.queryByRole("group", { name: "Selection" })).toBeNull());
	});
});
