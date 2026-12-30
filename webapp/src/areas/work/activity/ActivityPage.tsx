import { UserRoundXIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import type { ActivityOverviewState } from "./activity-buckets";
import { type ActivityPeriod, periodLabel } from "./activity-period";
import type { PersonalActivityView } from "./activity-search";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTiles } from "./ActivityTiles";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { type OpenWorkReviewNow, OpenWorkSections, type OpenWorkState } from "./OpenWorkSections";
import {
	ActivityItemsSection,
	PersonActivityTrends,
	memberRepositoryState,
} from "./PersonActivitySections";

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
	sourcePicker?: ReactNode;
	itemsOnly?: boolean;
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
	sourcePicker,
	itemsOnly = false,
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
	const view = itemsOnly ? "timeline" : requestedView;
	const items = (
		<ActivityItemsSection
			level={2}
			title={periodLabel(period)}
			workLog={timeline}
			subject={{ people: "one", userId }}
		/>
	);
	return (
		<PageLayout>
			{header}
			{notice}
			<div className="flex flex-wrap items-center justify-between gap-3">
				{sourcePicker}
				{view !== "open" && (
					<ActivityPeriodPicker
						period={period}
						onPeriodChange={onPeriodChange}
						updating={
							view === "trends"
								? overview.status === "ready" && overview.stale
								: timeline.status === "ready" && timeline.stale
						}
					/>
				)}
			</div>
			{itemsOnly ? (
				items
			) : (
				<Tabs<PersonalActivityView>
					value={view}
					onValueChange={(next) => {
						if (next !== null) {
							onViewChange(next);
						}
					}}
				>
					<TabsList variant="line" aria-label="Your work">
						<TabsTrigger value="timeline">By item</TabsTrigger>
						<TabsTrigger value="trends">Trends</TabsTrigger>
						<TabsTrigger value="open">Open work</TabsTrigger>
					</TabsList>
					<TabsContent value="timeline">{items}</TabsContent>
					<TabsContent value="trends">
						<div className="space-y-8">
							<PersonActivityTrends
								level={2}
								period={period}
								summary={<ActivityTiles state={overview} />}
								repositories={memberRepositoryState(overview)}
							/>
						</div>
					</TabsContent>
					<TabsContent value="open">
						<div className="space-y-8">
							<OpenWorkSections state={openWork} reviewNow={reviewNow} />
						</div>
					</TabsContent>
				</Tabs>
			)}
		</PageLayout>
	);
}
