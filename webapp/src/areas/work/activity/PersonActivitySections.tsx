import type { ReactElement } from "react";

import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { PROJECT_ACTIVITY_LABEL, type ProviderType } from "@/lib/provider/provider-terms";

import type { ActivityOverviewState } from "./activity-buckets";
import { type ActivityPeriod, periodLabel } from "./activity-period";
import {
	ActivityRepositoryTable,
	type ActivityRepositoryRow,
	type ActivityRepositoryTableProps,
} from "./ActivityRepositoryTable";
import { ActivityWorkLog, type ActivityWorkLogState, type WorkLogSubject } from "./ActivityWorkLog";
import { CopyWorkAction } from "./CopyWorkAction";

export type ActivityRepositoryState = PanelState<{
	rows: readonly ActivityRepositoryRow[];
	stale: boolean;
}>;

/** Member counts share the summary read; its pending and error states already appear there. */
export function memberRepositoryState(
	state: ActivityOverviewState,
): ActivityRepositoryState | undefined {
	return state.status === "ready" && state.overview.repositories.length > 0
		? {
				status: "ready",
				rows: state.overview.repositories.map(({ repository, counts }) => ({
					rowKey: String(repository.id),
					repository: { key: repository.key, name: repository.name },
					counts,
				})),
				stale: state.stale,
			}
		: undefined;
}

export interface PersonActivitySectionsProps {
	collapseEarlier?: boolean;
	/** The heading level of the sections: 2 on a page, 3 in a drawer level under its title. */
	level: 2 | 3;
	period: ActivityPeriod;
	/** Beside the period's title: the controls that pick it, on a page that has them. */
	periodActions?: ReactElement;
	summary: ReactElement;
	/** Omitted when the summary already owns an unavailable repository read. */
	repositories?: ActivityRepositoryState;
	repositoryLink?: ActivityRepositoryTableProps["repositoryLink"];
	workLog: ActivityWorkLogState;
	selectedWeek?: { label: string; workLog: ActivityWorkLogState; clear: ReactElement };
	feedbackLink?: (workId: number) => ReactElement | undefined;
	providerType: ProviderType;
	subject: WorkLogSubject;
}

/**
 * One person's activity in a period: a tile for each kind of work with its weekly bars, the counts
 * in each repository, and the timeline of the work itself.
 */
export function PersonActivitySections({
	collapseEarlier,
	level,
	period,
	periodActions,
	summary,
	repositories,
	repositoryLink,
	workLog,
	selectedWeek,
	feedbackLink,
	providerType,
	subject,
}: PersonActivitySectionsProps) {
	const stale = repositories?.status === "ready" && repositories.stale;
	return (
		<>
			<Section
				level={level}
				size="lg"
				title={periodLabel(period)}
				description={PROJECT_ACTIVITY_LABEL}
				actions={periodActions}
			>
				{summary}
			</Section>
			{selectedWeek && (
				<Section level={level} size="lg" title={selectedWeek.label} actions={selectedWeek.clear}>
					<ActivityWorkLog
						state={selectedWeek.workLog}
						feedbackLink={feedbackLink}
						providerType={providerType}
						subject={subject}
					/>
				</Section>
			)}
			{repositories !== undefined &&
				(repositories.status !== "ready" || repositories.rows.length > 0) && (
					<Section
						level={level}
						size="lg"
						title="Repositories"
						description={stale ? "Updating repository counts…" : undefined}
						aria-busy={stale || undefined}
						data-stale={stale}
					>
						{repositories.status === "ready" && (
							<ActivityRepositoryTable
								repositories={repositories.rows}
								providerType={providerType}
								repositoryLink={repositoryLink}
							/>
						)}
						{repositories.status === "loading" && (
							<div className="space-y-3" aria-busy="true">
								<span className="sr-only">Loading repository counts…</span>
								{Array.from({ length: 3 }, (_, index) => (
									<Skeleton key={index} className="h-10 w-full" />
								))}
							</div>
						)}
						{repositories.status === "error" && (
							<QueryErrorAlert
								error={repositories.error}
								title="Couldn’t load repository counts"
								pending={repositories.pending}
								onRetry={repositories.onRetry}
							/>
						)}
					</Section>
				)}
			<Section
				level={level}
				size="lg"
				title="Timeline"
				actions={
					workLog.status === "ready" && workLog.items.length > 0 && workLog.copy !== undefined ? (
						<CopyWorkAction {...workLog.copy} />
					) : undefined
				}
			>
				<ActivityWorkLog
					state={workLog}
					collapseEarlier={collapseEarlier}
					feedbackLink={feedbackLink}
					providerType={providerType}
					subject={subject}
				/>
			</Section>
		</>
	);
}
