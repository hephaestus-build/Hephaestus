import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";

import {
	busyReviewQueue,
	reviewDetailQueued,
	reviewQueueHead,
	workspacePractices,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";
import { reviewHandlers } from "./admin/practices/reviews/-reviews-server";

beforeAll(
	async () => loadRouteCode("/w/acme/overview", "/w/acme/practices"),
	ROUTE_RENDER_WAIT.timeout,
);

beforeEach(() => {
	server.use(
		http.get("*/user", () => HttpResponse.json({ ...currentUser, appRole: "APP_USER" })),
		http.get("*/workspaces/acme/conversation", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: false })]),
		),
		...workspaceHandlers(),
	);
});

it("refuses a member before requesting any admin overview reads", async () => {
	const read = vi.fn(() => new HttpResponse(null, { status: 403 }));
	server.use(
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/overview", read),
		http.get("*/workspaces/acme/practices/reviews/overview", read),
		http.get("*/workspaces/acme/practices/reviews/queue", read),
		http.get("*/workspaces/acme/llm/usage", read),
		http.get("*/workspaces/acme/connections/catalog", read),
	);
	const { router } = renderRouteAtWithRouter("/w/acme/overview");
	await waitFor(
		() => expect(router.state.location.pathname).toBe("/w/acme/work"),
		ROUTE_RENDER_WAIT,
	);
	expect(read).not.toHaveBeenCalled();
});

it("keeps a known connection fault when another read fails", async () => {
	server.use(
		http.get(
			"*/workspaces/acme/practices/reviews/overview",
			() => new HttpResponse(null, { status: 503 }),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get("*/workspaces/acme/overview", () =>
			HttpResponse.json({
				checkedAt: "2026-12-28T08:02:00Z",
				feedback: { paused: true, automatic: true, onRequest: false, workCopyEnabled: true },
				integrations: {
					connected: [],
					faults: [
						{
							tool: "GITHUB",
							cause: "PROVIDER_SUSPENDED",
							action: "RESTORE_AT_PROVIDER",
							openedAt: "2026-12-27T13:05:00Z",
						},
					],
				},
			}),
		),
	);
	renderRouteAtWithRouter("/w/acme/overview");
	const link = await screen.findByText("Open GitHub", undefined, ROUTE_RENDER_WAIT);
	expect(link.closest("a")?.getAttribute("href")).toBe("/w/acme/admin/integrations/scm");
	expect(screen.getByText("Feedback outside Hephaestus is stopped.")).not.toBeNull();
	await screen.findByText("We could not load review activity", undefined, ROUTE_RENDER_WAIT);
	await screen.findByText("We could not load practice activity", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("region", { name: "The queue" })).not.toBeNull();
	expect(screen.queryByText("Nothing needs an admin")).toBeNull();
});

it("returns to the selected Overview range when an admin closes a queue review", async () => {
	const review = reviewDetailQueued;
	server.use(
		http.get("*/workspaces/acme/practices/reviews/queue", () =>
			HttpResponse.json({
				...busyReviewQueue,
				head: [{ ...reviewQueueHead.runningLong, reviewId: review.id, item: review.item }],
			}),
		),
		http.get(`*/workspaces/acme/practices/reviews/${review.id}`, () => HttpResponse.json(review)),
		http.get(`*/workspaces/acme/practices/reviews/${review.id}/feedback-checks`, () =>
			HttpResponse.json([]),
		),
		...reviewHandlers(),
	);
	const { router } = renderRouteAtWithRouter("/w/acme/overview?range=7d");
	const table = await screen.findByRole("table", { name: "First in the queue" }, ROUTE_RENDER_WAIT);
	await userEvent.click(within(table).getByRole("link"));
	const drawer = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe("/w/acme/overview");
	expect(router.state.location.search).toMatchObject({
		range: "7d",
		detail: `review:${review.id}`,
	});
	await userEvent.click(within(drawer).getByRole("button", { name: /^Close$/u }));
	await waitFor(() => {
		expect(screen.queryByRole("dialog")).toBeNull();
		expect(router.state.location.pathname).toBe("/w/acme/overview");
		expect(router.state.location.search).toStrictEqual({ range: "7d" });
	}, ROUTE_RENDER_WAIT);
});

it("keeps feedback figures out while the types of practices are still being checked", async () => {
	const practiceRead = deferred();
	server.use(
		http.get("*/workspaces/acme/practices", async () => {
			await practiceRead.promise;
			return HttpResponse.json(
				workspacePractices.slice(0, 1).map((practice) => ({
					...practice,
					kind: "docs.document",
				})),
			);
		}),
		...reviewHandlers(),
	);
	try {
		renderRouteAtWithRouter("/w/acme/overview");
		await screen.findByRole("list", { name: "Reviews by kind of work" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("list", { name: "Feedback by delivery" })).toBeNull();
	} finally {
		practiceRead.resolve();
	}
});
