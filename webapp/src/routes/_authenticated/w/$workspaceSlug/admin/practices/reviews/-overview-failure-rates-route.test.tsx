import { screen, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { server } from "@/mocks/server";
import { reviewRangeStart } from "@/modules/reviews/history/overview/review-range";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import { OVERVIEW, rangeOverview, serveAttention } from "./-overview-attention-server";

beforeAll(
	async () => loadRouteCode("/w/acme/admin/practices/reviews/overview"),
	ROUTE_RENDER_WAIT.timeout,
);

// jsdom needs an IntersectionObserver stub for paged lists.
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

describe("the overview's failure rates", () => {
	/** The week alone fails far more: were any figure to read it, it would show. */
	const busyWeek = {
		...rangeOverview,
		reviews: { ...rangeOverview.reviews, failed: 40 },
	};

	it("counts the failed reviews on the Reviews tile over the range, plain at any share", async () => {
		const { overviewReads } = serveAttention(busyWeek);
		renderRouteAtWithRouter(`${OVERVIEW}?range=30d`);

		const link = await screen.findByRole(
			"link",
			{ name: "6% failed, 5 of 85 finished reviews" },
			ROUTE_RENDER_WAIT,
		);
		const item = link.closest<HTMLElement>("[data-tone]");
		expect(item?.dataset.tone).toBe("secondary");
		expect(item?.querySelector(".text-warning, .text-destructive")).toBeNull();
		expect(item?.textContent).toBe("6% failed");
		// No read of a fixed week.
		const weekStart = reviewRangeStart(
			// oxlint-disable-next-line no-restricted-properties -- the route would read its week against the wall clock.
			Date.now(),
			"7d",
		).getTime();
		expect(overviewReads.some((from) => Date.parse(from) === weekStart)).toBe(false);
	});

	it("labels a withheld figure and gives no share over it", async () => {
		serveAttention();
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews/overview", () =>
				HttpResponse.json({
					...rangeOverview,
					reviews: { ...rangeOverview.reviews, failed: null },
					feedback: null,
				}),
			),
		);
		renderRouteAtWithRouter(`${OVERVIEW}?range=30d`);

		const delivery = await screen.findByRole("list", { name: "Delivery" }, ROUTE_RENDER_WAIT);
		const card = within(delivery).getByRole("region", { name: "Delivered by tool" });
		await within(card).findByText("Not shown", undefined, ROUTE_RENDER_WAIT);
		const stages = screen.getByRole("list", { name: "Stages" });
		expect(stages.textContent).toMatch(/failed[^:]*: Not shown/u);
		expect(screen.queryByText(/% failed/u)).toBeNull();
	});
});
