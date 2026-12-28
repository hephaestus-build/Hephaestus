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
	await screen.findByRole("heading", { name: "AI models" }, ROUTE_RENDER_WAIT);
	return screen.findByRole("button", { name: "Change provider cap" }, ROUTE_RENDER_WAIT);
}

const capField = () => screen.getByLabelText(/Monthly cap/iu);

beforeEach(() => {
	server.use(...new ConversationFake("acme").handlers());
	server.use(http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])));
});

/**
 * Only what is peculiar to *this* route. Where a rejection is reported — inline while the dialog is
 * open, as a toast once it is gone — belongs to `BudgetAmountDialog` and is asserted once, over the
 * instance budget.
 */
describe("workspace AI usage route", () => {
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
		server.use(
			http.get("*/workspaces/:workspaceSlug/llm/usage", ({ request }) => {
				const month = new URL(request.url).searchParams.get("month");
				if (month === "2026-07") {
					return HttpResponse.json(usageReport(month));
				}
				if (month === "2026-06") {
					return HttpResponse.json(
						withMonthTotals(usageReport(month), { instanceTotalCostUsd: 10.36 }),
					);
				}
				return HttpResponse.json(null, { status: 404 });
			}),
		);
		renderRouteAt("/w/acme/models/usage?month=2026-07");

		expect(
			await screen.findByText("$10.36 confirmed in June 2026.", undefined, ROUTE_RENDER_WAIT),
		).not.toBeNull();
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
						totalCalls: 60,
						events: 5,
					},
				],
			},
			requestedMonths,
		);
		renderRouteAt("/w/acme/models/usage?month=2026-07");

		const use = await screen.findByText("Practice review", undefined, ROUTE_RENDER_WAIT);
		expect(requestedMonths).toContain("2026-07");
		expect(use.closest("table")?.querySelector("caption")?.textContent).toBe("AI spend by use");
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
