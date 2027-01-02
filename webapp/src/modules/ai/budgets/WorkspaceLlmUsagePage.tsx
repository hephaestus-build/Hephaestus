import { Link } from "@tanstack/react-router";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import { StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import type { PanelState } from "@/lib/panel-state";

import { LlmUsageByJobTypeTable } from "@/modules/ai/usage/LlmUsageBreakdownTables";
import { MonthNavigator } from "@/modules/ai/usage/MonthNavigator";
import { WorkspaceUsageReport } from "./WorkspaceUsageReport";

export type UsageView = PanelState<{ report: WorkspaceLlmUsageReport }>;

export interface WorkspaceLlmUsagePageProps {
	month: string;
	isCurrentMonth: boolean;
	canGoNext: boolean;
	workspaceSlug: string;
	view: UsageView;
	onEditOwnProviderCap: () => void;
	/** The instant the projection is measured against. */
	now: Date;
}

export function WorkspaceLlmUsagePage({
	month,
	isCurrentMonth,
	canGoNext,
	workspaceSlug,
	view,
	onEditOwnProviderCap,
	now,
}: WorkspaceLlmUsagePageProps) {
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["workspace-ai-usage"]}
				description="Track model spend and usage for this workspace."
				actions={
					<MonthNavigator
						month={month}
						canGoNext={canGoNext}
						renderMonthLink={(nextMonth, props) => (
							<Link
								{...props}
								to="/w/$workspaceSlug/admin/usage"
								params={{ workspaceSlug }}
								search={(previous) => ({ ...previous, month: nextMonth })}
								resetScroll={false}
							/>
						)}
					/>
				}
			/>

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
		<LoadingRegion label="Loading model usage…">
			<div className="space-y-8">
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
		</LoadingRegion>
	);
}
