import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, retainSearchParams } from "@tanstack/react-router";
import { useRef, useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

import {
	getLlmUsageReportOptions,
	getLlmUsageReportQueryKey,
	updateWorkspaceLlmBudgetMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	monthOf,
	USAGE_SEARCH_PARAMS,
	usageSearchSchema,
} from "@/areas/ai-models/admin/usage/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai-models/admin/usage/usage-utils";
import {
	type UsageView,
	WorkspaceLlmUsagePage,
} from "@/areas/ai-models/admin/usage/WorkspaceLlmUsagePage";
import { WorkspaceSetOwnProviderBudgetDialog } from "@/areas/ai-models/admin/usage/WorkspaceSetOwnProviderBudgetDialog";
import { useNow } from "@/hooks/use-now";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/models/usage")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	head: workspaceAdminHead(PAGE_LABELS["workspace-ai-usage"]),
	component: AdminUsageContainer,
	validateSearch: usageSearchSchema,
	search: { middlewares: [retainSearchParams(USAGE_SEARCH_PARAMS)] },
});

function AdminUsageContainer() {
	const queryClient = useQueryClient();
	const { workspaceSlug } = Route.useParams();
	const month = monthOf(Route.useSearch());
	const [isEditingOwnProviderCap, setIsEditingOwnProviderCap] = useState(false);
	const isCapDialogOnScreenRef = useRef(false);
	const editOwnProviderCap = (isEditing: boolean) => {
		isCapDialogOnScreenRef.current = isEditing;
		setIsEditingOwnProviderCap(isEditing);
	};

	const reportQuery = useQuery({
		...getLlmUsageReportOptions({ path: { workspaceSlug }, query: { month } }),
		placeholderData: keepPreviousData,
	});
	const report = reportQuery.data;
	const view: UsageView = panelState(reportQuery, (data) => ({
		status: "ready" as const,
		report: data,
	}));

	const updateOwnProviderCap = useMutation({
		...updateWorkspaceLlmBudgetMutation(),
		onSuccess: (_data, variables) => {
			void queryClient.invalidateQueries({
				queryKey: getLlmUsageReportQueryKey({ path: { workspaceSlug } }),
			});
			toast.success(
				variables.body.unlimited === true
					? "No limit saved. New calls resume within a minute."
					: "Cap saved. New calls resume within a minute.",
			);
			editOwnProviderCap(false);
		},
		onError: (saveError) => {
			if (!isCapDialogOnScreenRef.current) {
				toast.error("We could not save the cap", { description: problemDetailOf(saveError) });
			}
		},
	});

	const isCurrentMonth = isCurrentMonthUtc(month);
	const canGoNext = canStepForwardFrom(month);
	const now = new Date(useNow());

	return (
		<>
			<WorkspaceLlmUsagePage
				month={month}
				now={now}
				isCurrentMonth={isCurrentMonth}
				canGoNext={canGoNext}
				workspaceSlug={workspaceSlug}
				view={view}
				onEditOwnProviderCap={() => editOwnProviderCap(true)}
			/>
			<WorkspaceSetOwnProviderBudgetDialog
				open={isEditingOwnProviderCap}
				currentCapUsd={report?.ownProviderMonthlyBudgetUsd ?? null}
				currentChoice={report?.ownProviderBudgetChoice ?? "NOT_CHOSEN"}
				fx={report?.fx}
				isCurrentMonth={isCurrentMonth}
				pending={updateOwnProviderCap.isPending}
				serverError={
					updateOwnProviderCap.error == null
						? null
						: problemDetailOf(updateOwnProviderCap.error, "We could not save the cap")
				}
				onOpenChange={(open) => {
					if (!open) {
						editOwnProviderCap(false);
						updateOwnProviderCap.reset();
					}
				}}
				onSubmit={(monthlyBudgetUsd) =>
					updateOwnProviderCap.mutate({
						path: { workspaceSlug },
						body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
					})
				}
			/>
		</>
	);
}
