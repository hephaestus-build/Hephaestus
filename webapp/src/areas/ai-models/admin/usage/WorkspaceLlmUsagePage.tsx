import { Link } from "@tanstack/react-router";
import { UsageExplorer, type UsageExplorerProps } from "./UsageExplorer";

import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import { StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import type { PanelState } from "@/lib/panel-state";

import { LlmUsageByJobTypeTable } from "./LlmUsageBreakdownTables";
import { MonthNavigator } from "./MonthNavigator";
import { WorkspaceUsageReport } from "./WorkspaceUsageReport";

export type UsageView = PanelState<{ report: WorkspaceLlmUsageReport }>;

export interface WorkspaceLlmUsagePageProps {
	month: string;
	resources?: Omit<UsageExplorerProps, "month">;
	isCurrentMonth: boolean;
	canGoNext: boolean;
	workspaceSlug: string;
	view: UsageView;
	previous?: WorkspaceLlmUsageReport;
	onEditOwnProviderCap: () => void;
	/** The instant the projection is measured against. */
	now: Date;
}

export function WorkspaceLlmUsagePage({
	month,
	resources,
	isCurrentMonth,
	canGoNext,
	workspaceSlug,
	view,
	previous,
	onEditOwnProviderCap,
	now,
}: WorkspaceLlmUsagePageProps) {
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["workspace-ai-usage"]} />
			{resources && (
				<UsageExplorer key={month + (resources.range ?? "")} month={month} {...resources} />
			)}
			<div className="flex items-center justify-between gap-2">
				<h2 className="text-lg font-semibold">Monthly budget</h2>
				<MonthNavigator
					month={month}
					canGoNext={canGoNext}
					renderMonthLink={(nextMonth, props) => (
						<Link
							{...props}
							to="/w/$workspaceSlug/models/usage"
							params={{ workspaceSlug }}
							search={(search) => ({ ...search, month: nextMonth })}
							resetScroll={false}
						/>
					)}
				/>
			</div>
			{view.status === "error" && (
				<QueryErrorAlert
					error={view.error}
					title="We could not load AI usage"
					pending={view.pending}
					onRetry={view.onRetry}
				/>
			)}
			{view.status === "loading" && <UsageSkeleton />}
			{view.status === "ready" && (
				<WorkspaceUsageReport
					report={view.report}
					previous={previous}
					month={month}
					isCurrentMonth={isCurrentMonth}
					workspaceSlug={workspaceSlug}
					onEditOwnProviderCap={onEditOwnProviderCap}
					now={now}
				/>
			)}
		</PageLayout>
	);
}

// Skeletons must not duplicate the report's landmark regions.
function UsageSkeleton() {
	return (
		<div className="space-y-8" aria-busy="true">
			<div className="space-y-3">
				<Skeleton className="h-7 w-40" />
				<div className="grid gap-4 md:grid-cols-2">
					{["shared", "provider"].map((slot) => (
						<StatTileSkeleton key={slot}>
							<Skeleton className="h-1.5 w-full" />
						</StatTileSkeleton>
					))}
				</div>
			</div>
			<div className="space-y-3">
				<Skeleton className="h-7 w-32" />
				<LlmUsageByJobTypeTable purses={["SHARED"]} />
			</div>
		</div>
	);
}
