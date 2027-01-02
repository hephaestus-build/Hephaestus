import { createFileRoute, Link, retainSearchParams } from "@tanstack/react-router";
import { useInstanceBudget } from "@/areas/ai/budgets/hooks/use-instance-budget";
import { InstallationBudget } from "@/areas/ai/usage/admin/InstallationBudget";
import { MonthNavigator } from "@/areas/ai/usage/admin/MonthNavigator";
import {
	monthOf,
	USAGE_SEARCH_PARAMS,
	usageSearchSchema,
} from "@/areas/ai/usage/admin/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";
import { useInstanceUsage } from "@/areas/ai/usage/hooks/use-instance-usage";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/admin/usage")({
	head: instanceAdminHead(PAGE_LABELS["instance-ai-usage"]),
	component: AdminInstanceUsagePage,
	validateSearch: usageSearchSchema,
	search: { middlewares: [retainSearchParams(USAGE_SEARCH_PARAMS)] },
});

function AdminInstanceUsagePage() {
	const search = Route.useSearch();
	const month = monthOf(search);
	const installationBudget = useInstanceBudget();
	const { fx, currentReport, report } = useInstanceUsage(month);
	const canGoNext = canStepForwardFrom(month);
	const isCurrentMonth = isCurrentMonthUtc(month);

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["instance-ai-usage"]}
				description="Review what shared models cost and set the limit of the installation."
				actions={
					<MonthNavigator
						month={month}
						canGoNext={canGoNext}
						renderMonthLink={(nextMonth, props) => (
							<Link
								{...props}
								from={Route.fullPath}
								to="/admin/usage"
								search={(previous) => ({ ...previous, month: nextMonth })}
								resetScroll={false}
							/>
						)}
					/>
				}
			/>

			{currentReport && (
				<InstallationBudget
					installation={currentReport.installation}
					organizations={currentReport.organizations}
					fx={fx}
					current={isCurrentMonth}
					{...installationBudget}
				/>
			)}
			{report.status === "loading" && <Skeleton className="h-48 w-full" />}
			{report.status === "error" && (
				<QueryErrorAlert
					error={report.error}
					title="We could not load AI usage"
					pending={report.pending}
					onRetry={report.onRetry}
				/>
			)}
		</PageLayout>
	);
}
