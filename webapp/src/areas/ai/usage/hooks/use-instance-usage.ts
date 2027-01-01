import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import {
	adminGetLlmUsageReportOptions,
	getLlmUsageReportOptions,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";

export function useInstanceUsage(month: string) {
	const [expanded, setExpanded] = useState<AdminWorkspaceLlmUsage | null>(null);

	const listQuery = useQuery({
		...adminGetLlmUsageReportOptions({ query: { month } }),
		placeholderData: keepPreviousData,
	});
	const fx = listQuery.data?.fx;
	const detailQuery = useQuery({
		...getLlmUsageReportOptions({
			path: { workspaceSlug: expanded?.workspaceSlug ?? "" },
			query: { month },
		}),
		enabled: expanded != null,
	});

	return {
		fx,
		currentReport: !listQuery.isPlaceholderData && !listQuery.isError ? listQuery.data : undefined,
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
