import {
	keepPreviousData,
	useQueries,
	useMutation,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { createFileRoute, retainSearchParams } from "@tanstack/react-router";
import { useRef, useState } from "react";
import { usageWindows, type ReviewCharge } from "@/areas/ai-models/admin/usage/usage-breakdown";
import { ReviewCosts } from "@/areas/ai-models/admin/usage/UsageExplorer";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";

import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { panelState, combineReadFailures } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

import {
	getLlmUsageReportOptions,
	getReviewOptions,
	getUsageBreakdownOptions,
	getMentoringActivityOptions,
	getLlmUsageReportQueryKey,
	updateWorkspaceLlmBudgetMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	monthOf,
	USAGE_SEARCH_PARAMS,
	workspaceUsageSearchSchema,
} from "@/areas/ai-models/admin/usage/usage-search";
import {
	addMonths,
	canStepForwardFrom,
	isCurrentMonthUtc,
} from "@/areas/ai-models/admin/usage/usage-utils";
import {
	type UsageView,
	WorkspaceLlmUsagePage,
} from "@/areas/ai-models/admin/usage/WorkspaceLlmUsagePage";
import { WorkspaceSetOwnProviderBudgetDialog } from "@/areas/ai-models/admin/usage/WorkspaceSetOwnProviderBudgetDialog";
import { useNow } from "@/hooks/use-now";
import { workspaceAdminHead } from "@/lib/page-title";

import { problemDetailOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/models/usage")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	head: workspaceAdminHead(PAGE_LABELS["workspace-ai-usage"]),
	component: AdminUsageContainer,
	validateSearch: workspaceUsageSearchSchema,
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

	const reportOptions = getLlmUsageReportOptions({ path: { workspaceSlug }, query: { month } });
	const reportQuery = useQuery({
		...reportOptions,
		placeholderData: keepPreviousData,
	});
	useQueryReadRefusal(reportOptions.queryKey, reportQuery.isError, reportQuery.error);
	const report = reportQuery.data;
	const previousOptions = getLlmUsageReportOptions({
		path: { workspaceSlug },
		query: { month: addMonths(month, -1) },
	});
	const previous = useQuery({
		...previousOptions,
		enabled: report?.month === month && report.byDay.length > 0,
	});
	useQueryReadRefusal(previousOptions.queryKey, previous.isError, previous.error);
	const view: UsageView = reportQuery.isPlaceholderData
		? { status: "loading" }
		: panelState(reportQuery, (data) => ({ status: "ready" as const, report: data }));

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
	const { range } = Route.useSearch();
	const navigate = Route.useNavigate();
	const { hasAdminMembership, chromeWorkspaceSlug } = useWorkspaceAccess();
	const member = chromeWorkspaceSlug === workspaceSlug && hasAdminMembership;
	const path = { workspaceSlug };
	const windows = usageWindows(month, range, now.getTime());
	const charges = getUsageBreakdownOptions({ path, query: windows.current });
	const activity = getMentoringActivityOptions({ path, query: windows.current });
	const period = useQuery({ ...charges, enabled: member });
	const runs = useQuery({ ...activity, enabled: member });
	const prior = useQuery({
		...getUsageBreakdownOptions({ path, query: windows.previous }),
		enabled: member && windows.previous !== undefined,
	});
	const priorRuns = useQuery({
		...getMentoringActivityOptions({ path, query: windows.previous }),
		enabled: member && windows.previous !== undefined,
	});
	useQueryReadRefusal(charges.queryKey, period.isError, period.error);
	useQueryReadRefusal(activity.queryKey, runs.isError, runs.error);
	const unavailable = combineReadFailures([runs, prior, priorRuns]);

	return (
		<>
			{member && unavailable && (
				<QueryErrorAlert
					title="We could not load run time or the previous period"
					{...unavailable}
				/>
			)}
			<WorkspaceLlmUsagePage
				resources={
					member
						? {
								range,
								onRangeChange: (next) => {
									void navigate({
										search: (before) => ({ ...before, range: next }),
										resetScroll: false,
									});
								},
								state: panelState(period, (usage) => ({
									status: "ready" as const,
									usage,
									days: runs.isError ? undefined : runs.data?.days,
								})),
								previous:
									windows.previous && !prior.isError && prior.data
										? {
												usage: prior.data,
												days: priorRuns.isError ? undefined : priorRuns.data?.days,
											}
										: undefined,
								reviewList: (rows) => (
									<ExpensiveReviews
										key={rows[0]?.id}
										workspaceSlug={workspaceSlug}
										charges={rows}
									/>
								),
							}
						: undefined
				}
				month={month}
				now={now}
				isCurrentMonth={isCurrentMonth}
				canGoNext={canGoNext}
				workspaceSlug={workspaceSlug}
				view={view}
				previous={previous.isSuccess ? previous.data : undefined}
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

function ExpensiveReviews({
	workspaceSlug,
	charges,
}: {
	workspaceSlug: string;
	charges: ReviewCharge[];
}) {
	const details = useQueries({
		queries: charges.map(({ id }) => getReviewOptions({ path: { workspaceSlug, reviewId: id } })),
	});
	const failure = combineReadFailures(details);
	const titles = new Map<string, string>();
	for (const query of details) {
		if (query.data && !query.isError) {
			const { id, item } = query.data;
			titles.set(id, item.title ?? item.label);
		}
	}
	return (
		<>
			{failure && <QueryErrorAlert title="We could not load some review names" {...failure} />}
			<ReviewCosts workspaceSlug={workspaceSlug} charges={charges} titles={titles} />
		</>
	);
}
