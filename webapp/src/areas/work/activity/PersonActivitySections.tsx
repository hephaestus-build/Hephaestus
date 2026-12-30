import type { ReactElement } from "react";

import { Section } from "@/components/patterns/page/Section";

import type { ActivityOverviewState } from "./activity-buckets";
import { type ActivityPeriod, periodLabel } from "./activity-period";
import {
	ActivityRepositories,
	type ActivityRepositoryState,
	memberRepositoryState,
} from "./ActivityRepositories";
import { ActivityTiles } from "./ActivityTiles";
import {
	ActivityWorkLog,
	type ActivityWorkLogState,
	WorkLogCopy,
	type WorkLogSubject,
} from "./ActivityWorkLog";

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
			<Section level={level} size="lg" title="Timeline" actions={<WorkLogCopy state={workLog} />}>
				<ActivityWorkLog state={workLog} subject={subject} />
			</Section>
		</>
	);
}

export interface MemberActivitySectionsProps extends Omit<
	PersonActivitySectionsProps,
	"summary" | "repositories"
> {
	/** The one read that gives a member their counts and their repositories. */
	overview: ActivityOverviewState;
}

/** The sections of a member of the workspace. */
export function MemberActivitySections({ overview, ...sections }: MemberActivitySectionsProps) {
	return (
		<PersonActivitySections
			{...sections}
			summary={<ActivityTiles state={overview} />}
			repositories={memberRepositoryState(overview)}
		/>
	);
}
