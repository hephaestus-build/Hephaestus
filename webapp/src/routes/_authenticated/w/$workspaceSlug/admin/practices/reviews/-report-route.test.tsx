import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, afterEach, describe, expect, it, vi } from "vitest";

import { getReviewQueryKey, getReviewReportQueryKey } from "@/api/@tanstack/react-query.gen";
import type { ReviewDetail, ScanReport } from "@/api/types.gen";
import { withheldReview } from "@/areas/reviews/admin/practice-reviews/fixtures";
import type { RepositoryReview } from "@/areas/reviews/admin/practice-reviews/report/fixtures";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { WITHHELD_CONTENT } from "@/areas/reviews/vocabulary/review-content-state";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { ObserverStub } from "@/test/observers";
import { holdReadRetry } from "@/test/read-retry";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import {
	adminHandlers,
	failingUntilRecovered,
	ITEMS_PAGE,
	PROBLEMS,
	REVIEW_ID,
	reviewIn,
	type WireProblem,
	wireReport,
} from "./-report-server";

const REPORT_URL = `/w/acme/admin/practices/reviews/${REVIEW_ID}/report`;

beforeAll(
	async () => loadRouteCode("/w/acme/admin/practices/reviews/problems", REPORT_URL),
	ROUTE_RENDER_WAIT.timeout,
);

interface ReportServer {
	review: () => RepositoryReview;
	report?: (review: RepositoryReview) => Wire<ScanReport>;
	problems?: (url: URL) => WireProblem[];
}

function serveReport({
	review,
	report = (current) => wireReport(current),
	problems,
}: ReportServer) {
	const reads = { detail: 0, report: 0, items: [] as URL[], problems: [] as URL[] };
	server.use(
		...adminHandlers(),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId", () => {
			reads.detail += 1;
			return HttpResponse.json(review());
		}),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report", () => {
			reads.report += 1;
			return HttpResponse.json(report(review()));
		}),
		http.get(
			"*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/items",
			({ request }) => {
				reads.items.push(new URL(request.url));
				return HttpResponse.json(ITEMS_PAGE);
			},
		),
		http.get(
			"*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/problems",
			({ request }) => {
				const url = new URL(request.url);
				reads.problems.push(url);
				const state = url.searchParams.get("baselineState");
				const all = problems?.(url) ?? PROBLEMS;
				return HttpResponse.json({
					content: state === null ? all : all.filter((entry) => entry.baselineState === state),
				});
			},
		),
	);
	return reads;
}

function figure(counts: HTMLElement, label: string): string | null | undefined {
	const term = within(counts).getByText(label, { selector: "dt" });
	return term.nextElementSibling?.textContent;
}

