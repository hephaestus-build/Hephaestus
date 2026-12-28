import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { adminUsageReport } from "@/areas/ai-models/admin/usage/fixtures";
import {
	addMonths,
	currentMonthUtc,
	formatMonthLabel,
} from "@/areas/ai-models/admin/usage/usage-utils";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
} from "@/test/router-harness";

// Mounting the real route pulls in the whole admin layout and its lazy modules.
beforeAll(async () => loadRouteCode("/admin/settings/usage"), ROUTE_RENDER_WAIT.timeout);

/** The real current month: the editor and the cap state are withdrawn on a closed one. */
const MONTH = currentMonthUtc();

/** 86% of the $50 budget below, so the pace warning is on screen to read. */
const SPENT_USD = 43;

function row(budgetUsd: number | undefined): AdminWorkspaceLlmUsage {
	return {
		workspaceSlug: "acme",
		displayName: "Acme",
		events: 12,
		instanceTotalCostUsd: SPENT_USD,
		instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
		ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
		instanceMonthlyBudgetUsd: budgetUsd,
		instanceBudgetChoice: budgetUsd === undefined ? "NO_LIMIT" : "LIMIT",
		ownProviderBudgetChoice: "NO_LIMIT",
		instanceBudgetVerdict: "WITHIN",
		instancePaused: false,
		ownProviderTotalCostUsd: 0,
		ownProviderBudgetVerdict: "WITHIN",
		ownProviderPaused: false,
		ownProviderInUse: false,
	};
}

const requestedMonths: string[] = [];

function mockUsageRoutes(options: {
	budgetUsd?: number;
	onPutBudget?: (budgetUsd: number | undefined) => Promise<Response> | Response;
	previousMonth?: { month: string; pending: Promise<void> };
}) {
	let budget = options.budgetUsd;
	requestedMonths.length = 0;
	const putBudget =
		options.onPutBudget ??
		(async (next: number | undefined) => {
			budget = next;
			return HttpResponse.json({ monthlyBudgetUsd: next ?? null });
		});
	server.use(
		http.get("*/admin/llm/usage", async ({ request }) => {
			const month = new URL(request.url).searchParams.get("month") ?? "";
			requestedMonths.push(month);
			if (month === options.previousMonth?.month) {
				await options.previousMonth.pending;
				return HttpResponse.json(
					adminUsageReport(month, [{ ...row(budget), instanceTotalCostUsd: 12 }]),
				);
			}
			return HttpResponse.json(adminUsageReport(MONTH, [row(budget)]));
		}),
		http.put<PathParams, { monthlyBudgetUsd?: number }>(
			"*/admin/workspaces/:workspaceSlug/llm/budget",
			async ({ request }) => {
				const body = await request.json();
				return putBudget(body.monthlyBudgetUsd);
			},
		),
	);
}

async function renderUsageRoute(url = "/admin/settings/usage") {
	renderRouteAt(url);
	await screen.findByRole("heading", { name: "Settings" }, ROUTE_RENDER_WAIT);
	return screen.findByRole(
		"button",
		{ name: "Change budget for Acme (shared models)" },
		ROUTE_RENDER_WAIT,
	);
}

async function saveBudget(amount: string) {
	const dialog = await screen.findByRole("dialog");
	fireEvent.change(within(dialog).getByLabelText(/Monthly budget/iu), {
		target: { value: amount },
	});
	fireEvent.click(within(dialog).getByRole("button", { name: "Save budget" }));
}

