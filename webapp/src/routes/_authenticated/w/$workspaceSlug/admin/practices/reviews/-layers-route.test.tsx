import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, afterEach, assert, beforeEach, describe, expect, it, vi } from "vitest";

import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { currentUser } from "@/mocks/fixtures/auth";
import { reviewItem } from "@/mocks/fixtures/review-items";
import {
	feedbackDetail,
	itemTraceOf,
	reviewDetail,
	reviewDetailCompleted,
	reviewFeedback,
	reviews,
} from "@/mocks/fixtures/review-records";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { reviewDetail as resolveReview } from "@/routes/_authenticated/w/$workspaceSlug/-workspace-details";
import {
	reviewHandlers,
	feedbackCountHandlers,
} from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { apiPathOf } from "@/test/api-path";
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

const REVIEWS = "/w/acme/admin/practices/reviews";
const REVIEW = "3f2b6c1e-8a4d-4f0b-9c7e-2d5a1b0c9e84";
const FEEDBACK_ROW = "4c2e8a1b-6d3f-4a5c-9e7b-0f1d2c3b4a5e";

const fixtureReview = reviews.find((review) => review.id === reviewDetailCompleted.id);
const servedReview = { ...reviewDetail(reviewDetailCompleted.id), id: REVIEW };
const ITEM = `item:${reviewItem.id}`;
const itemReview = reviews.find((review) => review.item.id === reviewItem.id);
assert(itemReview);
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
	requested.length = 0;
	server.events.on("request:start", record);
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/reviews/tab-counts", () =>
			HttpResponse.json({ reviews: 1, checks: 1, findings: 0, feedback: 1 }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews", () =>
			page([{ ...fixtureReview, id: REVIEW }]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback", () =>
			page([{ ...fixtureFeedback, id: FEEDBACK_ROW, reviewId: REVIEW }]),
		),
		http.get(`*/workspaces/:workspaceSlug/practices/reviews/${REVIEW}`, () =>
			HttpResponse.json(servedReview),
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
			http.get("*/workspaces/:workspaceSlug/evaluation/traces/items/:itemId", unknownItem),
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
			http.get("*/workspaces/:workspaceSlug/evaluation/traces/items/:itemId", () =>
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
			http.get("*/workspaces/:workspaceSlug/evaluation/traces/items/:itemId", () =>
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
			http.get("*/workspaces/:workspaceSlug/evaluation/traces/items/:itemId", unknownItem),
			http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/facts", unknownItem),
		);
		renderRouteAtWithRouter(`${REVIEWS}?detail=${ITEM}`);
		await screen.findByText(/find this work/u, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("list", { name: "Reviews of this work" })).toBeNull();
	});
});
