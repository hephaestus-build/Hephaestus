import { screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { resultDetail } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { parseSearch } from "@/lib/router-search";
import { server } from "@/mocks/server";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { deferred } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme/admin/practices/reviews/problems",
			"/w/acme/admin/practices/reviews",
			"/w/acme/admin/practices/reviews/results",
			"/w/acme/admin/practices/reviews/feedback",
			"/w/acme/admin/practices/reviews/overview",
			"/w/acme/admin/practices/review",
		),
	ROUTE_RENDER_WAIT.timeout,
);

const FEEDBACK = "dddddddd-2222-2222-2222-222222222222";

const REVIEWS = "/w/acme/admin/practices/reviews";

/**
 * Every scope param the two record lists share, set at once, so a dropped one cannot hide. The
 * review id is a real version-4 UUID: the lists' schema drops one that is not, as the fixtures' are.
 */
const SCOPE = {
	reviewId: "3f2b6c1e-8a4d-4f0b-9c7e-2d5a1b0c9e84",
	resultId: "9a1d3c5e-7b2f-4e6a-8c0d-1f3b5d7e9a2c",
	itemKind: "scm.pull_request",
	itemId: "42",
	from: "2026-09-01",
	to: "2026-09-10",
};
const SCOPE_QUERY = new URLSearchParams(SCOPE).toString();

beforeEach(() => {
	// jsdom needs an IntersectionObserver stub for paged lists.
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get(`*/workspaces/:workspaceSlug/practices/reviews/results/${SCOPE.resultId}`, () =>
			HttpResponse.json({
				...resultDetail("55555555-5555-5555-5555-555555555555"),
				id: SCOPE.resultId,
				reviewId: SCOPE.reviewId,
			}),
		),
		...reviewHandlers(),
	);
});

/**
 * An open level is modal, so the page under it leaves the accessibility tree while it is open; the
 * tabs are still the tabs the reader returns to, which is what is asserted here.
 */
async function sectionNavigation(entry: "Reviews" | "Mentoring" = "Reviews") {
	return screen.findByRole("navigation", { name: entry, hidden: true }, ROUTE_RENDER_WAIT);
}

function carriedSearch(link: HTMLAnchorElement) {
	return parseSearch(new URL(link.href).search);
}

/** A section's name, with or without the count a list tab carries once it is known: "Reviews, 3". */
function sectionName(name: string): RegExp {
	return new RegExp(`^${name}(, [\\d,]+)?$`, "u");
}

function sectionLink(navigation: HTMLElement, name: string) {
	return within(navigation).getByRole<HTMLAnchorElement>("link", {
		name: sectionName(name),
		hidden: true,
	});
}

const COUNTS = "*/workspaces/:workspaceSlug/practices/reviews/tab-counts";
const tabTotals = { reviews: 1688, results: 13_308, problems: 2210, feedback: 1951 };

function countRead(counted: URL[]) {
	return http.get(COUNTS, ({ request }) => {
		counted.push(new URL(request.url));
		return HttpResponse.json(tabTotals);
	});
}

function failingOnceCount() {
	let reads = 0;
	const handler = http.get(COUNTS, () => {
		reads += 1;
		return reads === 1
			? HttpResponse.json({ status: 503 }, { status: 503 })
			: HttpResponse.json(tabTotals);
	});
	return { handler, count: () => reads };
}

function heldScopedCount() {
	const held = deferred();
	let asked = false;
	const handler = http.get(COUNTS, async ({ request }) => {
		const url = new URL(request.url);
		if (url.searchParams.get("practiceSlug") !== "testing") {
			return;
		}
		asked = true;
		await held.promise;
		return HttpResponse.json({ ...tabTotals, results: 42 });
	});
	return { handler, release: () => held.resolve(), asked: () => asked };
}

