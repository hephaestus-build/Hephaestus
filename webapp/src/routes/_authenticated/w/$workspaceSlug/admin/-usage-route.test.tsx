import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { computeAccessibleDescription } from "dom-accessibility-api";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import { usageReport, withMonthTotals } from "@/areas/ai-models/admin/usage/fixtures";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

// Mounting the real route pulls in the whole admin layout and its lazy modules.

beforeAll(async () => loadRouteCode("/w/acme/models/usage"), ROUTE_RENDER_WAIT.timeout);

const REPORT: Wire<WorkspaceLlmUsageReport> = {
	month: "2026-07",
	ownProviderMonthlyBudgetUsd: 10,
	instanceTotalCostUsd: 0,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderTotalCostUsd: 1.5,
	instanceBudgetChoice: "NO_LIMIT",
	ownProviderBudgetChoice: "LIMIT",
	instanceBudgetVerdict: "WITHIN",
	ownProviderBudgetVerdict: "WITHIN",
	instancePaused: false,
	ownProviderPaused: false,
	ownProviderInUse: true,
	unpricedEventCount: 0,
	byJobType: [],
	byDay: [],
};

const REJECTION = "A cap above $1,000,000 is not accepted.";

const rejected = () =>
	HttpResponse.json(
		{ status: 400, title: "Bad Request", detail: REJECTION },
		{ status: 400, headers: { "Content-Type": "application/problem+json" } },
	);

function mockUsageRoute() {
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/llm/usage", () => HttpResponse.json(REPORT)),
		http.put("*/workspaces/:workspaceSlug/llm/budget", rejected),
	);
}

async function renderUsageRoute() {
	mockUsageRoute();
	renderRouteAt("/w/acme/models/usage");
	await screen.findByRole("heading", { name: "Workspace settings" }, ROUTE_RENDER_WAIT);
	return screen.findByRole("button", { name: "Change provider cap" }, ROUTE_RENDER_WAIT);
}

const capField = () => screen.getByLabelText(/Monthly cap/iu);

beforeEach(() => {
	server.use(
		http.get("*/workspaces/:workspaceSlug/llm/usage/breakdown", () =>
			HttpResponse.json({
				from: "2026-07-01T00:00:00Z",
				to: "2026-07-02T00:00:00Z",
				partialHistory: false,
				models: [],
				totals: [],
			}),
		),
		http.get("*/workspaces/:workspaceSlug/overview/mentoring", () =>
			HttpResponse.json({
				asOf: "2026-07-02T00:00:00Z",
				days: [],
				testDays: [],
				turns: 0,
				knownParticipants: 0,
				active: [],
			}),
		),
	);
	server.use(...new ConversationFake("acme").handlers());
	server.use(http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])));
});

/**
 * Only what is peculiar to *this* route. Where a rejection is reported — inline while the dialog is
 * open, as a toast once it is gone — belongs to `BudgetAmountDialog` and is asserted once, over the
 * instance budget.
 */
describe("workspace AI usage route", () => {
	it("leaves review details out of an instance admin's elevated view", async () => {
		mockUsageRoute();
		let requests = 0;
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json({ ...ownMembership("ADMIN"), elevatedViaInstanceAdmin: true }),
			),
			http.get("*/workspaces/:workspaceSlug/llm/usage/breakdown", () => {
				requests += 1;
				return new HttpResponse(null, { status: 403 });
			}),
		);
		renderRouteAt("/w/acme/models/usage");
		await expect(
			screen.findByRole("button", { name: "Change provider cap" }, ROUTE_RENDER_WAIT),
		).resolves.toBeDefined();
		expect(screen.queryByRole("region", { name: "Resources" })).toBeNull();
		expect(requests).toBe(0);
	});
	it("keeps the all-time range from Overview separate from the monthly budget", async () => {
		mockUsageRoute();
		const requests: string[] = [];
		const reviewId = "00000000-0000-4000-8000-000000000057";
		const day = "2026-07-01T00:00:00Z";
		server.use(
			http.get(`*/workspaces/acme/practices/reviews/${reviewId}`, () =>
				HttpResponse.json({
					id: reviewId,
					item: { title: "Fix the monthly total" },
					createdAt: day,
					orderedAt: day,
				}),
			),
			http.get("*/workspaces/:workspaceSlug/llm/usage/breakdown", ({ request }) => {
				requests.push(new URL(request.url).search);
				return HttpResponse.json({
					from: "2026-07-01T00:00:00Z",
					to: "2026-07-02T00:00:00Z",
					partialHistory: false,
					models: ["A", "B"].map((model) => ({
						day,
						model,
						reviewId,
						operation: "REVIEW",
						funding: "INSTANCE",
						confirmedUsd: 0.25,
						unmeasured: 0,
						inputTokens: 250,
						outputTokens: 20,
						cacheReadTokens: 80,
						cacheWriteTokens: 1,
						reasoningTokens: 12,
					})),
					totals: [{ funding: "INSTANCE", confirmedUsd: 0.5, unmeasured: 0 }],
				});
			}),
		);
		renderRouteAt("/w/acme/models/usage?range=all");
		const review = await screen.findByRole(
			"link",
			{ name: "Fix the monthly total" },
			ROUTE_RENDER_WAIT,
		);
		expect(review.getAttribute("href")).toContain(`reviewId=${reviewId}`);
		expect(review.closest("li")?.textContent).toContain("$0.50");
		expect(screen.getByRole("button", { name: "Show 1 review for Reviews" }).textContent).toBe("1");
		expect(screen.getByRole("combobox", { name: "Period" }).textContent).toContain("All time");
		expect(requests).toStrictEqual(["?allTime=true"]);
		await expect(
			screen.findByRole("button", { name: "Change provider cap" }),
		).resolves.toBeDefined();
	});
	it("does not re-show a dismissed rejection when the cap dialog is reopened", async () => {
		const changeCap = await renderUsageRoute();

		fireEvent.click(changeCap);
		fireEvent.change(capField(), { target: { value: "999999999" } });
		fireEvent.click(screen.getByRole("button", { name: "Save cap" }));
		const rejectionDialog = screen.getByRole("dialog", { name: "Set your provider cap" });
		await within(rejectionDialog).findByText(REJECTION);
		expect(computeAccessibleDescription(capField())).toContain(REJECTION);
		expect(capField().getAttribute("aria-invalid")).toBe("true");
		// UI SDK speaks the field's error in its shared polite region, which text queries skip by default.
		await screen.findByText(REJECTION, { selector: "[aria-live=polite]", ignore: "script, style" });

		fireEvent.click(within(rejectionDialog).getByRole("button", { name: "Cancel" }));
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Set your provider cap" })).toBeNull(),
		);

		fireEvent.click(screen.getByRole("button", { name: "Change provider cap" }));

		const reopened = await screen.findByRole("dialog", { name: "Set your provider cap" });
		expect(within(reopened).queryByText(REJECTION)).toBeNull();
		expect(computeAccessibleDescription(capField())).not.toContain(REJECTION);
		expect(capField().getAttribute("aria-invalid")).toBeNull();
	});

	it("sends the workspace admin's No limit as unlimited, never as an empty amount", async () => {
		const bodies: unknown[] = [];
		const changeCap = await renderUsageRoute();
		server.use(
			http.put("*/workspaces/:workspaceSlug/llm/budget", async ({ request }) => {
				bodies.push(await request.json());
				return new HttpResponse(null, { status: 204 });
			}),
		);

		fireEvent.click(changeCap);
		const dialog = await screen.findByRole("dialog", { name: "Set your provider cap" });
		fireEvent.click(within(dialog).getByRole("button", { name: "No limit" }));

		await screen.findByText("No limit saved. New calls resume within a minute.");
		expect(bodies).toStrictEqual([{ unlimited: true }]);
	});

	it("asks for a provider cap for a connected provider before its first call", async () => {
		mockReport({
			...REPORT,
			ownProviderMonthlyBudgetUsd: undefined,
			ownProviderBudgetChoice: "NOT_CHOSEN",
			ownProviderTotalCostUsd: 0,
			ownProviderInUse: true,
		});
		renderRouteAt("/w/acme/models/usage");

		await screen.findByRole("button", { name: "Choose provider cap" }, ROUTE_RENDER_WAIT);
	});
});

