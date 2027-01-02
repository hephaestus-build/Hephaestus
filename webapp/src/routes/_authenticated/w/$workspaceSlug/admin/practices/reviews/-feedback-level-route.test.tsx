import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, describe, expect, it } from "vitest";

import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { feedbackDetail } from "@/mocks/fixtures/review-records";
import { server } from "@/mocks/server";
import {
	reviewHandlers,
	feedbackCountHandlers,
} from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme/admin/practices/reviews",
			"/w/acme/admin/practices/reviews/feedback",
			"/w/acme/admin/practices/reviews/overview",
		),
	ROUTE_RENDER_WAIT.timeout,
);

describe("what feedback is based on", () => {
	it("names what the review found, and opens the review in the feedback's place", async () => {
		const detail = feedbackDetail();
		const { statement } = detail.finding;
		assert(statement !== null);
		server.use(
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () =>
				HttpResponse.json(detail),
			),
			...reviewHandlers(),
		);
		const { router } = renderRouteAtWithRouter(
			`/w/acme/admin/practices/reviews/feedback?detail=feedback:${detail.id}`,
		);

		const basis = await screen.findByRole("region", { name: "Based on" }, ROUTE_RENDER_WAIT);
		within(basis).getByText(statement);
		await userEvent.click(within(basis).getByRole("link", { name: "Open the review" }));
		await waitFor(() => {
			expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
				`review:${detail.reviewId}`,
			]);
		}, ROUTE_RENDER_WAIT);
	});
});
