import { HttpResponse, http } from "msw";

import type { AdminWorkspaceDetails, WorkspaceMembership } from "@/api/types.gen";
import {
	adminUsageReport,
	usageReport,
	withMonthTotals,
} from "@/areas/ai-models/admin/usage/fixtures";
import {
	orbitDetails,
	pilotServer,
	pilotWorkspaces,
	serverHealth,
	silentModeOff,
} from "@/stories/server-fixtures";

const workspaces: AdminWorkspaceDetails[] = pilotWorkspaces.map((workspace) => {
	if (workspace.id === orbitDetails.workspace.id) {
		return orbitDetails;
	}
	const noBudget = serverHealth.unchosenBudgetWorkspaceIds.includes(workspace.id);
	return {
		workspace,
		month: orbitDetails.month,
		usage: {
			...orbitDetails.usage,
			workspaceSlug: workspace.workspaceSlug,
			displayName: workspace.displayName,
			instanceBudgetChoice: noBudget ? "NOT_CHOSEN" : "LIMIT",
			instanceMonthlyBudgetUsd: noBudget ? undefined : 50,
			instanceTotalCostUsd: 0,
			events: 0,
		},
		sharedModels: [],
		integrations: [],
	};
});

const findWorkspace = (id: string | readonly string[] | undefined) =>
	workspaces.find(({ workspace }) => String(workspace.id) === id);

export function handlers(_role: WorkspaceMembership["role"], instanceAdmin: boolean) {
	if (!instanceAdmin) {
		return [];
	}
	return [
		http.get("*/admin/overview", () => HttpResponse.json(pilotServer)),
		http.get("*/admin/workspaces/health", () => HttpResponse.json(serverHealth)),
		http.get("*/admin/workspaces", () => HttpResponse.json(pilotWorkspaces)),
		http.get("*/admin/workspaces/:id", ({ params }) => {
			const details = findWorkspace(params.id);
			return details === undefined
				? new HttpResponse(null, { status: 404 })
				: HttpResponse.json(details);
		}),
		http.get("*/admin/workspaces/:id/usage", ({ params, request }) => {
			const details = findWorkspace(params.id);
			if (details === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			const month = new URL(request.url).searchParams.get("month") ?? details.month;
			const totals = details.usage;
			const report = withMonthTotals(usageReport(month), {
				instanceTotalCostUsd: totals.instanceTotalCostUsd,
			});
			return HttpResponse.json({
				...report,
				instanceMonthlyBudgetUsd: totals.instanceMonthlyBudgetUsd,
				instanceBudgetChoice: totals.instanceBudgetChoice,
				byJobType: totals.events === 0 ? [] : report.byJobType,
				byDay: totals.events === 0 ? [] : report.byDay,
			});
		}),
		http.get("*/admin/llm/usage", ({ request }) =>
			HttpResponse.json(
				adminUsageReport(
					new URL(request.url).searchParams.get("month") ?? orbitDetails.month,
					workspaces.map(({ usage }) => usage),
				),
			),
		),
		http.get("*/admin/workspaces/:id/owner-candidates", () =>
			HttpResponse.json({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/admin/config-audit", () => HttpResponse.json({ content: [] })),
		http.get("*/admin/config-audit/count", () => HttpResponse.json({ total: 0 })),
		http.get("*/admin/settings/silent-mode", () => HttpResponse.json(silentModeOff)),
		http.get("*/admin/restore-barrier", () =>
			HttpResponse.json({
				state: "NONE",
				sends: { content: [] },
				counts: [],
				someNotListed: false,
			}),
		),
		http.get("*/admin/research-disclosures/availability", () => HttpResponse.json(false)),
		http.get("*/admin/github-installations", () => HttpResponse.json([])),
	];
}
