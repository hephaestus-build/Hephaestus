import { linkOptions } from "@tanstack/react-router";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { assert, describe, expect, it, vi } from "vitest";
import { renderWithRouter } from "@/test/router-harness";

import type {
	AdminWorkspaceLlmUsage,
	FxRateInfo,
	LlmBudgetChoice,
	LlmUsageByDay,
	WorkspaceLlmUsageReport,
} from "@/api/types.gen";

import {
	AdminInstanceLlmUsageTable,
	type AdminInstanceLlmUsageTableProps,
} from "./AdminInstanceLlmUsageTable";
import { AdminWorkspaceUsageDetails } from "./AdminWorkspaceUsageDetails";
import type { AdminInstanceUsageView } from "./usage-search";

const workspace: AdminWorkspaceLlmUsage = {
	workspaceSlug: "example-workspace",
	displayName: "Example Workspace",
	instanceMonthlyBudgetUsd: 25,
	instanceTotalCostUsd: 4.25,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	instanceBudgetChoice: "LIMIT",
	ownProviderBudgetChoice: "NO_LIMIT",
	instanceBudgetVerdict: "WITHIN",
	instancePaused: false,
	ownProviderTotalCostUsd: 1.75,
	ownProviderBudgetVerdict: "WITHIN",
	ownProviderPaused: false,
	ownProviderInUse: true,
	events: 3,
};

const julyFifth: LlmUsageByDay = {
	day: new Date("2026-07-05T00:00:00.000Z"),
	instanceTotalCostUsd: 4.25,
	ownProviderTotalCostUsd: 1.75,
	unpricedEventCount: 0,
	events: 1,
};

const detailReport: WorkspaceLlmUsageReport = {
	month: "2026-07",
	instanceMonthlyBudgetUsd: 25,
	instanceTotalCostUsd: 4.25,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	instanceBudgetChoice: "LIMIT",
	ownProviderBudgetChoice: "LIMIT",
	instanceBudgetVerdict: "WITHIN",
	instancePaused: false,
	ownProviderMonthlyBudgetUsd: 10,
	ownProviderTotalCostUsd: 1.75,
	ownProviderBudgetVerdict: "WITHIN",
	ownProviderPaused: false,
	ownProviderInUse: true,
	unpricedEventCount: 0,
	byJobType: [
		{
			jobType: "CONVERSATION_TURN",
			instanceTotalCostUsd: 4.25,
			ownProviderTotalCostUsd: 1.75,
			unpricedEventCount: 0,
			inputTokens: 100,
			outputTokens: 25,
			cacheReadTokens: 0,
			cacheWriteTokens: 0,
			totalCalls: 4,
			events: 2,
		},
	],
	byDay: [julyFifth],
};

const DEFAULT_VIEW: AdminInstanceUsageView = { q: "", sort: "sharedSpend", desc: true, page: 0 };

function instanceUsageTable(
	rows: AdminWorkspaceLlmUsage[],
	overrides: Partial<AdminInstanceLlmUsageTableProps> = {},
) {
	return (
		<AdminInstanceLlmUsageTable
			usage={{ status: "ready", rows }}
			month="2026-07"
			asOf={Date.UTC(2026, 6, 10, 12)}
			isCurrentMonth
			view={DEFAULT_VIEW}
			onViewChange={vi.fn()}
			workspaceLink={() => undefined}
			onEditSharedModelBudget={vi.fn()}
			{...overrides}
		/>
	);
}

function renderTable(
	rows: AdminWorkspaceLlmUsage[],
	overrides?: Partial<AdminInstanceLlmUsageTableProps>,
) {
	return render(instanceUsageTable(rows, overrides));
}

function renderWorkspaceUsage(report: WorkspaceLlmUsageReport) {
	return render(
		<AdminWorkspaceUsageDetails
			workspace={workspace}
			detail={{ status: "ready", report }}
			fx={report.fx}
			month={report.month}
			isCurrentMonth
			now={new Date("2026-07-10T12:00:00.000Z")}
		/>,
	);
}

function openDailyTable() {
	fireEvent.click(screen.getByRole("button", { name: "Daily spend table" }));
	return screen.getByRole("table", { name: "AI spend by day" });
}

