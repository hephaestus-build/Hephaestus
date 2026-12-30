import type { ReactElement, ReactNode } from "react";
import { useActivityGrammar } from "./activity-grammar";

import type { UserInfo } from "@/api/types.gen";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";

import type { ActivityOverviewState } from "./activity-buckets";
import { categoryChartStateOf } from "./activity-category-chart";
import { activityCategory } from "./activity-kind-defs";
import { activityPersonName } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import type { WorkStackEntry } from "./activity-search";
import { ActivityCategoryLevel } from "./ActivityCategoryLevel";
import type { ActivityAbsence } from "./ActivityEmpty";
import { ActivityTiles } from "./ActivityTiles";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { PersonActivityLevel } from "./PersonActivityLevel";
import { memberRepositoryState } from "./PersonActivitySections";

/** One owner's reads for its levels: the period's overview, its timeline, and one category's. */
export interface ActivityLevelReads {
	overview: ActivityOverviewState;
	workLog: ActivityWorkLogState;
	categoryWorkLog: ActivityWorkLogState;
}

export interface ActivityDetailDrawerProps {
	stack: WorkStackEntry[];
	renderItem: (level: { itemId: string; nested: boolean; path: LevelPath }) => ReactElement;
	onClose: (depth: number) => void;
	/** The heading that takes focus when the row that opened the stack has left the page. */
	removedFocusId?: string;
	/** The page under the stack, as the first crumb: "Activity" or "Workspace activity". */
	pageLabel: string;
	period: ActivityPeriod;
	/**
	 * Whose activity the levels show: the reader's own on Your Activity, or the person opened on
	 * Workspace activity, with an admin's automation action where it applies.
	 */
	owner: ActivityLevelReads & {
		user?: UserInfo;
		/** The period has no matching person, or the route cannot identify them. */
		absent?: ActivityAbsence;
		automationAction?: ReactElement;
		hideAction?: ReactElement;
	};
}

/** The detail levels over an Activity page, addressed by the route's `detail` stack. */
export function ActivityDetailDrawer({
	stack,
	renderItem,
	onClose,
	removedFocusId,
	pageLabel,
	period,
	owner,
}: ActivityDetailDrawerProps) {
	const grammar = useActivityGrammar();
	const nameOf = (login: string): string =>
		activityPersonName(owner.user?.login === login ? owner.user : undefined);
	const labelOf = ({ target }: WorkStackEntry): string => {
		if (target.kind === "item") {
			return "Linked work";
		}
		return target.kind === "person"
			? nameOf(target.login)
			: activityCategory(target.category, grammar).label;
	};
	const pathAt = levelPathAt(stack, { pageLabel, labelOf });

	return (
		<DetailDrawerStack stack={stack} onClose={onClose} removedFocusId={removedFocusId}>
			{(_entry, level): ReactNode => {
				const target = stack[level.depth]?.target;
				switch (target?.kind) {
					case "item": {
						return renderItem({ itemId: target.itemId, nested: level.nested, path: pathAt(level) });
					}
					case "activity": {
						const { person } = target;
						return (
							<ActivityCategoryLevel
								nested={level.nested}
								path={pathAt(level)}
								category={target.category}
								period={period}
								person={owner.user?.login === person ? owner.user : undefined}
								chart={categoryChartStateOf(owner.overview, target.category)}
								workLog={owner.categoryWorkLog}
								subject={{
									people: "one",
									userId:
										owner.user?.id ??
										(owner.overview.status === "ready"
											? owner.overview.overview.userId
											: undefined),
								}}
								absent={owner.absent}
							/>
						);
					}
					case "person": {
						return (
							<PersonActivityLevel
								nested={level.nested}
								path={pathAt(level)}
								identityLoading={
									owner.user === undefined &&
									(owner.absent === undefined || owner.absent === false) &&
									owner.overview.status === "loading"
								}
								userId={owner.user?.id}
								user={owner.user}
								absent={owner.absent}
								period={period}
								summary={<ActivityTiles state={owner.overview} />}
								repositories={memberRepositoryState(owner.overview)}
								workLog={owner.workLog}
								automationAction={owner.automationAction}
								hideAction={owner.hideAction}
							/>
						);
					}
					case undefined: {
						return null;
					}
				}
			}}
		</DetailDrawerStack>
	);
}
