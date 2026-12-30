import { UserRoundXIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { OwnActivitySource } from "@/api/types.gen";
import { previousPeriod, type ActivityPeriod } from "@/areas/work/activity/activity-period";

import { overviewOf, tallyOf } from "@/areas/work/activity/activity-tally";
import {
	ActivityGroups,
	NativeTrends,
	type GroupState,
	type SummaryState,
} from "@/areas/work/activity/ActivityGroups";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import { TabsContent } from "@/components/ui/tabs";

import type { PersonalActivityView } from "@/areas/work/activity/activity-search";
import { ActivityTiles } from "@/areas/work/activity/ActivityTiles";
import { ActivityViews } from "@/areas/work/activity/ActivityViews";
import type { ActivityWorkLogState } from "@/areas/work/activity/ActivityWorkLog";
import { LazyNeedsYou, LazyOpenWork } from "@/areas/work/activity/LazyActivityLists";
import type { OpenWorkReviewNow, OpenWorkState } from "@/areas/work/activity/OpenWorkSections";

import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { ActivityPeriodSection } from "@/areas/work/activity/ActivityPeriodSection";
import {
	ActivityRepositories,
	memberRepositoryState,
} from "@/areas/work/activity/ActivityRepositories";
import type { WorkTableState } from "@/areas/work/work-table";
import { WorkList, type WorkListProps } from "@/areas/work/WorkList";
import { WorkTable, type WorkTableProps } from "@/areas/work/WorkTable";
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

/** The page starts with what waits for the reader, the charts and the table. The other views are the lists at their own address. */
export type YourWorkView = "overview" | PersonalActivityView;

export interface ActivityPageProps extends OverviewLinks {
	view: YourWorkView;
	onViewChange: (view: PersonalActivityView) => void;
	toolFilter?: ReactNode;
	itemsOnly?: boolean;
	groups?: GroupState<OwnActivitySource>;
	summary?: SummaryState;
	account: ActivityAccount;
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	openWork: OpenWorkState;
	overview: ActivityOverviewState;
	timeline: ActivityWorkLogState;
	reviewNow?: OpenWorkReviewNow;
	notice?: ReactElement;
	headingId?: string;
	/** The charts of the page. A chart that no read gives is not drawn. */
	charts: WorkOverviewData;
	/** A read of the charts failed: the charts that the other reads give stay. */
	chartsError?: ReadRetry & { error: unknown };
	/**
	 * The reader's open work: the pinned group is the list of what waits for the reader, over the
	 * charts, and the other groups are the table under them. Absent when no read gives it.
	 */
	table?: WorkTableState;
	/** The read cut a list, so the table does not hold all open work. */
	tableCut?: boolean;
	groupings: WorkTableProps["options"];
	rowItemLink?: WorkListProps["itemLink"];
}

interface OwnTrendsProps extends Pick<ActivityPageProps, "groups" | "overview" | "period"> {
	level: 2 | 3;
	/** The overview counts the requests in its cards and in "Activity". */
	hideRequests?: boolean;
}

function OwnTrends({ groups, overview, period, level, hideRequests }: OwnTrendsProps) {
	if (!groups) {
		return (
			<>
				<ActivityPeriodSection period={period}>
					<ActivityTiles state={overview} hideRequests={hideRequests} />
				</ActivityPeriodSection>
				<ActivityRepositories level={level} repositories={memberRepositoryState(overview)} />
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
						<ActivityTiles state={state} hideRequests={hideRequests} />
						<ActivityRepositories level={3} repositories={memberRepositoryState(state)} />
					</div>
				);
			}}
		</ActivityGroups>
	);
}

export function ActivityPage({
	view: requestedView,
	onViewChange,
	toolFilter,
	itemsOnly = false,
	groups,
	summary,
	account,
	period,
	onPeriodChange,
	openWork,
	overview,
	timeline,
	reviewNow,
	notice,
	headingId,
	charts,
	chartsError,
	table,
	tableCut = false,
	groupings,
	rowItemLink,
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
	if (requestedView === "overview") {
		const attention = table?.status === "ready" ? table.pinned : undefined;
		const nothingWaits = table?.status === "ready" && attention === undefined;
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
					{/* The open work is one read: while it is not there, the page says so once, here. */}
					{table && table.status !== "ready" && <WorkList state={table} />}
					{attention && (
						<Section size="lg" title={attention.name}>
							<WorkList state={attention.rows} itemLink={rowItemLink} hideTime />
						</Section>
					)}
					{nothingWaits && (
						<p className="text-sm text-muted-foreground">Nothing needs your attention</p>
					)}
					<div className="space-y-3">
						{chartsError && (
							<QueryErrorAlert title="We could not load all charts" {...chartsError} />
						)}
						<WorkOverview
							state={{ status: "ready", overview: charts }}
							trends={
								itemsOnly ? undefined : (
									<Section size="md" level={3} title="Trends">
										<OwnTrends
											groups={groups}
											overview={overview}
											period={period}
											level={3}
											hideRequests
										/>
									</Section>
								)
							}
							{...links}
						/>
					</div>
					{table?.status === "ready" && (
						<div className="space-y-3 empty:hidden">
							{table.groups.length > 0 && (
								<WorkTable
									groupBy="type"
									options={groupings}
									state={{ ...table, pinned: undefined }}
									itemLink={rowItemLink}
								/>
							)}
							{tableCut && (
								<p className="text-sm text-muted-foreground">
									Only the most recently updated work is included.
								</p>
							)}
						</div>
					)}
				</div>
			</WorkFrame>
		);
	}
	const viewer = openWork.status === "ready" ? openWork.openWork.viewerId : undefined;
	const userId = overview.status === "ready" ? overview.overview.userId : viewer;
	const view = itemsOnly && requestedView !== "trends" ? "timeline" : requestedView;
	return (
		<PageLayout>
			{header}
			{notice}
			{!itemsOnly && view === "timeline" && <LazyNeedsYou state={openWork} groups={groups} />}
			<ActivityViews
				view={view}
				onViewChange={onViewChange}
				itemsOnly={itemsOnly}
				subject={{ people: "you", userId }}
				timeline={timeline}
				filters={toolFilter}
				period={period}
				onPeriodChange={onPeriodChange}
				updating={
					view === "trends"
						? overview.status === "ready" && overview.stale
						: timeline.status === "ready" && timeline.stale
				}
			>
				<TabsContent value="trends">
					<div className="space-y-8">
						{!itemsOnly && (
							<OwnTrends groups={groups} overview={overview} period={period} level={2} />
						)}
						{summary && <NativeTrends state={summary} period={period} />}
					</div>
				</TabsContent>
				<TabsContent value="open">
					<div className="space-y-8">
						{groups ? (
							<ActivityGroups state={groups}>
								{(group) => (
									<LazyOpenWork
										state={{ status: "ready", openWork: group.openWork }}
										reviewNow={reviewNow}
									/>
								)}
							</ActivityGroups>
						) : (
							<LazyOpenWork state={openWork} reviewNow={reviewNow} />
						)}
					</div>
				</TabsContent>
			</ActivityViews>
		</PageLayout>
	);
}
