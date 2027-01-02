import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import {
	getOrganizationLlmUsageReportOptions,
	getOrganizationWorkspaceLlmUsageReportOptions,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";

export function useOrganizationUsage(month: string) {
	const [expanded, setExpanded] = useState<AdminWorkspaceLlmUsage | null>(null);

	const listQuery = useQuery({
		...getOrganizationLlmUsageReportOptions({ query: { month } }),
		placeholderData: keepPreviousData,
	});
	const fx = listQuery.data?.fx;
	const detailQuery = useQuery({
		...getOrganizationWorkspaceLlmUsageReportOptions({
			path: { workspaceSlug: expanded?.workspaceSlug ?? "" },
			query: { month },
		}),
		enabled: expanded != null,
	});

	return {
		fx,
		table: {
			usage: panelState(listQuery, (data) => ({ status: "ready" as const, rows: data.workspaces })),
			expandedWorkspaceSlug: expanded?.workspaceSlug ?? null,
			detail: panelState(detailQuery, (report) => ({ status: "ready" as const, report })),
			onToggleDetails: (workspace: AdminWorkspaceLlmUsage) =>
				setExpanded((current) =>
					current?.workspaceSlug === workspace.workspaceSlug ? null : workspace,
				),
		},
	};
}
