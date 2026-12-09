import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, assert, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import type { ReviewFileCoverage, ReviewPair } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { reviewResults, reviews } from "@/components/admin/practice-reviews/fixtures";
import { stackInSearch } from "@/components/layout/detail-drawer/detail-stack";
import { server } from "@/mocks/server";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { apiPathOf } from "@/test/api-path";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/w/acme/admin/practices/reviews"), ROUTE_RENDER_WAIT.timeout);

const REVIEWS = "/w/acme/admin/practices/reviews";
const COVERAGE_PATH = "*/workspaces/:workspaceSlug/practices/reviews/:reviewId/coverage";

const requested: URL[] = [];
const record = ({ request }: { request: Request }) => {
	requested.push(new URL(request.url));
};

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	requested.length = 0;
	server.events.on("request:start", record);
	server.use(
		...reviewHandlers(),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
	);
});

afterEach(() => {
	server.events.removeListener("request:start", record);
});

const pair = (practiceSlug: string, resultId: string | null): ReviewPair => ({
	practiceSlug,
	status: "JUDGED",
	reason: null,
	resultId,
});

const COUNTS = { listed: 0, notReviewed: 0, reused: 0, reviewed: 1, withheld: 0 };

function coverageOf(reviewId: string, resultId: string): ReviewFileCoverage {
	return {
		reviewId,
		status: "COMPLETED",
		contentState: "SHOWN",
		practices: [
			{
				practiceSlug: "license",
				practiceName: "The repository states its license",
				level: "ITEM",
				item: pair("license", resultId),
				counts: COUNTS,
			},
			{
				practiceSlug: "tests",
				practiceName: "Tests cover the change",
				level: "MEMBER",
				item: null,
				counts: COUNTS,
			},
		],
		files: [{ path: "src/review/pipeline.ts", pairs: [pair("tests", null)] }],
		fileCount: 1,
		truncated: false,
		excluded: [],
		excludedCount: 0,
		excludedTruncated: false,
	};
}

describe("the files a review covered, on its sheet", () => {
	it("asks for the open review's coverage, shows its files, and opens an observation over it", async () => {
		const [review] = reviews;
		const [result] = reviewResults;
		assert(review);
		assert(result);
		server.use(
			http.get(COVERAGE_PATH, ({ params }) =>
				HttpResponse.json(coverageOf(String(params.reviewId), result.id)),
			),
		);
		const { router } = renderRouteAtWithRouter(`${REVIEWS}?detail=review:${review.id}`);

		const sheet = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		await within(sheet).findByRole("tree", { name: "Per file" }, ROUTE_RENDER_WAIT);
		within(sheet).getByRole("treeitem", { name: "src" });
		const coverageReads = requested.filter((url) => apiPathOf(url).endsWith("/coverage"));
		expect(coverageReads.map(apiPathOf)).toStrictEqual([
			`/workspaces/acme/practices/reviews/${review.id}/coverage`,
		]);

		await userEvent.click(
			within(sheet).getByRole("link", { name: "The repository states its license" }),
		);
		await waitFor(
			() =>
				expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
					`review:${review.id}`,
					`result:${result.id}`,
				]),
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe(REVIEWS);
	});

	it("says it could not load the files when the review is not one the reader may read", async () => {
		const [review] = reviews;
		assert(review);
		server.use(
			http.get(COVERAGE_PATH, () =>
				HttpResponse.json(
					{ type: "about:blank", title: "Not Found", status: 404 },
					{ status: 404, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAtWithRouter(`${REVIEWS}?detail=review:${review.id}`);

		const sheet = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		// The route answers a review the reader may not read as it answers an unknown one.
		await within(sheet).findByText(
			"We could not find the files this review covered",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(within(sheet).queryByRole("tree")).toBeNull();
	});
});
