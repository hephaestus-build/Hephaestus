import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { countReviewFeedbackByReasonOptions } from "@/api/@tanstack/react-query.gen";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { expectPendingRetry } from "@/test/read-retry";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import { OVERVIEW, rangeOverview, serveAttention } from "./-overview-attention-server";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme/admin/practices/reviews",
			"/w/acme/admin/practices/reviews/overview",
			"/w/acme/admin/practices/reviews/feedback",
			"/w/acme/admin/practices/reviews/results",
			"/w/acme/admin/practices/reviews/problems",
		),
	ROUTE_RENDER_WAIT.timeout,
);

// jsdom needs an IntersectionObserver stub for paged lists.
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

function holdDeliveryRetry() {
	const held = deferred();
	let delivered = 0;
	let partlyDelivered = 0;
	server.use(
		http.get("*/workspaces/acme/practices/reviews/feedback/locations", async ({ request }) => {
			if (new URL(request.url).searchParams.has("partlyDelivered")) {
				partlyDelivered += 1;
				return HttpResponse.json([]);
			}
			delivered += 1;
			if (delivered === 1) {
				return HttpResponse.json({ status: 503 }, { status: 503 });
			}
			await held.promise;
			return HttpResponse.json([]);
		}),
	);
	return {
		readCount: () => delivered,
		partlyDeliveredCount: () => partlyDelivered,
		finish: held.resolve,
	};
}

it("keeps delivery Retry focused and reads only the failed breakdown again", async () => {
	serveAttention();
	const read = holdDeliveryRetry();
	renderRouteAtWithRouter(OVERVIEW);
	const region = await screen.findByRole(
		"region",
		{ name: "Delivered and withheld" },
		ROUTE_RENDER_WAIT,
	);
	const retry = await within(region).findByRole("button", { name: "Retry" });
	try {
		await expectPendingRetry(retry, read.readCount);
		expect(read.partlyDeliveredCount()).toBe(1);
	} finally {
		read.finish();
	}
	await waitFor(() => expect(retry.isConnected).toBe(false));
});

function serveWithheldDelivery() {
	serveAttention();
	server.use(
		http.get("*/workspaces/acme/practices/reviews/overview", () =>
			HttpResponse.json({
				...rangeOverview,
				feedback: { ...rangeOverview.feedback, delivered: null },
			}),
		),
		http.get("*/workspaces/acme/practices/reviews/feedback/locations", ({ request }) =>
			HttpResponse.json(
				new URL(request.url).searchParams.has("partlyDelivered")
					? []
					: [{ reason: "GITHUB", description: "On GitHub", count: 1 }],
			),
		),
	);
}

it("uses the overview's withheld delivery count even when the location read returns a count", async () => {
	serveWithheldDelivery();
	renderRouteAtWithRouter(`${OVERVIEW}?range=30d`);
	const card = within(
		await screen.findByRole("region", { name: "Delivered and withheld" }, ROUTE_RENDER_WAIT),
	);
	await waitFor(() => {
		expect(card.getByText("Delivered").nextElementSibling?.textContent).toBe("Not shown");
		expect(card.queryByRole("table", { name: "Delivered" })).toBeNull();
	});
});

function holdAllTimeOverview() {
	serveAttention();
	const overview = deferred();
	server.use(
		http.get("*/workspaces/acme/practices/reviews/overview", async ({ request }) => {
			if (new URL(request.url).searchParams.has("allTime")) {
				await overview.promise;
			}
			return HttpResponse.json(rangeOverview);
		}),
		http.get("*/workspaces/acme/practices/reviews/feedback/reasons", ({ request }) =>
			HttpResponse.json([
				{
					reason: "ITEM_MERGED",
					description: "Work merged",
					count: new URL(request.url).searchParams.has("from") ? 30 : 35,
				},
			]),
		),
	);
	return overview.resolve;
}

it("waits for the selected range's overview before showing its feedback reasons", async () => {
	const finishOverview = holdAllTimeOverview();
	const { queryClient } = renderRouteAtWithRouter(`${OVERVIEW}?range=30d`);
	const card = within(
		await screen.findByRole("region", { name: "Delivered and withheld" }, ROUTE_RENDER_WAIT),
	);
	await card.findByRole("link", { name: "30, The work moved on" });
	try {
		await userEvent.click(screen.getByRole("radio", { name: "All time" }));
		const { queryKey } = countReviewFeedbackByReasonOptions({
			path: { workspaceSlug: "acme" },
			query: { from: undefined, to: undefined, state: ["WITHHELD"] },
		});
		await waitFor(() => expect(queryClient.getQueryState(queryKey)?.status).toBe("success"));
		await waitFor(() =>
			expect(card.queryByRole("table", { name: "Withheld by reason" })).toBeNull(),
		);
	} finally {
		finishOverview();
	}
	await card.findByRole("link", { name: "35, The work moved on" });
});

/**
 * The overview's figures are real links: a click puts the filter into the list's URL, so the
 * browser's back returns to the overview and the address can be shared.
 */
