import { screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";

import type { PracticePageFeedback } from "@/api/types.gen";
import { ownMembership } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { detailFeedback, detailReview } from "@/stories/practice-detail-story-mock-data";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const item = { ...detailReview.review.item, id: "1902", title: "Page the dashboard query" };
const work = "/w/acme/work/1902";
const old = "/w/acme/feedback/1902";
const api = "*/workspaces/acme/practices/items";
const cards = "*/workspaces/acme/practices/feedback/practice-page";

beforeAll(async () => loadRouteCode(work, old), ROUTE_RENDER_WAIT.timeout);
beforeEach(() =>
	server.use(
		http.get("*/api/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		...accountHandlers,
		...workspaceHandlers(),
	),
);

it("takes the old comment to the work and keeps the selected feedback", async () => {
	const review = {
		...detailReview,
		review: { ...detailReview.review, item },
		feedback: [detailFeedback],
	};
	server.use(
		http.get(`${api}/1902`, () =>
			HttpResponse.json({
				item,
				reviews: { content: [review], page: 0, size: 20, totalElements: 1, totalPages: 1 },
			}),
		),
		http.get(cards, ({ request }) => {
			expect(new URL(request.url).searchParams.get("itemId")).toBe(item.id);
			const time = detailReview.review.createdAt;
			return HttpResponse.json([
				{
					id: detailFeedback.id,
					kind: "FEEDBACK",
					headline: "Make the second page easy to check",
					practiceName: "Explain how to check the change",
					practiceSlug: "verify",
					preparedAt: time,
					readAt: time,
					closedAt: time,
					closedBy: "DEVELOPER",
					groupSlug: null,
					groupName: null,
					body: "Give reviewers a way to open the second page.",
					nextStep: "Write down the expected result.",
					whyItMatters: null,
					whatGoodLooksLike: null,
					evidence: [],
					cleanWork: [],
					cleanNeeded: 1,
					response: null,
					unverifiedHistory: false,
					withdrawn: false,
					copy: null,
				},
			] satisfies PracticePageFeedback[]);
		}),
	);
	const { router } = renderRouteAtWithRouter(`${old}?feedback=${detailFeedback.id}`);
	await screen.findByRole("heading", { name: item.title }, ROUTE_RENDER_WAIT);
	await screen.findByRole(
		"heading",
		{ name: "Make the second page easy to check" },
		ROUTE_RENDER_WAIT,
	);
	screen.getByRole("heading", { name: "Your feedback" });
	expect(router.state.location.pathname).toBe(work);
	expect(router.state.location.search).toMatchObject({ feedback: detailFeedback.id });
});

it("leaves out the private feedback region for a colleague", async () => {
	server.use(
		http.get(cards, () => HttpResponse.json([])),
		http.get(`${api}/1902`, () =>
			HttpResponse.json({
				item,
				reviews: { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 },
			}),
		),
	);
	renderRouteAtWithRouter(work);
	await screen.findByRole("heading", { name: item.title }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("heading", { name: "Your feedback" })).toBeNull();
});
