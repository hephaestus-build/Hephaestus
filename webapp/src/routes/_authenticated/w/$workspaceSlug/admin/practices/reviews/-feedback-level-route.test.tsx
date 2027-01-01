import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, describe, expect, it } from "vitest";

import {
	awaitingApprovalFeedbackDetail,
	feedbackDetail,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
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
	it("names each check it was written from, and whether one problem of it or the whole", async () => {
		const detail = feedbackDetail("77777777-6666-6666-6666-666666666666");
		const [basis] = detail.basis;
		assert(basis !== undefined);
		assert(basis.problemId !== null);
		const { summary } = basis.check;
		assert(summary !== null);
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

		const list = await screen.findByRole("list", { name: "Based on" }, ROUTE_RENDER_WAIT);
		const entries = within(list).getAllByRole("listitem");
		expect(entries).toHaveLength(detail.basis.length);
		const [first] = entries;
		assert(first);
		expect(first.textContent).toContain(`${basis.check.practiceName} · One problem of this check`);
		// Each basis opens in the feedback's place: its check, and the problem it rests on.
		const problemLink = within(first).getByRole("link", {
			name: `One problem of this check: ${summary}`,
		});
		expect(problemLink.getAttribute("href")).toContain(`problem:${basis.problemId}`);
		await userEvent.click(within(first).getByRole("link", { name: summary }));
		await screen.findByRole("dialog", { name: summary }, ROUTE_RENDER_WAIT);
		expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
			`check:${basis.checkId}`,
		]);
	});

	it("says that personal checks are not listed when the server names none", async () => {
		const detail = {
			...feedbackDetail("77777777-6666-6666-6666-666666666666"),
			basis: [],
			checkCount: 0,
		};
		server.use(
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () =>
				HttpResponse.json(detail),
			),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter(
			`/w/acme/admin/practices/reviews/feedback?detail=feedback:${detail.id}`,
		);

		await screen.findByText(/No checks listed/u, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("list", { name: "Based on" })).toBeNull();
	});
});
