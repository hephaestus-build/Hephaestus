import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { addDays } from "date-fns";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";

import {
	busyReviewQueue,
	practiceReviewOverview,
	reviewDetailQueued,
	reviewQueueHead,
	workspacePractices,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { reviewRangeStart } from "@/areas/reviews/admin/practice-reviews/review-range";
import { toUtcDayParam } from "@/lib/date-range-search";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";
import { reviewHandlers } from "./admin/practices/reviews/-reviews-server";

beforeAll(
	async () => loadRouteCode("/w/acme/overview", "/w/acme/overview/activity", "/w/acme/practices"),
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

it.each(["/w/acme/overview", "/w/acme/overview/activity"])(
	"refuses a member before requesting any admin reads at %s",
	async (path) => {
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
		const { router } = renderRouteAtWithRouter(path);
		await waitFor(
			() => expect(router.state.location.pathname).toBe("/w/acme/work"),
			ROUTE_RENDER_WAIT,
		);
		expect(read).not.toHaveBeenCalled();
	},
);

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
	expect(screen.getByText("Feedback outside Hephaestus is paused.")).not.toBeNull();
	await screen.findByText("We could not load review activity", undefined, ROUTE_RENDER_WAIT);

	expect(screen.getByRole("heading", { name: "Now" })).not.toBeNull();
	expect(screen.queryByText("No admin action needed")).toBeNull();
	const attention = screen.getByRole("region", { name: "Needs your attention" });
	await within(attention).findByText(/setup details/u);
	const attempts = models.mock.calls.length;
	expect(attempts).toBeGreaterThan(0);
	await userEvent.click(within(attention).getByRole("button", { name: "Refresh overview" }));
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
	const running = await screen.findByRole("list", { name: "Work queue" }, ROUTE_RENDER_WAIT);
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

it("lists the practices in use in their own order, also without a result", async () => {
	const [first, ...others] = workspacePractices.filter(({ state }) => state === "ACTIVE");
	const ordered = [
		...others,
		{ ...first, slug: "unused", currentVersion: { name: "Not yet used" } },
	];
	const practiceRead = deferred();
	server.use(
		http.get("*/workspaces/acme/practices", async () => {
			await practiceRead.promise;
			return HttpResponse.json(ordered);
		}),
		...reviewHandlers(),
	);
	try {
		renderRouteAtWithRouter("/w/acme/overview");
		await screen.findByRole("status", { name: "Loading practices…" }, ROUTE_RENDER_WAIT);
	} finally {
		practiceRead.resolve();
	}
	const list = await screen.findByRole("list", { name: "Practices" }, ROUTE_RENDER_WAIT);
	const rows = within(list)
		.getAllByRole<HTMLAnchorElement>("link")
		.map(({ href }) => new URL(href).searchParams.get("practiceSlug"));
	expect(rows.slice(0, ordered.length)).toStrictEqual(ordered.map(({ slug }) => slug));
	expect(within(list).getByText("Not yet used")).not.toBeNull();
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
	await screen.findAllByText("1 mentoring run", undefined, ROUTE_RENDER_WAIT);
	await screen.findByText("AI spend", undefined, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(reads.has("usage-true")).toBe(true), ROUTE_RENDER_WAIT);
	expect(reads.get("usage-false")).toBe(reviewRangeStart(startedAt.getTime(), "7d").toISOString());
	expect(turns).toContain(reads.get("usage-false"));
	expect(turns).toContain(reads.get("usage-true"));
	expect(reads.get("usage-true")).not.toBe(reads.get("usage-false"));
	await screen.findAllByText("1 Calibration test", undefined, ROUTE_RENDER_WAIT);
	expect(tests).not.toHaveBeenCalled();
});

it("opens delivered and withheld feedback in the selected period without fetching problems or comments", async () => {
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
	renderRouteAtWithRouter("/w/acme/overview/activity?range=7d");
	const [provider] = await screen.findAllByRole<HTMLAnchorElement>(
		"link",
		{ name: /^1 on GitHub/u },
		ROUTE_RENDER_WAIT,
	);
	const query = new URL(String(provider?.href)).searchParams;
	expect(tabs).not.toHaveBeenCalled();
	expect(query.get("location")).toBe("GITHUB");
	expect(query.get("state")).toBe("DELIVERED");
	expect(query.get("utcDates")).toBe("true");
	const held = await screen.findAllByRole<HTMLAnchorElement>("link", {
		name: /^1 withheld on GitHub/u,
	});
	for (const link of held) {
		const target = new URL(link.href).searchParams;
		expect(target.get("state")).toBe("WITHHELD");
		expect(target.get("location")).toBe("GITHUB");
		expect(target.get("from")).toBe(query.get("from"));
	}
	expect(reads.map((read) => read.get("state"))).toStrictEqual(
		expect.arrayContaining(["DELIVERED", "WITHHELD"]),
	);
	for (const read of reads) {
		expect(read.get("from")?.slice(0, 10)).toBe(query.get("from"));
	}
	expect(comments).not.toHaveBeenCalled();
});

it("retries missing timing without losing the activity chart", async () => {
	const timing = vi.fn(() => new HttpResponse(null, { status: 503 }));
	server.use(http.get("*/workspaces/acme/practices/reviews/timing", timing), ...reviewHandlers());
	renderRouteAtWithRouter("/w/acme/overview/activity?range=90d");
	await screen.findByText("We could not load review timing", undefined, ROUTE_RENDER_WAIT);
	expect(document.getElementById("results")).not.toBeNull();
	const count = timing.mock.calls.length;
	await userEvent.click(screen.getByRole("button", { name: /Retry.*review timing/iu }));
	await waitFor(() => expect(timing.mock.calls.length).toBeGreaterThan(count));
});

/** The selected days of the review list's reads. */
function reviewReads() {
	const reads: string[] = [];
	server.use(
		http.get("*/workspaces/acme/practices/reviews", ({ request }) => {
			const query = new URL(request.url).searchParams;
			reads.push(["from", "to"].map((key) => query.get(key)?.slice(0, 10)).join("/"));
			return HttpResponse.json({ content: [], page: 0, size: 5, totalElements: 0, totalPages: 0 });
		}),
		...reviewHandlers(),
	);
	return reads;
}

const lastDay = practiceReviewOverview.buckets.at(-1)?.start ?? new Date(Number.NaN);
const dayAfter = (date: Date, days: number) => toUtcDayParam(addDays(date, days));

it("opens a card's day on the Activity page and returns to the same range", async () => {
	const reads = reviewReads();
	const scroll = vi.spyOn(Element.prototype, "scrollIntoView");
	const day = dayAfter(lastDay, -2);
	const { router } = renderRouteAtWithRouter(
		`/w/acme/overview/activity?range=30d&from=${day}#reviews`,
	);
	await screen.findByRole("button", { name: "Clear selection" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(scroll.mock.contexts).toContain(document.getElementById("reviews")));
	scroll.mockRestore();
	await waitFor(() => expect(reads).toContain(`${day}/${dayAfter(lastDay, -1)}`));
	await userEvent.click(screen.getByRole("button", { name: "Later" }));
	await waitFor(() =>
		expect(router.state.location.search).toMatchObject({
			from: dayAfter(lastDay, -1),
			to: dayAfter(lastDay, -1),
		}),
	);
	await userEvent.click(screen.getByRole("link", { name: "Back to Overview" }));
	await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/overview"));
	expect(router.state.location.search).toStrictEqual({ range: "30d" });
});

it("selects the last day for today and ignores a day that is no date", async () => {
	const reads = reviewReads();
	const { router } = renderRouteAtWithRouter(
		"/w/acme/overview/activity?range=today&from=yesterday",
	);
	await userEvent.click(
		await screen.findByRole("button", { name: "Clear selection" }, ROUTE_RENDER_WAIT),
	);
	expect(reads[0]).toBe(`${dayAfter(lastDay, 0)}/${dayAfter(lastDay, 1)}`);
	await waitFor(() => expect(router.state.location.search).toStrictEqual({ range: "7d" }));
	expect(screen.queryByRole("button", { name: "Clear selection" })).toBeNull();
});

it("keeps the reviews when AI usage cannot be read", async () => {
	server.use(
		http.get("*/workspaces/acme/llm/usage/period", () => new HttpResponse(null, { status: 503 })),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/overview");
	const cards = await screen.findByRole("heading", { name: "Reviews" }, ROUTE_RENDER_WAIT);
	expect(cards).not.toBeNull();
	await screen.findByText("We could not load AI usage", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("heading", { name: "Mentoring" })).not.toBeNull();
});
