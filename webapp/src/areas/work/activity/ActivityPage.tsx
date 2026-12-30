import { UserRoundXIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { OwnActivitySource } from "@/api/types.gen";
import { previousPeriod, type ActivityPeriod } from "./activity-period";

import { overviewOf, tallyOf } from "./activity-tally";
import { ActivityGroups, NativeTrends, type GroupState, type SummaryState } from "./ActivityGroups";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { TabsContent } from "@/components/ui/tabs";
import type { ActivityOverviewState } from "./activity-buckets";

import type { PersonalActivityView } from "./activity-search";
import { ActivityTiles } from "./ActivityTiles";
import { ActivityViews, ActivityPeriodSection } from "./ActivityViews";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import {
	type OpenWorkReviewNow,
	NeedsYou,
	OpenWorkSections,
	type OpenWorkState,
} from "./OpenWorkSections";
import { ActivityRepositories, memberRepositoryState } from "./PersonActivitySections";

/** Whose activity the page reads: the membership determines which account prompt applies. */
export type ActivityAccount =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** The workspace knows no provider account for this person. `settingsLink` leads to where one is connected. */
	| { status: "none"; settingsLink?: ReactElement }
	| { status: "ready" };

export interface ActivityPageProps {
	view: PersonalActivityView;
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
	/** Absent where the workspace reviews no practices, or the reader may not ask on your behalf. */
	reviewNow?: OpenWorkReviewNow;
	/** Above the open work, such as the way to a review just requested from it. */
	notice?: ReactElement;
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
}: ActivityPageProps) {
	const header = <PageHeader title={PAGE_LABELS.activity} />;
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
	const viewer = openWork.status === "ready" ? openWork.openWork.viewerId : undefined;
	const userId = overview.status === "ready" ? overview.overview.userId : viewer;
	const view = itemsOnly && requestedView !== "trends" ? "timeline" : requestedView;
	return (
		<PageLayout>
			{header}
			{notice}
			{!itemsOnly && view === "timeline" && <NeedsYou state={openWork} groups={groups} />}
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
						{!itemsOnly &&
							(groups ? (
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
												<ActivityTiles state={state} />
												<ActivityRepositories
													level={3}
													repositories={memberRepositoryState(state)}
												/>
											</div>
										);
									}}
								</ActivityGroups>
							) : (
								<>
									<ActivityPeriodSection period={period}>
										<ActivityTiles state={overview} />
									</ActivityPeriodSection>
									<ActivityRepositories level={2} repositories={memberRepositoryState(overview)} />
								</>
							))}
						{summary && <NativeTrends state={summary} period={period} />}
					</div>
				</TabsContent>
				<TabsContent value="open">
					<div className="space-y-8">
						{groups ? (
							<ActivityGroups state={groups}>
								{(group) => (
									<OpenWorkSections
										state={{ status: "ready", openWork: group.openWork }}
										reviewNow={reviewNow}
									/>
								)}
							</ActivityGroups>
						) : (
							<OpenWorkSections state={openWork} reviewNow={reviewNow} />
						)}
					</div>
				</TabsContent>
			</ActivityViews>
		</PageLayout>
	);
}
