import { HistoryIcon, UserRoundXIcon } from "lucide-react";
import { lazy, Suspense, type ReactElement } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { getProviderTerms, type ProviderType } from "@/lib/provider/provider-terms";

import type { ActivityOverviewState } from "./activity-buckets";
import type { ActivityPeriod } from "./activity-period";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import type { ActivityRepositoryTableProps } from "./ActivityRepositoryTable";
import { ActivityTiles } from "./ActivityTiles";
import type { ActivityWeekPicker } from "./ActivityWeeklySummary";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { type OpenWorkReviewNow, OpenWorkSections, type OpenWorkState } from "./OpenWorkSections";
import { PersonActivitySections, memberRepositoryState } from "./PersonActivitySections";

const ActivityWeeklySummary = lazy(async () => {
	const { ActivityWeeklySummary: Component } = await import("./ActivityWeeklySummary");
	return { default: Component };
});

/** Whose activity the page reads: the account's login in this workspace, once the membership says. */
export type ActivityAccount =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** The workspace knows no provider account for this person. `settingsLink` leads to where one is connected. */
	| { status: "none"; settingsLink: ReactElement }
	| { status: "ready"; login: string };

export interface ActivityPageProps {
	providerType: ProviderType;
	account: ActivityAccount;
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	openWork: OpenWorkState;
	reviews?: ReactElement;
	overview: ActivityOverviewState;
	timeline: ActivityWorkLogState;
	/** Absent where the workspace reviews no practices, or the reader may not ask on your behalf. */
	reviewNow?: OpenWorkReviewNow;
	/** Above the open work, such as the way to a review just requested from it. */
	notice?: ReactElement;
	repositoryFilter?: {
		options: readonly string[];
		selected: readonly string[];
		onChange: (selection: string[]) => void;
	};
	feedbackLink?: (workId: number) => ReactElement | undefined;
	feedbackFailure?: ReadRetry & { error: unknown };
	week: ActivityWeekPicker;
	selectedWeek?: { label: string; workLog: ActivityWorkLogState; clear: ReactElement };
	repositoryLink?: ActivityRepositoryTableProps["repositoryLink"];
	historyExcluded?: boolean;
	historyFailure?: { error: unknown; pending: boolean; onRetry: () => void };
}

/**
 * Your own activity, action before history: what needs you and what is assigned to you, then what
 * the period adds up to, by kind of work and by repository, then the timeline of the work you did.
 */
export function ActivityPage({
	providerType,
	account,
	period,
	onPeriodChange,
	openWork,
	reviews,
	overview,
	timeline,
	reviewNow,
	notice,
	repositoryFilter,
	feedbackLink,
	feedbackFailure,
	week,
	selectedWeek,
	repositoryLink,
	historyExcluded,
	historyFailure,
}: ActivityPageProps) {
	const header = <PageHeader title={PAGE_LABELS.activity} />;
	if (account.status === "error") {
		return (
			<PageLayout>
				{header}
				<QueryErrorAlert
					error={account.error}
					title="Couldn’t load your membership in this workspace"
					pending={account.pending}
					onRetry={account.onRetry}
				/>
			</PageLayout>
		);
	}
	if (account.status === "none") {
		const { settingsLink } = account;
		return (
			<PageLayout>
				{header}
				<EmptyState
					headingLevel={2}
					icon={<UserRoundXIcon />}
					title={providerType === "UNKNOWN" ? "No activity to show" : "No connected account"}
					description={
						providerType === "UNKNOWN"
							? undefined
							: `Connect your ${getProviderTerms(providerType).displayName} account to see your activity.`
					}
					action={providerType === "UNKNOWN" ? undefined : settingsLink}
				/>
				{reviews}
			</PageLayout>
		);
	}
	const login = account.status === "ready" ? account.login : undefined;
	const historyFailureAlert = historyFailure && (
		<QueryErrorAlert title="Couldn’t load the activity filters" {...historyFailure} />
	);
	return (
		<PageLayout>
			{header}
			{notice}
			{feedbackFailure && (
				<QueryErrorAlert title="Couldn’t load links to your feedback" {...feedbackFailure} />
			)}
			{repositoryFilter && (
				<FilterToolbar
					hasFilter={repositoryFilter.selected.length > 0}
					onReset={() => repositoryFilter.onChange([])}
				>
					<FacetMultiSelect
						title="Repository"
						options={repositoryFilter.options.map((value) => ({ value, label: value }))}
						selected={repositoryFilter.selected}
						onChange={repositoryFilter.onChange}
					/>
				</FilterToolbar>
			)}
			{repositoryFilter && repositoryFilter.selected.length > 0 && (
				<p className="text-sm text-muted-foreground">
					Repository filters apply to Needs your attention, Approved, Waiting on others and
					activity.
				</p>
			)}
			<OpenWorkSections
				reviews={reviews}
				state={openWork}
				providerType={providerType}
				reviewNow={reviewNow}
				feedbackLink={feedbackLink}
			/>
			{historyFailureAlert ??
				(historyExcluded === true ? (
					<EmptyState
						icon={<HistoryIcon />}
						title="Activity history is unavailable"
						description="History includes only repositories Hephaestus can verify all members can read. Open work reflects your own access."
						headingLevel={2}
					/>
				) : (
					<PersonActivitySections
						collapseEarlier
						level={2}
						period={period}
						periodActions={
							<ActivityPeriodPicker
								period={period}
								onPeriodChange={onPeriodChange}
								updating={
									(overview.status === "ready" && overview.stale) ||
									(timeline.status === "ready" && timeline.stale)
								}
							/>
						}
						summary={
							overview.status === "ready" && !overview.stale ? (
								<Suspense fallback={<p role="status">Loading weekly activity…</p>}>
									<ActivityWeeklySummary state={overview} providerType={providerType} week={week} />
								</Suspense>
							) : (
								<ActivityTiles state={overview} providerType={providerType} />
							)
						}
						repositories={memberRepositoryState(overview)}
						repositoryLink={repositoryLink}
						workLog={timeline}
						selectedWeek={selectedWeek}
						feedbackLink={feedbackLink}
						providerType={providerType}
						subject={{ people: "one", login }}
					/>
				))}
		</PageLayout>
	);
}