describe("instance AI usage route", () => {
	// `?month=` is route state, so only a mounted router exercises `usageSearchSchema`'s clamp.
	it("clamps a future ?month= back to this month", async () => {
		mockUsageRoutes({ budgetUsd: 50 });
		await renderUsageRoute("/admin/settings/usage?month=2999-01");

		screen.getByText(formatMonthLabel(MONTH));
		expect(requestedMonths).toStrictEqual([MONTH]);
	});

	it("links the usage row to the workspace detail for the selected month", async () => {
		mockUsageRoutes({ budgetUsd: 50 });
		server.use(
			http.get("*/admin/workspaces", () => HttpResponse.json([{ id: 1, workspaceSlug: "acme" }])),
		);
		await renderUsageRoute();
		await screen.findByRole("progressbar", { name: "Installation budget used" });
		const link = await screen.findByRole<HTMLAnchorElement>("link", { name: "Acme" });
		expect(link.getAttribute("href")).toMatch(/^\/admin\/workspaces\/1\?.*#usage-details$/u);
		expect(new URL(link.href).searchParams.get("month")).toBe(MONTH);
	});

	it("keeps the search and workspace link on the selected month without showing the previous bill", async () => {
		const previous = addMonths(MONTH, -1);
		const pending = deferred();
		mockUsageRoutes({
			budgetUsd: 50,
			previousMonth: { month: previous, pending: pending.promise },
		});
		server.use(
			http.get("*/admin/workspaces", () => HttpResponse.json([{ id: 1, workspaceSlug: "acme" }])),
		);
		await renderUsageRoute("/admin/settings/usage?q=Acme");
		fireEvent.click(screen.getByRole("link", { name: "Previous month" }));
		try {
			await screen.findByText(formatMonthLabel(previous));
			expect(screen.queryByText("$43.00")).toBeNull();
			expect(screen.queryByText("Next shared-model budget at risk")).toBeNull();
		} finally {
			pending.resolve();
		}
		await screen.findByText("$12.00");
		const link = screen.getByRole<HTMLAnchorElement>("link", { name: "Acme" });
		const destination = new URL(link.href);
		expect(destination.searchParams.get("month")).toBe(previous);
		expect(destination.searchParams.get("returnTo")).toContain("q=Acme");
		expect(screen.queryByRole("button", { name: /Change budget for Acme/u })).toBeNull();
	});

	// A null amount alone no longer means no limit: the server refuses it with 422.
	it("sends No limit as unlimited, never as an empty amount", async () => {
		const bodies: unknown[] = [];
		mockUsageRoutes({ budgetUsd: 50 });
		server.use(
			http.put("*/admin/workspaces/:workspaceSlug/llm/budget", async ({ request }) => {
				bodies.push(await request.json());
				return new HttpResponse(null, { status: 204 });
			}),
		);
		await renderUsageRoute();

		fireEvent.click(screen.getByRole("button", { name: "Change budget for Acme (shared models)" }));
		const dialog = await screen.findByRole("dialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "No limit" }));

		await screen.findByText("No limit saved. New calls resume within a minute.");
		expect(bodies).toStrictEqual([{ unlimited: true }]);
	});

	it("says so out loud when a budget write fails after the dialog was dismissed", async () => {
		const slowPut = deferred();
		mockUsageRoutes({
			budgetUsd: 50,
			onPutBudget: async () => {
				await slowPut.promise;
				return HttpResponse.json(
					{ status: 500, title: "Internal Server Error", detail: "The budget service is down." },
					{ status: 500, headers: { "Content-Type": "application/problem+json" } },
				);
			},
		});
		await renderUsageRoute();

		fireEvent.click(screen.getByRole("button", { name: "Change budget for Acme (shared models)" }));
		await saveBudget("200");

		fireEvent.keyDown(await screen.findByRole("dialog"), { key: "Escape" });
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

		slowPut.resolve();

		await screen.findByText("We could not save the budget");
		screen.getByText("The budget service is down.");
		expect(
			screen
				.getByRole("progressbar", { name: "Shared-model budget used by Acme" })
				.getAttribute("aria-valuetext"),
		).toBe("86% used, $43.00 of $50");
	});

	it("reports a rejection inline, and only inline, while the dialog is open", async () => {
		mockUsageRoutes({
			budgetUsd: 50,
			onPutBudget: () =>
				HttpResponse.json(
					{ status: 400, title: "Bad Request", detail: "A budget above $1,000,000 is refused." },
					{ status: 400, headers: { "Content-Type": "application/problem+json" } },
				),
		});
		await renderUsageRoute();

		fireEvent.click(screen.getByRole("button", { name: "Change budget for Acme (shared models)" }));
		await saveBudget("9999999");

		const dialog = await screen.findByRole("dialog");
		await within(dialog).findByText("A budget above $1,000,000 is refused.");
		expect(screen.queryByText("We could not save the budget")).toBeNull();
	});
});

function mockManyWorkspaces() {
	const workspaces = Array.from({ length: 30 }, (_, index) => {
		const number = String(index + 1).padStart(2, "0");
		return {
			...row(undefined),
			workspaceSlug: `team-${number}`,
			displayName: `Team ${number}`,
			instanceTotalCostUsd: index + 1,
		};
	});
	server.use(
		http.get("*/admin/llm/usage", () => HttpResponse.json(adminUsageReport(MONTH, workspaces))),
	);
}

function goToPageTwo() {
	return screen.getByRole("button", { name: "Go to page 2" });
}

async function workspaceRows() {
	const table = await screen.findByRole(
		"table",
		{ name: "Per-workspace AI spend for the selected month" },
		ROUTE_RENDER_WAIT,
	);
	return within(table)
		.getAllByRole("row")
		.slice(2)
		.map(
			(tableRow) =>
				within(tableRow).getAllByRole("cell")[0]?.querySelector(".font-medium")?.textContent,
		);
}

describe("instance AI usage route, the workspaces table", () => {
	it("opens on the most shared-model spend, 25 to a page", async () => {
		mockManyWorkspaces();
		renderRouteAt("/admin/settings/usage");

		await screen.findByRole("button", { name: "Go to page 2" }, ROUTE_RENDER_WAIT);
		const names = await workspaceRows();
		expect(names).toHaveLength(25);
		expect(names[0]).toBe("Team 30");
	});

	it("reads the filter and the sort from the address", async () => {
		mockManyWorkspaces();
		renderRouteAt("/admin/settings/usage?q=Team%201&sort=workspace&desc=false");

		await screen.findByText("Team 19", undefined, ROUTE_RENDER_WAIT);
		await expect(workspaceRows()).resolves.toStrictEqual([
			"Team 10",
			"Team 11",
			"Team 12",
			"Team 13",
			"Team 14",
			"Team 15",
			"Team 16",
			"Team 17",
			"Team 18",
			"Team 19",
		]);
		expect(screen.getByLabelText("Search workspaces")).toBe(screen.getByDisplayValue("Team 1"));
	});

	it("writes the reader's choices to the address, leaving out the defaults", async () => {
		mockManyWorkspaces();
		const { router } = renderRouteAtWithRouter("/admin/settings/usage");

		await screen.findByRole("button", { name: "Go to page 2" }, ROUTE_RENDER_WAIT);
		fireEvent.click(goToPageTwo());
		await waitFor(() => expect(router.state.location.searchStr).toBe("?page=1"));

		const workspace = screen.getByRole("columnheader", { name: "Workspace" });
		fireEvent.click(within(workspace).getByRole("button"));
		await waitFor(() => expect(router.state.location.searchStr).toBe("?sort=workspace&desc=false"));

		fireEvent.click(goToPageTwo());
		await waitFor(() =>
			expect(router.state.location.searchStr).toBe("?sort=workspace&desc=false&page=1"),
		);
		fireEvent.change(screen.getByLabelText("Search workspaces"), { target: { value: "Team 2" } });
		await waitFor(() =>
			expect(router.state.location.searchStr).toBe("?sort=workspace&desc=false&q=Team+2"),
		);
		await screen.findByText("Team 29");
		expect(screen.queryByText("Team 30")).toBeNull();

		fireEvent.click(screen.getByRole("button", { name: "Reset" }));
		await waitFor(() => expect(router.state.location.searchStr).toBe("?sort=workspace&desc=false"));
		await screen.findByText("Team 01");
	});

	it("reads values it cannot use as the defaults, and a page past the end as the last page", async () => {
		mockManyWorkspaces();
		const { router } = renderRouteAtWithRouter(
			"/admin/settings/usage?page=99&sort=bogus&desc=maybe",
		);

		await screen.findByText("Team 05", undefined, ROUTE_RENDER_WAIT);
		const rows = await workspaceRows();
		expect(rows).toStrictEqual(["Team 05", "Team 04", "Team 03", "Team 02", "Team 01"]);
		expect(
			screen.getByRole("columnheader", { name: "Spend (Shared models)" }).getAttribute("aria-sort"),
		).toBe("descending");
		// Read, not rewritten: the address changes only when the reader changes the view.
		expect(router.state.location.search).toMatchObject({ page: 99 });
	});
});
