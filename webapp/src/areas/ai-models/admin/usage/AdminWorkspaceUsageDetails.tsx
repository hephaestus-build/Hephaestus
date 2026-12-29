import { Link } from "@tanstack/react-router";
import { useState, type ReactElement } from "react";

import type { AdminWorkspaceLlmUsage, WorkspaceLlmUsageReport } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import type { PanelState } from "@/lib/panel-state";

import { BudgetNotChosenAlert } from "./BudgetNotChosenAlert";
import { BudgetPaceAlert } from "./BudgetPaceAlert";
import { ExpiredDetailsNote } from "./ExpiredDetailsNote";
import type { Fx } from "./fx";
import { LlmUsageByDayTable, LlmUsageByJobTypeTable } from "./LlmUsageBreakdownTables";
import { UnavailableCostAlert } from "./UnavailableCostAlert";
import { usageAlerts } from "./usage-alerts";
import {
	dailySpendMatchesTotal,
	formatMonthLabel,
	hasBreakdown,
	hasExpiredDetails,
	projectBudget,
	pursesOf,
} from "./usage-utils";
import WorkspaceUsageTrend from "./WorkspaceUsageTrend";

type UsageDetail = PanelState<{ report: WorkspaceLlmUsageReport }>;

interface AdminWorkspaceUsageDetailsProps {
	workspace: AdminWorkspaceLlmUsage;
	detail: UsageDetail;
	/** The table's own rate, not the detail report's: nothing enforces that the two responses agree. */
	fx: Fx;
	month: string;
	now: Date;
	isCurrentMonth: boolean;
	monthControl?: ReactElement;
}

export function AdminWorkspaceUsageDetails({
	workspace,
	detail,
	fx,
	month,
	now,
	isCurrentMonth,
	monthControl,
}: AdminWorkspaceUsageDetailsProps) {
	const [view, setView] = useState<"daily" | "running">("daily");
	const report = detail.status === "ready" ? detail.report : undefined;
	const purses = pursesOf(report ?? workspace);
	const alerts = report == null ? [] : usageAlerts(report, isCurrentMonth);
	const detailsExpired = report != null && hasExpiredDetails(report, purses, isCurrentMonth);
	const hasTables = report == null || hasBreakdown(report) || !detailsExpired;
	return (
		<Section
			level={3}
			title={hasTables && detail.status !== "error" ? "By day" : "Spend"}
			description={monthControl == null ? formatMonthLabel(month) : undefined}
			actions={
				<div className="flex flex-wrap items-center gap-2">
					{monthControl}
					{hasTables && report && purses.some((purse) => dailySpendMatchesTotal(report, purse)) ? (
						<FilterToggle
							label="Spend"
							options={[
								{ value: "daily", label: "Daily" },
								{ value: "running", label: "Month to date" },
							]}
							value={view}
							onChange={setView}
						/>
					) : undefined}
				</div>
			}
		>
			{detail.status === "error" ? (
				<QueryErrorAlert
					error={detail.error}
					title={`We could not load usage details for ${workspace.displayName}`}
					pending={detail.pending}
					onRetry={detail.onRetry}
				/>
			) : (
				<div className="space-y-8">
					{alerts.length > 0 && (
						<div className="space-y-4">
							{alerts.map((alert) => {
								if (alert.kind === "BUDGET_NOT_CHOSEN") {
									return (
										<BudgetNotChosenAlert
											key={`not-chosen-${alert.purse}`}
											purse={alert.purse}
											subjectName={workspace.displayName}
										/>
									);
								}
								if (alert.kind === "NEAR_CAP") {
									return (
										<BudgetPaceAlert
											key={alert.purse}
											purse={alert.purse}
											subjectName={workspace.displayName}
											percent={alert.percent}
											spendUsd={alert.spendUsd}
											capUsd={alert.capUsd}
											projection={projectBudget(alert.spendUsd, alert.capUsd, month, now)}
											fx={fx}
										/>
									);
								}
								return (
									<UnavailableCostAlert key="unavailable-cost" uses={alert.uses}>
										Set rates for shared models in{" "}
										<Link to="/admin/settings/models" className="underline underline-offset-4">
											AI models
										</Link>
										. {workspace.displayName}’s admins set rates for its own models.
									</UnavailableCostAlert>
								);
							})}
						</div>
					)}
					{detailsExpired && <ExpiredDetailsNote hasTables={hasTables} />}
					{hasTables && (
						<>
							{report &&
								purses.map((purse) => (
									<WorkspaceUsageTrend
										key={purse}
										report={report}
										purse={purse}
										now={now}
										daily={view === "daily"}
									/>
								))}
							<Collapsible>
								<CollapsibleSummary>By use</CollapsibleSummary>
								<CollapsibleContent>
									<LlmUsageByJobTypeTable report={report} purses={purses} />
								</CollapsibleContent>
							</Collapsible>
							<Collapsible id="daily-spend">
								<CollapsibleSummary>Daily spend table</CollapsibleSummary>
								<CollapsibleContent>
									<LlmUsageByDayTable report={report} purses={purses} />
								</CollapsibleContent>
							</Collapsible>
						</>
					)}
				</div>
			)}
		</Section>
	);
}