function capCellOf(meterName: string): HTMLElement {
	const cell = screen.getByRole("progressbar", { name: meterName }).closest("td");
	assert(cell, `No cell holds the meter "${meterName}".`);
	return cell;
}

function workspaceNames(): (string | null)[] {
	return screen
		.getAllByRole("row")
		.slice(2)
		.map(
			(row) =>
				within(row).getAllByRole("cell")[0]?.querySelector(".font-medium")?.textContent ?? null,
		);
}

function firstDataRow(): HTMLElement {
	const dataRow = screen.getAllByRole("row")[2];
	assert(dataRow, "The table rendered its two header rows but no workspace row.");
	return dataRow;
}

/** What a screen reader announces for each control in the workspace row, in DOM order. */
function rowControlNames() {
	return within(firstDataRow())
		.queryAllByRole("button")
		.map((button) => button.getAttribute("aria-label") ?? button.textContent);
}

describe("AdminInstanceLlmUsageTable", () => {
	it("shows the earliest shared budget at risk even when the largest bill is elsewhere", async () => {
		const early = {
			...workspace,
			displayName: "Seminar",
			workspaceSlug: "seminar",
			instanceTotalCostUsd: 8,
			instanceMonthlyBudgetUsd: 10,
		};
		const later = {
			...workspace,
			instanceTotalCostUsd: 15,
			ownProviderMonthlyBudgetUsd: 2,
			ownProviderBudgetChoice: "LIMIT",
		} satisfies AdminWorkspaceLlmUsage;
		const links = new Map([
			[
				"seminar",
				linkOptions({
					to: "/admin/workspaces/$workspaceId",
					params: { workspaceId: "7" },
					search: { month: "2026-07" },
					hash: "usage-details",
				}),
			],
		]);
		await renderWithRouter(
			instanceUsageTable([later, early], { workspaceLink: (slug) => links.get(slug) }),
			"/",
		);
		expect(screen.getByRole("link", { name: "Seminar usage details" }).getAttribute("href")).toBe(
			"/admin/workspaces/7?month=2026-07#usage-details",
		);
		screen.getByText(/could reach \$10 around 13 July/u);
		within(capCellOf("Shared-model budget used by Seminar")).getByText(
			"$24.80 at this pace by month end",
		);
		within(capCellOf("Shared-model budget used by Example Workspace")).getByText(
			"$46.50 at this pace by month end",
		);
		expect(screen.queryByText("Paused")).toBeNull();
	});

	it("estimates cost without announcing a crossing while the budget covers the pace", () => {
		renderTable([{ ...workspace, instanceTotalCostUsd: 4 }]);
		screen.getByText("$12.40 at this pace by month end");
		expect(screen.queryByText("Next shared-model budget at risk")).toBeNull();
	});

	it.each([
		{ reason: "a past month", props: { isCurrentMonth: false } },
		{ reason: "the first two days", props: { asOf: Date.UTC(2026, 6, 2, 23, 59) } },
		{ reason: "a different report month", props: { month: "2026-06" } },
	])("omits a pace for $reason", ({ props }) => {
		renderTable([{ ...workspace, instanceTotalCostUsd: 22 }], props);
		expect(screen.queryByText(/at this pace by month end/u)).toBeNull();
		expect(screen.queryByText("Next shared-model budget at risk")).toBeNull();
	});

	it("omits estimates on paused, unverified, partially measured and single-use budgets", () => {
		const uncertain = { ...workspace, instanceTotalCostUsd: 22 };
		renderTable([
			{ ...uncertain, workspaceSlug: "paused", instancePaused: true },
			{ ...uncertain, workspaceSlug: "unknown", instanceBudgetVerdict: "UNVERIFIABLE" },
			{
				...uncertain,
				workspaceSlug: "partial",
				instanceUnmeasured: { calls: 1, upperBoundUsd: 2 },
			},
			{ ...uncertain, workspaceSlug: "one", events: 1 },
		]);
		expect(screen.queryByText(/at this pace by month end/u)).toBeNull();
		expect(screen.queryByText("Next shared-model budget at risk")).toBeNull();
		screen.getByText("Paused");
		screen.getByText("Unavailable cost");
	});

	it("compares confirmed shared spend across all workspaces while a search is active", () => {
		renderTable(
			[
				{ ...workspace, instanceTotalCostUsd: 3, ownProviderTotalCostUsd: 100 },
				{
					...workspace,
					displayName: "Studio",
					workspaceSlug: "studio",
					instanceTotalCostUsd: 1,
					instanceUnmeasured: { calls: 2, upperBoundUsd: 5 },
				},
			],
			{ view: { ...DEFAULT_VIEW, q: "Studio" } },
		);
		expect(workspaceNames()).toStrictEqual(["Studio"]);
		screen.getByText("25% of confirmed spend");
	});

	it("links the workspace name to that workspace’s usage details", async () => {
		const href = "/admin/workspaces/42?month=2026-07#usage-details";
		const workspaceLink = vi.fn(() =>
			linkOptions({
				to: "/admin/workspaces/$workspaceId",
				params: { workspaceId: "42" },
				search: { month: "2026-07" },
				hash: "usage-details",
			}),
		);
		await renderWithRouter(instanceUsageTable([workspace], { workspaceLink }), "/");
		screen.getByRole("columnheader", { name: "Shared models" });
		screen.getByRole("columnheader", { name: "Own provider" });
		expect(screen.getByRole("link", { name: workspace.displayName }).getAttribute("href")).toBe(
			href,
		);
		expect(workspaceLink).toHaveBeenCalledWith(workspace.workspaceSlug);
	});

	it("separates the shared-model budget from the workspace's own provider cap", () => {
		renderTable([
			{ ...workspace, ownProviderMonthlyBudgetUsd: 10, ownProviderBudgetVerdict: "WITHIN" },
		]);

		screen.getByRole("columnheader", { name: "Budget (Shared models)" });
		screen.getByRole("columnheader", { name: "Cap (Own provider)" });
		const row = within(firstDataRow());
		row.getByText("$25");
		row.getByText("$10");
	});

	it("shows how much of each limit is used, not just whether it is reached", () => {
		renderTable([{ ...workspace, instanceMonthlyBudgetUsd: 50, instanceTotalCostUsd: 38.2 }]);

		const row = within(firstDataRow());
		row.getByText("$38.20");
		within(capCellOf("Shared-model budget used by Example Workspace")).getByText("76% used");
		expect(screen.queryByText("Within budget")).toBeNull();
	});

	it("warns before the budget is reached", () => {
		renderTable([{ ...workspace, instanceMonthlyBudgetUsd: 50, instanceTotalCostUsd: 41 }]);

		// The amber tone alone must never carry the state (WCAG SC 1.4.1).
		const shared = within(capCellOf("Shared-model budget used by Example Workspace"));
		shared.getByText("82% used");
		shared.getByText("Near the budget");
		expect(screen.getAllByText(/^Near the /u)).toHaveLength(1);
	});

	it("names the limit that paused the workspace", () => {
		renderTable([
			{
				...workspace,
				instanceBudgetVerdict: "EXHAUSTED",
				instancePaused: true,
				ownProviderMonthlyBudgetUsd: 10,
				ownProviderTotalCostUsd: 10,
				ownProviderBudgetVerdict: "EXHAUSTED",
				ownProviderPaused: true,
			},
		]);

		within(capCellOf("Shared-model budget used by Example Workspace")).getByText("Paused");
		within(capCellOf("Provider cap used by Example Workspace")).getByText("Paused");
	});

	it("says which limit cannot be checked because some calls have no price", () => {
		renderTable([{ ...workspace, instanceBudgetVerdict: "UNVERIFIABLE", instancePaused: true }]);

		const shared = within(capCellOf("Shared-model budget used by Example Workspace"));
		shared.getByText("Paused");
		shared.getByText("Unavailable cost");
	});

	it("marks runs with no price on a purse with no budget, rather than reading as $0.00", () => {
		renderTable([
			{
				...workspace,
				instanceMonthlyBudgetUsd: undefined,
				instanceBudgetChoice: "NO_LIMIT",
				instanceTotalCostUsd: 0,
				instanceBudgetVerdict: "UNVERIFIABLE",
			},
		]);

		const cells = within(firstDataRow()).getAllByRole("cell");
		expect(cells[1]?.textContent).toBe("$0.00");
		expect(cells[2]?.textContent).toBe("No limitUnavailable cost");
		expect(screen.queryByRole("progressbar", { name: /^Shared-model budget/u })).toBeNull();
	});

	it("reports a provider-cap pause even when the shared-model budget is untouched", () => {
		renderTable([
			{
				...workspace,
				instanceMonthlyBudgetUsd: undefined,
				ownProviderMonthlyBudgetUsd: 10,
				ownProviderTotalCostUsd: 10,
				ownProviderBudgetVerdict: "EXHAUSTED",
				ownProviderPaused: true,
			},
		]);

		within(capCellOf("Provider cap used by Example Workspace")).getByText("Paused");
		expect(screen.getAllByText("Paused")).toHaveLength(1);
	});

	it("keeps the provider cap read-only — it is the workspace's own money", () => {
		renderTable([
			{ ...workspace, ownProviderMonthlyBudgetUsd: 10, ownProviderBudgetVerdict: "WITHIN" },
		]);

		expect(rowControlNames()).toStrictEqual([
			"Change budget for Example Workspace (shared models)",
		]);
	});

	it.each<[LlmBudgetChoice, string]>([
		["NOT_CHOSEN", "Choose budget"],
		["NO_LIMIT_NOT_CHOSEN_BY_PERSON", "Choose budget"],
		["NO_LIMIT", "Change budget"],
	])(
		"names the budget it edits, and asks for a choice that no person made: %s",
		(choice, action) => {
			renderTable([
				{ ...workspace, instanceMonthlyBudgetUsd: undefined, instanceBudgetChoice: choice },
			]);

			const button = within(firstDataRow()).getByRole("button", {
				name: `${action} for Example Workspace (shared models)`,
			});
			expect(button.textContent).toBe(action);
		},
	);

	it("withdraws the budget editor on a closed month and says why, once, above the table", () => {
		renderTable([workspace], { isCurrentMonth: false });

		expect(rowControlNames()).toStrictEqual([]);
		screen.getByText(/applies from the moment it is saved/iu);
	});

	it("says nothing about month scope while the editors are on screen", () => {
		renderTable([workspace]);

		expect(screen.queryByText(/applies from the moment it is saved/iu)).toBeNull();
	});

	describe("workspace usage details", () => {
		it("shows daily spend by payer and labels each use", () => {
			renderWorkspaceUsage(detailReport);

			const byJobType = screen.getByRole("table", { name: "AI spend by use" });
			within(byJobType).getByText("Conversation answer");
			within(byJobType).getByText("$1.75");
			const byDay = openDailyTable();
			const julyFifthRow = within(byDay).getByRole("row", { name: /^5 Jul/u });
			expect(
				within(julyFifthRow)
					.getAllByRole("cell")
					.map((cell) => cell.textContent),
			).toStrictEqual(["5 Jul", "$4.25", "$1.75", "1"]);
		});

		it("names practice reviews beside conversation turns", () => {
			renderWorkspaceUsage({
				...detailReport,
				byJobType: detailReport.byJobType.flatMap((row) => [
					{ ...row, jobType: "PRACTICE_REVIEW", events: 23, totalCalls: 46 },
					row,
				]),
			});

			const byJobType = screen.getByRole("table", { name: "AI spend by use" });
			const reviews = within(byJobType).getByRole("row", { name: /^Practice review/u });
			const cells = within(reviews)
				.getAllByRole("cell")
				.map((cell) => cell.textContent);
			expect([cells[0], cells[5], cells.at(-1)]).toStrictEqual(["Practice review", "23", "46"]);
			within(byJobType).getByRole("row", { name: /^Conversation answer/u });
		});

		it("projects a near-cap month for the workspace the host is reading", () => {
			renderWorkspaceUsage({
				...detailReport,
				instanceMonthlyBudgetUsd: 50,
				instanceTotalCostUsd: 42,
			});

			screen.getByText("Example Workspace has used 84% of its shared-model budget");
			screen.getByText(/At this pace, the budget is reached around 12 July\./u);
			expect(screen.queryByText(/of its provider cap/u)).toBeNull();
		});
	});

	describe("display currency", () => {
		const eur: FxRateInfo = {
			currencyCode: "EUR",
			ratePerUsd: 0.878966,
			rateDate: new Date("2026-07-24T00:00:00.000Z"),
			source: "ECB",
		};

		it("converts both spend columns, not just the one the host pays for", () => {
			renderTable([workspace], { fx: eur });

			const row = within(firstDataRow());
			row.getByLabelText("about 3.74 euros");
			row.getByLabelText("about 1.54 euros");
		});

		it("stays silent about a rate nothing on the table used", () => {
			renderTable([{ ...workspace, instanceTotalCostUsd: 0, ownProviderTotalCostUsd: 0 }], {
				fx: eur,
			});

			expect(screen.queryByText(/reference rate published on/u)).toBeNull();
		});

		it("survives a month with no workspaces in it", () => {
			renderTable([], { fx: eur });

			screen.getByText("No workspaces on this instance yet");
			expect(screen.queryByText(/reference rate published on/u)).toBeNull();
		});

		it("keeps the workspace breakdown’s total in USD", () => {
			renderWorkspaceUsage({
				...detailReport,
				fx: { ...eur, currencyCode: "GBP", ratePerUsd: 0.5 },
				byDay: [julyFifth, { ...julyFifth, day: new Date("2026-07-06T00:00:00.000Z") }],
			});

			const byDay = openDailyTable();
			const footer = within(byDay).getByRole("row", { name: /^Total/u });
			expect(footer.textContent).not.toContain("€");
			expect(footer.textContent).not.toContain("£");
			expect(footer.textContent).toContain("$8.50");
		});
	});

	describe("the workspaces table", () => {
		const many: AdminWorkspaceLlmUsage[] = Array.from({ length: 30 }, (_, index) => ({
			...workspace,
			workspaceSlug: `ws-${String(index + 1).padStart(2, "0")}`,
			displayName: `Workspace ${String(index + 1).padStart(2, "0")}`,
			instanceTotalCostUsd: index + 1,
			ownProviderTotalCostUsd: 0,
			ownProviderInUse: false,
		}));

		it("lists the most shared-model spend first, 25 to a page", () => {
			renderTable(many);

			const names = workspaceNames();
			expect(names).toHaveLength(25);
			expect(names.slice(0, 2)).toStrictEqual(["Workspace 30", "Workspace 29"]);
			expect(
				screen
					.getByRole("columnheader", { name: "Spend (Shared models)" })
					.getAttribute("aria-sort"),
			).toBe("descending");
			screen.getByRole("button", { name: "Go to page 2" });
		});

		it("shows the page the view names", () => {
			renderTable(many, { view: { ...DEFAULT_VIEW, page: 1 } });

			expect(workspaceNames()).toStrictEqual([
				"Workspace 05",
				"Workspace 04",
				"Workspace 03",
				"Workspace 02",
				"Workspace 01",
			]);
		});

		it("reads a page past the last one as the last page", () => {
			renderTable(many, { view: { ...DEFAULT_VIEW, page: 98 } });

			expect(workspaceNames()).toHaveLength(5);
			expect(workspaceNames()[0]).toBe("Workspace 05");
			screen.getByRole("button", { name: "Go to page 1" });
		});

		it("sorts by shared spend when the address names an own-provider column that is not shown", () => {
			renderTable(many, { view: { ...DEFAULT_VIEW, sort: "ownProviderSpend", desc: false } });

			expect(workspaceNames().slice(0, 2)).toStrictEqual(["Workspace 30", "Workspace 29"]);
			expect(
				screen
					.getByRole("columnheader", { name: "Spend (Shared models)" })
					.getAttribute("aria-sort"),
			).toBe("descending");
		});

		it("filters by name", () => {
			renderTable(many, { view: { ...DEFAULT_VIEW, q: "Workspace 17" } });

			expect(workspaceNames()).toStrictEqual(["Workspace 17"]);
		});

		it("matches names only, not figures", () => {
			renderTable(many, { view: { ...DEFAULT_VIEW, q: "30.00" } });

			screen.getByText("No workspaces match your search");
		});

		it("leaves out the own-provider group when no workspace uses its own provider", () => {
			renderTable(many);

			expect(screen.queryByRole("columnheader", { name: "Own provider" })).toBeNull();
			expect(screen.queryByRole("columnheader", { name: "Cap (Own provider)" })).toBeNull();
		});

		it("shows the own-provider group for a provider connected before its first call", () => {
			renderTable([...many, { ...workspace, ownProviderTotalCostUsd: 0 }]);

			screen.getByRole("columnheader", { name: "Own provider" });
		});
	});
});
