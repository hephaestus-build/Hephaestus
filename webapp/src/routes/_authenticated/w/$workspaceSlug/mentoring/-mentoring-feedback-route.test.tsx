import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it } from "vitest";

import type { FeedbackSettings, MentoringDeliverySummary } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const page = "/w/acme/mentoring";
const api = "*/workspaces/acme";

beforeAll(async () => loadRouteCode(page), ROUTE_RENDER_WAIT.timeout);

it("stops and starts new feedback while delivery counts stay available", async () => {
	let settings: FeedbackSettings = { etag: '"3"', deliveryStatus: "ACTIVE" };
	const writes: [string | null, FeedbackSettings["deliveryStatus"]][] = [];
	const summary: Wire<MentoringDeliverySummary> = {
		from: "2026-10-13T00:00:00Z",
		to: "2026-10-20T00:00:00Z",
		sent: 5,
		withheld: null,
		openFailures: [{ count: 2, description: "Comment delivery failed", reason: "DELIVERY_FAILED" }],
	};
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(`${api}/feedback-settings`, () => HttpResponse.json(settings)),
		http.get(`${api}/practices`, () => HttpResponse.json([])),
		http.get(`${api}/practices/reviews/feedback/delivery-summary`, () =>
			HttpResponse.json(summary),
		),
		http.get(`${api}/practices/reviews/feedback/comments`, () =>
			HttpResponse.json({
				content: [],
				page: 0,
				size: 25,
				totalElements: 0,
				totalPages: 0,
			}),
		),
		http.patch<never, Pick<FeedbackSettings, "deliveryStatus">>(
			`${api}/feedback-settings`,
			async ({ request }) => {
				const { deliveryStatus } = await request.json();
				writes.push([request.headers.get("If-Match"), deliveryStatus]);
				settings = { etag: `"${3 + writes.length}"`, deliveryStatus };
				return HttpResponse.json(settings);
			},
		),
	);
	const user = userEvent.setup();
	renderRouteAt(page);

	await user.click(
		await screen.findByRole("button", { name: "Stop sending feedback" }, ROUTE_RENDER_WAIT),
	);
	await user.click(await screen.findByRole("button", { name: "Start again" }, ROUTE_RENDER_WAIT));
	await screen.findByRole("button", { name: "Stop sending feedback" }, ROUTE_RENDER_WAIT);
	expect(writes).toEqual([
		['"3"', "PAUSED"],
		['"4"', "ACTIVE"],
	]);
	await screen.findByText(/5 sent, fewer than 5 not sent/u, {}, ROUTE_RENDER_WAIT);
});
