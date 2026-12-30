import { UserRoundXIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { ActivityOverviewState } from "./activity-buckets";
import type { ActivityPeriod } from "./activity-period";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTiles } from "./ActivityTiles";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { type OpenWorkReviewNow, OpenWorkSections, type OpenWorkState } from "./OpenWorkSections";
import { PersonActivitySections, memberRepositoryState } from "./PersonActivitySections";

/** Whose activity the page reads: the membership determines which account prompt applies. */
export type ActivityAccount =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** The workspace knows no provider account for this person. `settingsLink` leads to where one is connected. */
	| { status: "none"; settingsLink?: ReactElement }
	| { status: "ready" };

export interface ActivityPageProps {
	sourcePicker?: ReactNode;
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

/**
 * Your own activity, action before history: what needs you and what is assigned to you, then what
 * the period adds up to, by kind of work and by repository, then the timeline of the work you did.
 */
export function ActivityPage({
	sourcePicker,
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
	if (account.status === "none") {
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
	return (
		<PageLayout>
			{header}
			{notice}
			<OpenWorkSections state={openWork} reviewNow={reviewNow} />
			<PersonActivitySections
				level={2}
				period={period}
				periodActions={
					<div className="flex flex-wrap items-center gap-3">
						{sourcePicker}
						<ActivityPeriodPicker
							period={period}
							onPeriodChange={onPeriodChange}
							updating={
								(overview.status === "ready" && overview.stale) ||
								(timeline.status === "ready" && timeline.stale)
							}
						/>
					</div>
				}
				summary={<ActivityTiles state={overview} />}
				repositories={memberRepositoryState(overview)}
				workLog={timeline}
				subject={{ people: "one", userId }}
			/>
		</PageLayout>
	);
}
