import type { QueryClient, QueryKey } from "@tanstack/react-query";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import {
	getReviewQueryKey,
	getReviewReportQueryKey,
	listReviewReportItemsInfiniteQueryKey,
	listReviewReportProblemsInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import {
	adminHandlers,
	ITEMS_PAGE,
	PROBLEMS,
	REVIEW_ID,
	reviewIn,
	wireReport,
} from "./-report-server";

const REPORT = `/w/acme/admin/practices/reviews/${REVIEW_ID}/report`;
beforeAll(async () => loadRouteCode(REPORT), ROUTE_RENDER_WAIT.timeout);
const path = { workspaceSlug: "acme", reviewId: REVIEW_ID };
const PROBLEM = "A failed upload is logged and then ignored.";
type Read = "detail" | "report" | "items" | "problems";
const keys: Record<Read, QueryKey> = {
	detail: getReviewQueryKey({ path }),
	report: getReviewReportQueryKey({ path }),
	items: listReviewReportItemsInfiniteQueryKey({ path, query: { size: 50, status: undefined } }),
	problems: listReviewReportProblemsInfiniteQueryKey({
		path,
		query: { size: 50, baselineState: undefined },
	}),
};
function serve() {
	const status: Record<Read, number> = {
		detail: 200,
		report: 200,
		items: 200,
		problems: 200,
	};
	const reads: Record<Read, number> = { detail: 0, report: 0, items: 0, problems: 0 };
	const respond = (kind: Read, body: Parameters<typeof HttpResponse.json>[0]) => {
		reads[kind] += 1;
		return status[kind] === 200
			? HttpResponse.json(body)
			: HttpResponse.json({ status: status[kind] }, { status: status[kind] });
	};
	server.use(
		...adminHandlers(),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId", () =>
			respond("detail", reviewIn("COMPLETE")),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report", () =>
			respond("report", wireReport(reviewIn("COMPLETE"))),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/items", () =>
			respond("items", ITEMS_PAGE),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/problems", () =>
			respond("problems", { content: PROBLEMS }),
		),
	);
	return { status, reads };
}
async function refresh(client: QueryClient, kind: Read) {
	await act(async () => {
		await client.refetchQueries({ queryKey: keys[kind], exact: true });
	});
}

describe("report read ownership", () => {
	it.each(["detail", "report"] as const)(
		"retains a readable %s after 503, withdraws on refusal and requires a fresh permitted read",
		async (kind) => {
			const { status, reads } = serve();
			const user = userEvent.setup();
			const { queryClient } = renderRouteAtWithRouter(REPORT);
			await screen.findByText(PROBLEM, undefined, ROUTE_RENDER_WAIT);
			status[kind] = 503;
			await refresh(queryClient, kind);
			await screen.findByText("The report may be out of date");
			screen.getByText(PROBLEM);
			status[kind] = 200;
			const previous = reads[kind];
			await user.click(await screen.findByRole("button", { name: "Retry" }));
			await waitFor(() => expect(screen.queryByText("The report may be out of date")).toBeNull());
			expect(reads[kind]).toBeGreaterThan(previous);
			status[kind] = 403;
			await refresh(queryClient, kind);
			await screen.findByText("You do not have access to this report");
			expect(screen.queryByText(PROBLEM)).toBeNull();
			expect(screen.queryByRole("alertdialog")).toBeNull();
			expect(screen.queryByRole("button", { name: "Export SARIF" })).toBeNull();
			status[kind] = 503;
			await refresh(queryClient, kind);
			expect(screen.queryByText(PROBLEM)).toBeNull();
			expect(screen.queryByRole("button", { name: "Export SARIF" })).toBeNull();
			status[kind] = 200;
			await user.click(await screen.findByRole("button", { name: "Retry" }));
			await screen.findByText(PROBLEM);
			screen.getByRole("button", { name: "Export SARIF" });
		},
	);

	it.each([
		{
			kind: "problems",
			tab: "Problems",
			tableName: "Problems in this review",
			warning: "Problems may be out of date",
		},
		{
			kind: "items",
			tab: "Files",
			tableName: "Files and practices",
			warning: "Files and practices may be out of date",
		},
	] as const)(
		"keeps the readable $kind list on 503 but never resurrects refused rows",
		async ({ kind, tab, tableName, warning }) => {
			const { status } = serve();
			const user = userEvent.setup();
			const { queryClient } = renderRouteAtWithRouter(REPORT);
			await screen.findByText(PROBLEM, undefined, ROUTE_RENDER_WAIT);
			await user.click(screen.getByRole("tab", { name: tab }));
			await screen.findByRole("table", { name: tableName });
			status[kind] = 503;
			await refresh(queryClient, kind);
			await screen.findByText(warning);
			screen.getByRole("table", { name: tableName });
			status[kind] = 403;
			await refresh(queryClient, kind);
			await waitFor(() => expect(screen.queryByRole("table", { name: tableName })).toBeNull());
			screen.getByRole("heading", { name: /ls1intum\/hephaestus\s*·\s*GitHub/u });
			status[kind] = 503;
			await refresh(queryClient, kind);
			expect(screen.queryByRole("table", { name: tableName })).toBeNull();
			status[kind] = 200;
			await user.click(await screen.findByRole("button", { name: "Retry" }));
			await screen.findByRole("table", { name: tableName });
		},
	);
});
