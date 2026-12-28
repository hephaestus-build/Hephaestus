import { screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { detailFeedback, detailReview } from "@/stories/practice-detail-story-mock-data";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const item = { ...detailReview.review.item, id: "1902", title: "Page the dashboard query" };
const work = "/w/acme/work/1902";
const old = "/w/acme/feedback/1902";
const api = "*/workspaces/acme/practices/items";

beforeAll(async () => loadRouteCode(work, old), ROUTE_RENDER_WAIT.timeout);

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
	);
	const { router } = renderRouteAtWithRouter(`${old}?feedback=${detailFeedback.id}`);
	await screen.findByRole("heading", { name: item.title }, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("heading", { name: "Your feedback" })).toBeTruthy();
	expect(router.state.location.pathname).toBe(work);
	expect(router.state.location.search).toMatchObject({ feedback: detailFeedback.id });
});

it("leaves out the private feedback region for a colleague", async () => {
	server.use(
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
