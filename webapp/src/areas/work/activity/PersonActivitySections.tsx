import type { ReactElement } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { capitalise } from "@/lib/text";
import { repositoryNoun } from "./activity-options";

import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

import type { ActivityOverviewState } from "./activity-buckets";
import { type ActivityPeriod, periodLabel } from "./activity-period";
import { ActivityRepositoryTable, type ActivityRepositoryRow } from "./ActivityRepositoryTable";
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
					repository,
					counts,
				})),
				stale: state.stale,
			}
		: undefined;
}

export interface PersonActivitySectionsProps {
	/** The heading level of the sections: 2 on a page, 3 in a drawer level under its title. */
	level: 2 | 3;
	period: ActivityPeriod;
	summary: ReactElement;
	/** Omitted when the summary already owns an unavailable repository read. */
	repositories?: ActivityRepositoryState;
	workLog: ActivityWorkLogState;
	subject: WorkLogSubject;
}

/** Drawers keep both sections visible. A personal page opens them on separate tabs. */
export function PersonActivitySections({
	level,
	period,
	summary,
	repositories,
	workLog,
	subject,
}: PersonActivitySectionsProps) {
	return (
		<>
			<Section level={level} size="lg" title={periodLabel(period)}>
				{summary}
			</Section>
			<ActivityRepositories level={level} repositories={repositories} />
			<Section level={level} size="lg" title="Timeline" actions={workLogCopy(workLog)}>
				<ActivityWorkLog state={workLog} subject={subject} />
			</Section>
		</>
	);
}

export function ActivityRepositories({
	level,
	repositories,
}: Pick<PersonActivitySectionsProps, "level" | "repositories">) {
	if (!repositories || (repositories.status === "ready" && repositories.rows.length === 0)) {
		return null;
	}
	const stale = repositories.status === "ready" && repositories.stale;
	const noun = repositoryNoun(
		repositories.status === "ready" ? repositories.rows.map(({ repository }) => repository) : [],
	);
	return (
		<Section
			level={level}
			size="lg"
			title={capitalise(noun.many)}
			description={stale ? `Updating ${noun.one} counts…` : undefined}
			aria-busy={stale || undefined}
			data-stale={stale}
		>
			{repositories.status === "ready" && (
				<ActivityRepositoryTable repositories={repositories.rows} />
			)}
			{repositories.status === "loading" && (
				<LoadingRegion label="Loading repository counts…">
					<div className="space-y-3">
						{Array.from({ length: 3 }, (_, index) => (
							<Skeleton key={index} className="h-10 w-full" />
						))}
					</div>
				</LoadingRegion>
			)}
			{repositories.status === "error" && (
				<QueryErrorAlert
					error={repositories.error}
					title="We could not load repository counts"
					pending={repositories.pending}
					onRetry={repositories.onRetry}
				/>
			)}
		</Section>
	);
}

export function workLogCopy(workLog: ActivityWorkLogState) {
	if (workLog.status !== "ready" || !workLog.copy) {
		return;
	}
	if (
		workLog.items.length === 0 &&
		(workLog.period ? (workLog.sourceItems?.length ?? 0) : 0) === 0
	) {
		return;
	}
	return <CopyWorkAction {...workLog.copy} />;
}