function mockReport(report: Wire<WorkspaceLlmUsageReport>, requestedMonths: string[] = []) {
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/llm/usage", ({ request }) => {
			requestedMonths.push(new URL(request.url).searchParams.get("month") ?? "");
			return HttpResponse.json(report);
		}),
	);
}

describe("workspace AI usage route, the report", () => {
	it("shows the preceding calendar month beside a closed month with spend", async () => {
		mockUsageRoute();
		const reports = new Map<string | null, WorkspaceLlmUsageReport>([
			["2026-07", usageReport("2026-07")],
			["2026-06", withMonthTotals(usageReport("2026-06"), { instanceTotalCostUsd: 10.36 })],
		]);
		server.use(
			http.get("*/workspaces/:workspaceSlug/llm/usage", ({ request }) => {
				const month = new URL(request.url).searchParams.get("month");
				return HttpResponse.json(reports.get(month));
			}),
		);
		renderRouteAt("/w/acme/models/usage?month=2026-07");

		await expect(
			screen.findByText("$10.36 confirmed in June 2026.", undefined, ROUTE_RENDER_WAIT),
		).resolves.not.toBeNull();
		expect(screen.queryByRole("table", { name: "AI spend by day" })).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "All numbers" }));
		expect(screen.getByRole("table", { name: "AI spend by day" })).not.toBeNull();
	});

	it("asks for the month in the address and lists each use from the wire", async () => {
		const requestedMonths: string[] = [];
		mockReport(
			{
				...REPORT,
				byJobType: [
					{
						jobType: "PRACTICE_REVIEW",
						instanceTotalCostUsd: 0,
						ownProviderTotalCostUsd: 1.5,
						unpricedEventCount: 0,
						inputTokens: 90_000,
						outputTokens: 4000,
						cacheReadTokens: 0,
						cacheWriteTokens: 0,
						reasoningTokens: 10,
						totalCalls: 60,
						events: 5,
					},
				],
			},
			requestedMonths,
		);
		renderRouteAt("/w/acme/models/usage?month=2026-07");

		fireEvent.click(await screen.findByRole("button", { name: "All numbers" }, ROUTE_RENDER_WAIT));
		const row = await screen.findByRole("row", { name: /^Reviews/u }, ROUTE_RENDER_WAIT);
		expect(requestedMonths).toContain("2026-07");
		expect(row.closest("table")?.querySelector("caption")?.textContent).toBe(
			"AI spend by run type",
		);
		expect(row.textContent).toContain("90,000");
	});

	it("says the report could not load, and offers a retry", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("ADMIN")),
			),
			http.get("*/workspaces/:workspaceSlug/llm/usage", () =>
				HttpResponse.json(
					{ status: 500, title: "Internal Server Error", detail: "The ledger is down." },
					{ status: 500, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAt("/w/acme/models/usage");

		await screen.findByText("We could not load AI usage", undefined, ROUTE_RENDER_WAIT);
		screen.getByRole("button", { name: /retry/iu });
	});
});