describe("review report route", () => {
	afterEach(() => {
		vi.restoreAllMocks();
	});

	it("reads an active review again and stops once it is terminal", async () => {
		vi.useFakeTimers({ toFake: ["setInterval", "clearInterval"] });
		try {
			let status: ReviewDetail["status"] = "RUNNING";
			const reads = serveReport({
				review: () => reviewIn(status),
			});

			renderRouteAtWithRouter(REPORT_URL);
			await screen.findByRole(
				"heading",
				{ name: /ls1intum\/hephaestus\s*·\s*GitHub/u },
				ROUTE_RENDER_WAIT,
			);
			screen.getByText(/1 practice and file pairs finished so far/u);
			expect(screen.queryByText(/%/u)).toBeNull();
			const first = reads.report;

			await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
			await vi.waitFor(() => expect(reads.report).toBeGreaterThan(first));
			screen.getByRole("heading", { name: /ls1intum\/hephaestus\s*·\s*GitHub/u });

			status = "COMPLETE";
			const beforeTerminal = reads.report;
			await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
			await vi.waitFor(() => expect(reads.report).toBeGreaterThan(beforeTerminal));
			await waitFor(() =>
				expect(screen.getByRole("button", { name: "Export SARIF" })).toHaveProperty(
					"disabled",
					false,
				),
			);

			const settled = { detail: reads.detail, report: reads.report };
			await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS * 3);
			expect({ detail: reads.detail, report: reads.report }).toStrictEqual(settled);
		} finally {
			vi.useRealTimers();
		}
	});

	it("asks for no report, problem or file of a team's review, and shows where it stands", async () => {
		const reads = serveReport({ review: () => withheldReview(reviewIn("COMPLETE"), "HIDDEN") });

		renderRouteAtWithRouter(REPORT_URL);
		await screen.findByRole("heading", { name: "Work unavailable" }, ROUTE_RENDER_WAIT);
		screen.getByText(WITHHELD_CONTENT.HIDDEN);
		expect(screen.queryByText(/4f2a9c1/u)).toBeNull();
		expect(screen.queryByRole("button", { name: "Export SARIF" })).toBeNull();
		expect({
			report: reads.report,
			items: reads.items.length,
			problems: reads.problems.length,
		}).toStrictEqual({ report: 0, items: 0, problems: 0 });
	});

	it("counts three files apart from six practice and file pairs, with new reviews separate from reuse", async () => {
		serveReport({ review: () => reviewIn("COMPLETE") });
		const user = userEvent.setup();

		renderRouteAtWithRouter(REPORT_URL);
		const counts = await screen.findByRole("region", { name: "Counts" }, ROUTE_RENDER_WAIT);
		expect(figure(counts, "Files")).toBe("3");
		expect(figure(counts, "Practice and file pairs")).toBe("6");
		expect(figure(counts, "Reviewed")).toBe("4");
		expect(figure(counts, "Withheld")).toBe("1");
		expect(figure(counts, "Not reviewed")).toBe("1");
		expect(counts.textContent).toContain(
			"Each file can be reviewed against more than one practice.",
		);

		await user.click(screen.getByRole("tab", { name: "Files" }));
		const files = await screen.findByRole("table", { name: "Files and practices" });
		const rows = within(files).getAllByRole("row").slice(1);
		const text = rows.map((row) => row.textContent);
		expect(text[2]).toContain("Withheld");
		expect(text[2]).toContain("This practice could not run because no review model was available.");
		expect(text[3]).toContain("Not reviewed");
		expect(text[3]).toContain("The review ended before this file was reviewed.");
		expect(files.textContent).not.toContain("SOMETHING_THE_PAGE_DOES_NOT_KNOW");
		expect(files.textContent).not.toContain("MODEL_UNAVAILABLE");
		expect(text[3]).toContain("Earlier evidence, not from this review");
		expect(text[4]).toContain("Removed");
	});

	it("filters problems by how they compare with the earlier review and explains absence", async () => {
		const reads = serveReport({ review: () => reviewIn("COMPLETE") });
		const user = userEvent.setup();

		renderRouteAtWithRouter(REPORT_URL);
		const table = await screen.findByRole(
			"table",
			{ name: "Problems in this review" },
			ROUTE_RENDER_WAIT,
		);
		await within(table).findByText("A failed upload is logged and then ignored.");
		expect(reads.problems.at(-1)?.searchParams.get("baselineState")).toBeNull();

		await user.click(screen.getByRole("radio", { name: "Absent (2)" }));
		await waitFor(() =>
			expect(reads.problems.at(-1)?.searchParams.get("baselineState")).toBe("ABSENT"),
		);
		const absent = await screen.findByRole("table", { name: "Problems in this review" });
		await within(absent).findByText("The upload ignores the server refusal.");
		expect(within(absent).queryByText("A failed upload is logged and then ignored.")).toBeNull();
		within(absent).getByText("Now met");
		within(absent).getByText(/That alone does not prove a fix\./u);

		await user.click(screen.getByRole("radio", { name: "Updated (0)" }));
		await screen.findByText("No problems match this filter");
		await user.click(screen.getByRole("radio", { name: "New (1)" }));
		await screen.findByText("A failed upload is logged and then ignored.");
	});

	it("opens a problem's level over Practice reviews from its row", async () => {
		vi.stubGlobal("IntersectionObserver", ObserverStub);
		server.use(...reviewHandlers());
		serveReport({ review: () => reviewIn("COMPLETE") });
		const user = userEvent.setup();

		const { router } = renderRouteAtWithRouter(REPORT_URL);
		const table = await screen.findByRole(
			"table",
			{ name: "Problems in this review" },
			ROUTE_RENDER_WAIT,
		);
		await user.click(
			await within(table).findByRole("link", {
				name: /^Open problem A failed upload is logged and then ignored\./u,
			}),
		);

		await waitFor(() =>
			expect(router.state.location.pathname).toBe("/w/acme/admin/practices/reviews/problems"),
		);
		expect(stackInSearch(router.state.location.search.detail)).toStrictEqual(["problem:p-1"]);
	});

	it.each([
		[
			"a changed review method",
			{ comparison: "METHOD_CHANGED" },
			"The review method changed. This review cannot show which problems were fixed.",
		],
		[
			"an incomplete listing",
			{
				comparison: "INCOMPLETE",
				listingComplete: false,
				removalGuard: { state: "INCOMPLETE_LISTING", previousFiles: 3, wouldRemove: 0 },
			},
			"Missing files are not counted as fixed.",
		],
	] as const)("never claims a fix after %s", async (_name, overrides, sentence) => {
		serveReport({
			review: () => reviewIn("PARTIAL", { stopReason: "BUDGET" }),
			report: (review) => ({
				...wireReport(review, overrides),
				problemChanges: { new: 0, unchanged: 0, updated: 0, absent: 0 },
			}),
			problems: () =>
				PROBLEMS.slice(0, 1).map((entry) => ({
					...entry,
					baselineState: null,
					previousProblemId: null,
				})),
		});

		renderRouteAtWithRouter(REPORT_URL);
		await screen.findByText(sentence, { exact: false }, ROUTE_RENDER_WAIT);
		screen.getByText(/These counts cover only the work it reached\./u);
		const table = await screen.findByRole("table", { name: "Problems in this review" });
		await within(table).findByText("Not compared");
		expect(screen.queryByText("Now met")).toBeNull();
	});

	it.each([
		["review", "report"],
		["report", "review"],
	] as const)(
		"withdraws the report when Retry is refused for the %s while the other read waits",
		async (refused, waiting) => {
			const review = reviewIn("COMPLETE");
			serveReport({ review: () => review });
			const { queryClient, router } = renderRouteAtWithRouter(REPORT_URL);
			const heading = { name: /ls1intum\/hephaestus\s*·\s*GitHub/u };
			await screen.findByRole("table", { name: "Problems in this review" }, ROUTE_RENDER_WAIT);

			const path = { workspaceSlug: "acme", reviewId: REVIEW_ID };
			const reviewUrl = `*/workspaces/acme/practices/reviews/${REVIEW_ID}`;
			const reads = {
				review: {
					key: getReviewQueryKey({ path }),
					url: reviewUrl,
					answer: () => HttpResponse.json(review),
				},
				report: {
					key: getReviewReportQueryKey({ path }),
					url: `${reviewUrl}/report`,
					answer: () => HttpResponse.json(wireReport(review)),
				},
			};
			const first = reads[refused];
			const second = reads[waiting];
			const denied = holdReadRetry(first.url, () =>
				HttpResponse.json({ status: 403 }, { status: 403 }),
			);
			const held = holdReadRetry(second.url, second.answer);
			await act(async () => {
				await Promise.all([
					queryClient.invalidateQueries({ queryKey: first.key }),
					queryClient.invalidateQueries({ queryKey: second.key }),
				]);
			});
			const retry = await screen.findByRole("button", { name: "Retry" });
			screen.getByRole("heading", heading);
			const user = userEvent.setup();
			retry.focus();
			try {
				await user.keyboard("{Enter}");
				await waitFor(() => expect([denied.readCount(), held.readCount()]).toStrictEqual([2, 2]));
				screen.getByRole("heading", heading);
				denied.finish();
				await waitFor(() => expect(queryClient.getQueryData(first.key)).toBeUndefined());
				expect(queryClient.getQueryState(first.key)).toMatchObject({
					status: "error",
					error: { status: 403 },
					fetchStatus: "idle",
				});
				expect(queryClient.getQueryState(second.key)?.fetchStatus).toBe("fetching");
				expect(queryClient.getQueryData(second.key)).toBeDefined();
				expect(screen.queryByRole("heading", heading)).toBeNull();
				expect(screen.queryByRole("table", { name: "Problems in this review" })).toBeNull();
				expect(screen.queryByRole("button", { name: "Export SARIF" })).toBeNull();
				screen.getByText("You do not have access to this report");
				expect(screen.getByRole("button", { name: "Retrying…" })).toBe(retry);
				expect(document.activeElement).toBe(retry);
				expect(retry.getAttribute("aria-disabled")).toBe("true");
				await user.keyboard("{Enter}");
				expect([denied.readCount(), held.readCount()]).toStrictEqual([2, 2]);
			} finally {
				denied.finish();
				held.finish();
			}
			await waitFor(() => expect(retry.isConnected).toBe(false));
			expect(screen.queryByRole("button", { name: /Retry/u })).toBeNull();
			expect(screen.queryByRole("heading", heading)).toBeNull();
			expect([denied.readCount(), held.readCount()]).toStrictEqual([2, 2]);
			const title = screen.getByRole("heading", { name: "Review report" });
			await waitFor(() => expect(document.activeElement).toBe(title));

			const other = reviewIn("COMPLETE", { id: "a0000000-0000-4000-8000-000000000001" });
			server.use(
				http.get(`*/workspaces/acme/practices/reviews/${other.id}`, () =>
					HttpResponse.json(withheldReview(other, "HIDDEN")),
				),
			);
			await act(async () => router.history.push(REPORT_URL.replace(REVIEW_ID, other.id)));
			await screen.findByRole("heading", { name: "Work unavailable" });
			const outage = vi.fn(() => HttpResponse.json({ status: 503 }, { status: 503 }));
			server.use(http.get(first.url, outage));
			await act(async () => router.history.back());
			await screen.findByText("We could not load this report", undefined, ROUTE_RENDER_WAIT);
			expect(queryClient.getQueryData(first.key)).toBeUndefined();
			expect(screen.queryByRole("heading", heading)).toBeNull();
			expect(screen.queryByRole("button", { name: "Export SARIF" })).toBeNull();
			expect(outage).toHaveBeenCalledOnce();
		},
	);

	it("says it could not load the report and loads it on retry", async () => {
		serveReport({ review: () => reviewIn("COMPLETE") });
		const report = failingUntilRecovered(wireReport(reviewIn("COMPLETE")));
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report", report.respond),
		);
		const user = userEvent.setup();

		renderRouteAtWithRouter(REPORT_URL);
		await screen.findByText("We could not load this report", undefined, ROUTE_RENDER_WAIT);
		report.recover();
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("heading", { name: /ls1intum\/hephaestus\s*·\s*GitHub/u });
	});
});