describe("the overview's figures open the lists filtered to them", () => {
	it("links the practice totals and individual counts to their observations and feedback", async () => {
		serveAttention();
		renderRouteAtWithRouter(`${OVERVIEW}?range=30d`);
		const totalRow = await screen.findByRole("row", { name: /All practices/u }, ROUTE_RENDER_WAIT);
		const rows = within(screen.getByRole("table", { name: "Practices by priority" }));
		const totals = within(totalRow);
		const period = new URL(
			String(totals.getByRole("link", { name: /not met$/u }).getAttribute("href")),
			"http://localhost",
		);
		expect(period.pathname).toBe("/w/acme/admin/practices/reviews/results");
		expect(period.searchParams.get("outcome")).toBe("NOT_MET");
		expect(period.searchParams.get("from")).toMatch(/^\d{4}-\d{2}-\d{2}$/u);
		expect(period.searchParams.has("practiceSlug")).toBe(false);

		const practice = within(rows.getByRole("row", { name: /Thin controllers/u }));
		const delivered = practice.getByRole("link", { name: /feedback delivered$/u });
		const feedback = new URL(String(delivered.getAttribute("href")), "http://localhost");
		expect(feedback.pathname).toBe("/w/acme/admin/practices/reviews/feedback");
		expect(feedback.searchParams.get("state")).toBe("DELIVERED");
		expect(feedback.searchParams.get("from")).toBe(period.searchParams.get("from"));
		expect(feedback.searchParams.has("practiceSlug")).toBe(true);
	});

	it("opens the Feedback table filtered to a Feedback tile count over the range, and back", async () => {
		serveAttention();
		const { router } = renderRouteAtWithRouter(`${OVERVIEW}?range=30d`);

		const legend = await screen.findByRole(
			"list",
			{ name: "Feedback by delivery" },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(within(legend).getByRole("link", { name: "60 delivered" }));
		await waitFor(() =>
			expect(router.state.location.pathname).toBe("/w/acme/admin/practices/reviews/feedback"),
		);
		expect(router.state.location.search).toMatchObject({ state: "DELIVERED" });
		expect(router.state.location.search).toHaveProperty("from");

		router.history.back();
		await waitFor(() => expect(router.state.location.pathname).toBe(OVERVIEW));
		await screen.findByRole("list", { name: "Feedback by delivery" }, ROUTE_RENDER_WAIT);
	});

	it("opens the Reviews table filtered to what the queue counts from See all", async () => {
		serveAttention();
		const { router } = renderRouteAtWithRouter(`${OVERVIEW}?range=30d`);

		await userEvent.click(await screen.findByRole("link", { name: "See all" }, ROUTE_RENDER_WAIT));
		await waitFor(() =>
			expect(router.state.location.pathname).toBe("/w/acme/admin/practices/reviews"),
		);
		expect(router.state.location.search).toMatchObject({ status: ["RUNNING", "QUEUED"] });
	});

	it("opens all time with no first day, and its figures' lists with no date filter", async () => {
		const { overviewReads } = serveAttention();
		const { router } = renderRouteAtWithRouter(`${OVERVIEW}?range=all`);

		const allTime = await screen.findByRole("radio", { name: "All time" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(allTime.getAttribute("aria-checked")).toBe("true"));
		// All time asks for no first day, and reads no period before it.
		await waitFor(() => expect(overviewReads.length).toBeGreaterThan(0));
		expect(overviewReads.every((from) => from === "")).toBe(true);

		// So a figure's list has no date filter either, and holds exactly the rows it counts.
		const legend = await screen.findByRole(
			"list",
			{ name: "Feedback by delivery" },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(within(legend).getByRole("link", { name: /^\d+ delivered$/u }));
		await waitFor(() =>
			expect(router.state.location.pathname).toBe("/w/acme/admin/practices/reviews/feedback"),
		);
		expect(router.state.location.search).toMatchObject({ state: "DELIVERED" });
		expect(router.state.location.search).not.toHaveProperty("from");
		expect(router.state.location.search).not.toHaveProperty("to");
	});
});

/**
 * The lists have their own dates, so a tab link does not carry the overview's range. The range is
 * remembered while the browser tab is open instead, and the overview restores it on return.
 */
describe("the overview's range across the tabs", () => {
	it("restores the chosen range on return from a list, unless the address names one", async () => {
		serveAttention();
		const { router } = renderRouteAtWithRouter(OVERVIEW);

		await userEvent.click(
			await screen.findByRole("radio", { name: "All time" }, ROUTE_RENDER_WAIT),
		);
		const tabs = screen.getByRole("navigation", { name: "Reviews" });
		await userEvent.click(within(tabs).getByRole("link", { name: /^All reviews/u }));
		await waitFor(() =>
			expect(router.state.location.pathname).toBe("/w/acme/admin/practices/reviews"),
		);
		expect(router.state.location.search).not.toHaveProperty("range");

		await userEvent.click(within(tabs).getByRole("link", { name: /^Overview/u }));
		await waitFor(() => expect(router.state.location.pathname).toBe(OVERVIEW));
		await waitFor(
			() => expect(router.state.location.search).toMatchObject({ range: "all" }),
			ROUTE_RENDER_WAIT,
		);
		const allTime = await screen.findByRole("radio", { name: "All time" }, ROUTE_RENDER_WAIT);
		expect(allTime.getAttribute("aria-checked")).toBe("true");

		// An address that names a range wins over the remembered one, and is remembered in turn.
		router.history.push(`${OVERVIEW}?range=7d`);
		await waitFor(
			() =>
				expect(screen.getByRole("radio", { name: "7 days" }).getAttribute("aria-checked")).toBe(
					"true",
				),
			ROUTE_RENDER_WAIT,
		);
		router.history.push("/w/acme/admin/practices/reviews");
		await waitFor(() =>
			expect(router.state.location.pathname).toBe("/w/acme/admin/practices/reviews"),
		);
		router.history.push(OVERVIEW);
		await waitFor(
			() => expect(router.state.location.search).toMatchObject({ range: "7d" }),
			ROUTE_RENDER_WAIT,
		);
	});
});
