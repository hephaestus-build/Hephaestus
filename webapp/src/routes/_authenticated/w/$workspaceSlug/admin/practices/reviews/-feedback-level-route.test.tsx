import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, describe, expect, it } from "vitest";

import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { awaitingApprovalFeedbackDetail, feedbackDetail } from "@/mocks/fixtures/review-records";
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

const FEEDBACK_ID = awaitingApprovalFeedbackDetail.id;

/** The level opened by its URL over the list it belongs to, as a shared link opens it. */
const FEEDBACK_LEVEL = `/w/acme/admin/practices/reviews/feedback?detail=feedback:${FEEDBACK_ID}`;

/** Approve first has ended, so a row stored in its state is shown with no way to decide it. */
describe("feedback stored while it awaited approval", () => {
	it("shows what it holds and offers no decision", async () => {
		server.use(
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () =>
				HttpResponse.json(awaitingApprovalFeedbackDetail),
			),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter(FEEDBACK_LEVEL);

		await screen.findAllByText(
			/It waited for a workspace admin to approve it/u,
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("button", { name: "Approve for delivery" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Reject feedback" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Approve after all" })).toBeNull();
	});
});

describe("what feedback is based on", () => {
	it("names what the review found, and opens the review in the feedback's place", async () => {
		const detail = feedbackDetail("77777777-6666-6666-6666-666666666666");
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