function captureDownloads() {
	const created: Blob[] = [];
	const revoked: string[] = [];
	const downloads: { name: string; href: string }[] = [];
	URL.createObjectURL = (blob: Blob) => {
		created.push(blob);
		return `blob:sarif-${created.length}`;
	};
	URL.revokeObjectURL = (url: string) => {
		revoked.push(url);
	};
	vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(function record(
		this: HTMLAnchorElement,
	) {
		downloads.push({ name: this.download, href: this.getAttribute("href") ?? "" });
	});
	return { created, revoked, downloads };
}

describe("review report SARIF export", () => {
	// jsdom needs object-URL stubs; restore them after each case.
	const originals = {
		createObjectURL: Object.getOwnPropertyDescriptor(URL, "createObjectURL"),
		revokeObjectURL: Object.getOwnPropertyDescriptor(URL, "revokeObjectURL"),
	};
	afterEach(() => {
		vi.useRealTimers();
		vi.restoreAllMocks();
		for (const [name, descriptor] of Object.entries(originals)) {
			Reflect.deleteProperty(URL, name);
			if (descriptor !== undefined) {
				Object.defineProperty(URL, name, descriptor);
			}
		}
	});

	it("downloads the file the server names and releases its address", async () => {
		serveReport({ review: () => reviewIn("COMPLETE") });
		const exports: string[] = [];
		server.use(
			http.get(
				"*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/sarif",
				({ request }) => {
					exports.push(request.url);
					return new HttpResponse('{"version":"2.1.0"}', {
						headers: {
							"Content-Type": "application/sarif+json",
							"Content-Disposition": `attachment; filename="hephaestus-review-${REVIEW_ID}.sarif"`,
						},
					});
				},
			),
		);
		const { created, revoked, downloads } = captureDownloads();
		const user = userEvent.setup();

		renderRouteAtWithRouter(REPORT_URL);
		const exportButton = await screen.findByRole(
			"button",
			{ name: "Export SARIF" },
			ROUTE_RENDER_WAIT,
		);
		vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"], shouldAdvanceTime: true });
		await user.click(exportButton);

		await waitFor(() => expect(downloads).toHaveLength(1));
		expect(exports).toHaveLength(1);
		expect(downloads[0]).toStrictEqual({
			name: `hephaestus-review-${REVIEW_ID}.sarif`,
			href: "blob:sarif-1",
		});
		await expect(created[0]?.text()).resolves.toBe('{"version":"2.1.0"}');
		expect(revoked).toStrictEqual([]);
		await vi.advanceTimersByTimeAsync(40_000);
		expect(revoked).toStrictEqual(["blob:sarif-1"]);
	});

	it("says in place that the export failed, and keeps the report", async () => {
		serveReport({ review: () => reviewIn("COMPLETE") });
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/sarif", () =>
				HttpResponse.json(
					{ status: 410, detail: "This review's details are past their retention." },
					{ status: 410 },
				),
			),
		);
		const { downloads } = captureDownloads();
		const user = userEvent.setup();

		renderRouteAtWithRouter(REPORT_URL);
		await user.click(
			await screen.findByRole("button", { name: "Export SARIF" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText("We could not export the SARIF file");
		screen.getByText("This review's details are past their retention.");
		expect(downloads).toHaveLength(0);
		screen.getByRole("heading", { name: /ls1intum\/hephaestus\s*·\s*GitHub/u });
		expect(screen.getByRole("button", { name: "Export SARIF" })).toHaveProperty("disabled", false);
	});
});
