import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";

import {
	busyReviewQueue,
	reviewDetailQueued,
	reviewQueueHead,
	workspacePractices,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { reviewRangeStart } from "@/areas/reviews/admin/practice-reviews/review-range";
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
		http.get("*/workspaces/acme/overview/mentoring", () =>
			HttpResponse.json({
				asOf: new Date(),
				turns: 1,
				knownParticipants: 1,

				testDays: [],
				days: [],
				active: [],
			}),
		),
		http.get("*/workspaces/acme/practice-trials/comparisons/active", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/llm/usage", () => HttpResponse.json(usageReport())),
		http.get("*/workspaces/acme/llm/usage/period", () =>
			HttpResponse.json({
				from: new Date(),
				to: new Date(),
				partialHistory: false,
				totals: [],
				models: [],
			}),
		),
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
		http.get("*/workspaces/acme/practices/reviews/tab-counts", read),
		http.get("*/workspaces/acme/practices/reviews/queue", read),
		http.get("*/workspaces/acme/llm/usage/period", read),
		http.get("*/workspaces/acme/llm/usage", read),
		http.get("*/workspaces/acme/overview/mentoring", read),
		http.get("*/workspaces/acme/practice-trials/comparisons/active", read),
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
	const models = vi.fn(() => new HttpResponse(null, { status: 503 }));
	server.use(
		http.get("*/workspaces/acme/model-assignments", models),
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

	expect(screen.getByRole("heading", { name: "Now" })).not.toBeNull();
	expect(screen.queryByText("Nothing needs an admin")).toBeNull();
	const attention = screen.getByRole("region", { name: "Needs your attention" });
	await within(attention).findByText(/setup details/u);
	const attempts = models.mock.calls.length;
	expect(attempts).toBeGreaterThan(0);
	await userEvent.click(within(attention).getByRole("button", { name: "Try again" }));
	await waitFor(() => expect(models.mock.calls.length).toBeGreaterThan(attempts));
});

it("returns to the selected Overview range when an admin closes a queue review", async () => {
	const review = reviewDetailQueued;
	let profile: string | null = null;
	server.use(
		http.get("*/workspaces/acme/practices/reviews/queue", ({ request }) => {
			profile = new URL(request.url).searchParams.get("profile");
			return HttpResponse.json({
				...busyReviewQueue,
				head: [{ ...reviewQueueHead.runningLong, reviewId: review.id, item: review.item }],
			});
		}),
		http.get(`*/workspaces/acme/practices/reviews/${review.id}`, () => HttpResponse.json(review)),
		http.get(`*/workspaces/acme/practices/reviews/${review.id}/feedback-checks`, () =>
			HttpResponse.json([]),
		),
		...reviewHandlers(),
	);
	const { router } = renderRouteAtWithRouter("/w/acme/overview?range=7d");
	const running = await screen.findByRole(
		"list",
		{ name: "running operations" },
		ROUTE_RENDER_WAIT,
	);
	expect(profile).toBe("true");
	await userEvent.click(within(running).getByRole("link"));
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

it("shows past feedback after confirming that current practices only record results", async () => {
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
	await screen.findByRole("list", { name: "Feedback by delivery" }, ROUTE_RENDER_WAIT);
});

it("reads the same period for turns and spend and shows test counts without loading saved work", async () => {
	const comparisonId = "671e5035-3280-42fd-8775-9fa346d39be9";
	const startedAt = new Date();
	const reads = new Map<string, string | null>();
	const turns = new Set<string | null>();
	const tests = vi.fn(() => HttpResponse.json({}));
	server.use(
		http.get("*/workspaces/acme/overview/mentoring", ({ request }) => {
			const params = new URL(request.url).searchParams;
			const from = params.get("from");
			turns.add(from);
			return HttpResponse.json({
				asOf: startedAt,
				turns: 1,
				knownParticipants: 1,

				testDays: [],
				days: [],
				active: [
					{
						operation: "TURN",
						state: "LEASED",
						attempt: 1,
						participant: "Lee Park",
						since: startedAt,
					},
				],
			});
		}),
		http.get("*/workspaces/acme/llm/usage/period", ({ request }) => {
			const params = new URL(request.url).searchParams;
			reads.set(`usage-${String(params.has("to"))}`, params.get("from"));
			return HttpResponse.json({
				from: startedAt,
				to: startedAt,
				partialHistory: false,
				models: [],
				totals: [],
			});
		}),
		http.get("*/workspaces/acme/practice-trials/comparisons/active", () =>
			HttpResponse.json([
				{ comparisonId, startedAt, running: true, tests: [{ state: "RUNNING", startedAt }] },
			]),
		),
		http.get(`*/workspaces/acme/practice-trials/comparisons/${comparisonId}`, tests),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/overview?range=7d");
	await screen.findByText("Lee Park", undefined, ROUTE_RENDER_WAIT);
	await screen.findByText("No usage recorded.", undefined, ROUTE_RENDER_WAIT);
	expect(reads.get("usage-false")).toBe(reviewRangeStart(startedAt.getTime(), "7d").toISOString());
	expect(turns).toContain(reads.get("usage-false"));
	expect(turns).toContain(reads.get("usage-true"));
	expect(reads.get("usage-true")).not.toBe(reads.get("usage-false"));
	await screen.findByText("0 of 1 tests completed", undefined, ROUTE_RENDER_WAIT);
	expect(tests).not.toHaveBeenCalled();
});

it("opens deliveries in the selected period without fetching problems or comments", async () => {
	const reads: URLSearchParams[] = [];
	const tabs = vi.fn(() => HttpResponse.json({}));
	const comments = vi.fn(() => HttpResponse.json({ content: [] }));
	server.use(
		http.get("*/workspaces/acme/practices", () => HttpResponse.json(workspacePractices)),
		http.get("*/workspaces/acme/practices/reviews/feedback/locations", ({ request }) => {
			reads.push(new URL(request.url).searchParams);
			return HttpResponse.json([{ reason: "GITHUB", count: 1, description: "On GitHub" }]);
		}),
		http.get("*/workspaces/acme/practices/reviews/feedback", comments),
		http.get("*/workspaces/acme/practices/reviews/tab-counts", tabs),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/overview?range=7d");
	const provider = await screen.findByRole<HTMLAnchorElement>(
		"link",
		{ name: "1 GitHub delivered" },
		ROUTE_RENDER_WAIT,
	);
	const query = new URL(provider.href).searchParams;
	expect(tabs).not.toHaveBeenCalled();
	expect(query.get("location")).toBe("GITHUB");
	expect(query.get("state")).toBe("DELIVERED");
	expect(query.get("utcDates")).toBe("true");
	expect(reads.some((read) => read.get("state") === "DELIVERED")).toBe(true);
	for (const read of reads) {
		expect(read.get("from")?.slice(0, 10)).toBe(query.get("from"));
	}
	expect(comments).not.toHaveBeenCalled();
});
