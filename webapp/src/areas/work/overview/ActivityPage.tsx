import { UserRoundXIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { OwnActivitySource } from "@/api/types.gen";
import { previousPeriod, type ActivityPeriod } from "@/areas/work/activity/activity-period";

import { overviewOf, tallyOf } from "@/areas/work/activity/activity-tally";
import { ActivityGroups, type GroupState } from "@/areas/work/activity/ActivityGroups";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import { ActivityTiles } from "@/areas/work/activity/ActivityTiles";

import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { ActivityPeriodSection } from "@/areas/work/activity/ActivityPeriodSection";
import {
	ActivityRepositories,
	memberRepositoryState,
} from "@/areas/work/activity/ActivityRepositories";
import { Section } from "@/components/patterns/page/Section";
import { WorkFrame } from "@/integrations/levels/WorkFrame";
import type { OverviewLinks, WorkOverviewData } from "./work-overview";
import { WorkOverview } from "./WorkOverview";

/** Whose activity the page reads: the membership determines which account prompt applies. */
export type ActivityAccount =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** The workspace knows no provider account for this person. `settingsLink` leads to where one is connected. */
	| { status: "none"; settingsLink?: ReactElement }
	| { status: "ready" };

export interface ActivityPageProps extends OverviewLinks {
	toolFilter?: ReactNode;
	itemsOnly?: boolean;
	groups?: GroupState<OwnActivitySource>;
	account: ActivityAccount;
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	overview: ActivityOverviewState;
	notice?: ReactElement;
	headingId?: string;
	/** The charts of the page. A chart that no read gives is not drawn. */
	charts: WorkOverviewData;
	/** A read of the charts failed: the charts that the other reads give stay. */
	chartsError?: ReadRetry & { error: unknown };
	/** What waits for the reader, over the charts. */
	attention?: ReactNode;
	/** The work of the page in groups, under the charts. */
	table?: ReactNode;
}

type OwnTrendsProps = Pick<ActivityPageProps, "groups" | "overview" | "period">;

/** The page counts the requests in its cards and in "Activity", so the trends leave them out. */
function OwnTrends({ groups, overview, period }: OwnTrendsProps) {
	if (!groups) {
		return (
			<>
				<ActivityPeriodSection period={period}>
					<ActivityTiles state={overview} hideRequests />
				</ActivityPeriodSection>
				<ActivityRepositories level={3} repositories={memberRepositoryState(overview)} />
			</>
		);
	}
	return (
		<ActivityGroups state={groups}>
			{({ current, previous }) => {
				const before = previousPeriod(period, current);
				const state: ActivityOverviewState = {
					status: "ready",
					overview: overviewOf(current),
					stale: false,
					span: current,
					previous:
						before && previous
							? {
									name: before.name,
									tally: tallyOf(previous.counts, previous.breakdown),
								}
							: undefined,
				};
				return (
					<div className="space-y-6">
						<ActivityTiles state={state} hideRequests />
						<ActivityRepositories level={3} repositories={memberRepositoryState(state)} />
					</div>
				);
			}}
		</ActivityGroups>
	);
}

export function ActivityPage({
	toolFilter,
	itemsOnly = false,
	groups,
	account,
	period,
	onPeriodChange,
	overview,
	notice,
	headingId,
	charts,
	chartsError,
	attention,
	table,
	...links
}: ActivityPageProps) {
	const header = <PageHeader title={PAGE_LABELS.activity} headingId={headingId} />;
	if (account.status === "error") {
		return (
			<PageLayout>
				{header}
				<QueryErrorAlert
					error={account.error}
					title="We could not load your membership in this workspace"
					pending={account.pending}
					onRetry={account.onRetry}
				/>
			</PageLayout>
		);
	}
	if (!itemsOnly && account.status === "none") {
		const { settingsLink } = account;
		return (
			<PageLayout>
				{header}
				{toolFilter}
				<EmptyState
					headingLevel={2}
					icon={<UserRoundXIcon />}
					title={settingsLink ? "No connected account" : "No code activity to show"}
					description={
						settingsLink
							? "Connect an account you use for your work to see your activity."
							: "Activity here covers work, reviews and issues."
					}
					action={settingsLink}
				/>
			</PageLayout>
		);
	}
	return (
		<WorkFrame
			title={PAGE_LABELS.activity}
			headingId={headingId}
			filters={toolFilter}
			period={
				<ActivityPeriodPicker
					period={period}
					onPeriodChange={onPeriodChange}
					updating={overview.status === "ready" && overview.stale}
				/>
			}
			summary={notice}
		>
			<div className="space-y-8">
				{attention}
				<div className="space-y-3">
					{chartsError && <QueryErrorAlert title="We could not load all charts" {...chartsError} />}
					<WorkOverview
						state={{ status: "ready", overview: charts }}
						trends={
							itemsOnly ? undefined : (
								<Section size="md" level={3} title="Trends">
									<OwnTrends groups={groups} overview={overview} period={period} />
								</Section>
							)
						}
						{...links}
					/>
				</div>
				{table}
			</div>
		</WorkFrame>
	);
}