describe("practice review routes", () => {
	it.each([
		["Overview", `${REVIEWS}/overview`],
		["All reviews", REVIEWS],
		["Observations", `${REVIEWS}/results`],
		["Problems", `${REVIEWS}/problems`],
		["Settings", "/w/acme/admin/practices/review"],
		// A level is opened over the tab the reader is on, and never moves them off it.
		["Observations", `${REVIEWS}/results?detail=feedback:${FEEDBACK}`],
	])("marks only %s as current on %s", async (expectedCurrent, url) => {
		renderRouteAtWithRouter(url);

		const navigation = await sectionNavigation();
		const currentLinks = within(navigation).getAllByRole("link", { current: "page", hidden: true });
		expect(currentLinks).toHaveLength(1);
		within(navigation).getByRole("link", {
			name: sectionName(expectedCurrent),
			current: "page",
			hidden: true,
		});
	});

	it("marks only Feedback as current among the tabs of Mentoring", async () => {
		renderRouteAtWithRouter(`${REVIEWS}/feedback`);
		const navigation = await sectionNavigation("Mentoring");
		const currentLinks = within(navigation).getAllByRole("link", { current: "page" });
		expect(currentLinks).toStrictEqual([sectionLink(navigation, "Feedback")]);
	});

	it.each([
		["/results", `&severity=${encodeURIComponent('["MAJOR"]')}`],
		["/problems", `&severity=${encodeURIComponent('["MAJOR"]')}`],
		["", `&status=${encodeURIComponent('["FAILED"]')}`],
		["/overview", ""],
	])('carries the scope from "%s" to every list', async (fromPath, own) => {
		const scope = `${SCOPE_QUERY}&practiceSlug=${encodeURIComponent('["thin-controllers"]')}&groupSlug=${encodeURIComponent('["design"]')}`;
		renderRouteAtWithRouter(`${REVIEWS}${fromPath}?${scope}${own}`);

		const navigation = await sectionNavigation();
		// A list of one is written as its one value.
		const expected = {
			...SCOPE,
			practiceSlug: "thin-controllers",
			groupSlug: "design",
		};
		for (const tab of ["Overview", "All reviews", "Observations", "Problems"]) {
			expect(carriedSearch(sectionLink(navigation, tab))).toStrictEqual(expected);
		}
	});

	it("carries nothing when nothing is scoped", async () => {
		renderRouteAtWithRouter(`${REVIEWS}/results?severity=${encodeURIComponent('["MAJOR"]')}`);
		const navigation = await sectionNavigation();
		for (const tab of ["Overview", "All reviews", "Observations", "Problems"]) {
			expect(carriedSearch(sectionLink(navigation, tab))).toStrictEqual({});
		}
	});

	/**
	 * The range is the overview's: a list has its own dates, so a range chosen on the overview does
	 * not follow the reader to a list tab — and neither back to the overview from one.
	 */
	it("keeps a chosen range on the overview and off every tab", async () => {
		renderRouteAtWithRouter(`${REVIEWS}/overview?range=90d`);
		const navigation = await sectionNavigation();
		for (const tab of ["Overview", "All reviews", "Observations", "Problems"]) {
			expect(carriedSearch(sectionLink(navigation, tab))).toStrictEqual({});
		}
	});

	it("opens a practice's sheet from the overview, over the overview's range", async () => {
		renderRouteAtWithRouter(`${REVIEWS}/overview?range=90d`);
		const practice = await screen.findByRole<HTMLAnchorElement>(
			"link",
			{ name: "Open practice Thin controllers" },
			ROUTE_RENDER_WAIT,
		);
		expect(new URL(practice.href).pathname).toBe(`${REVIEWS}/overview`);
		expect(carriedSearch(practice)).toMatchObject({
			detail: "practice:thin-controllers",
			range: "90d",
		});
	});
});

describe("practice review page titles", () => {
	it.each([
		["the tab, with nothing open", REVIEWS, "Reviews: All reviews · Admin · Hephaestus"],
		["the overview tab", `${REVIEWS}/overview`, "Reviews · Admin · Hephaestus"],
		[
			"the record open in front",
			`${REVIEWS}?detail=feedback:${FEEDBACK}`,
			"Feedback · Reviews · Admin · Hephaestus",
		],
	])("names %s", async (_, url, title) => {
		const { router } = renderRouteAtWithRouter(url);
		await sectionNavigation();
		await waitFor(() =>
			expect(
				router.state.matches
					.flatMap((match) => match.meta)
					.reverse()
					.find((meta) => meta !== undefined),
			).toStrictEqual({ title }),
		);
	});

	it("counts each list tab under the shared scope, not under a tab's own facets", async () => {
		const counted: URL[] = [];
		server.use(countRead(counted));
		renderRouteAtWithRouter(
			`${REVIEWS}?groupSlug=${encodeURIComponent('["design"]')}&status=${encodeURIComponent('["FAILED"]')}`,
		);
		const navigation = await sectionNavigation();
		await within(navigation).findByRole(
			"link",
			{ name: "All reviews, 1,688", hidden: true },
			ROUTE_RENDER_WAIT,
		);
		await within(navigation).findByRole("link", { name: "Observations, 13,308", hidden: true });
		await within(navigation).findByRole("link", { name: "Problems, 2,210", hidden: true });
		within(navigation).getByRole("link", { name: "Overview", hidden: true });

		expect(counted).toHaveLength(1);
		expect(counted[0]?.searchParams.get("groupSlug")).toBe("design");
		// The Reviews tab's own Status facet narrows its table, not its count.
		expect(counted[0]?.searchParams.has("status")).toBe(false);
		// A staff count never names a person (ADR 0125).
		expect(counted[0]?.searchParams.has("personId")).toBe(false);
	});

	// Failed counts need their own retry; reloading the page must not be the only recovery.
	it("asks again for a count that failed, and shows it once it is known", async () => {
		const reads = failingOnceCount();
		server.use(reads.handler);
		renderRouteAtWithRouter(REVIEWS);
		const navigation = await sectionNavigation();
		await within(navigation).findByRole(
			"link",
			{ name: "Observations, 13,308", hidden: true },
			{ timeout: 10_000 },
		);
		expect(reads.count()).toBe(2);
	});

	/** A scope change must not attribute the previous total to the new scope while its read is held. */
	it("hides the previous scope's count until the new one is known", async () => {
		const scoped = heldScopedCount();
		server.use(scoped.handler, countRead([]));
		try {
			const { router } = renderRouteAtWithRouter(REVIEWS);
			const navigation = await sectionNavigation();
			await within(navigation).findByRole(
				"link",
				{ name: "Observations, 13,308", hidden: true },
				ROUTE_RENDER_WAIT,
			);
			await router.navigate({
				to: "/w/$workspaceSlug/admin/practices/reviews",
				params: { workspaceSlug: "acme" },
				search: { practiceSlug: ["testing"] },
			});
			await waitFor(() => expect(scoped.asked()).toBe(true));
			expect(
				within(navigation).queryByRole("link", { name: "Observations, 13,308", hidden: true }),
			).toBeNull();
			within(navigation).getByRole("link", { name: "Observations", hidden: true });
			scoped.release();
			await within(navigation).findByRole("link", { name: "Observations, 42", hidden: true });
		} finally {
			scoped.release();
		}
	});
});
