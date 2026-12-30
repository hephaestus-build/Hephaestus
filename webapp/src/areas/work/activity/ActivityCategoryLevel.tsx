import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Section } from "@/components/patterns/page/Section";
import { DrawerBody } from "@/components/ui/drawer";
import { ItemReference } from "@/integrations/items/ItemReference";
import { useActivityGrammar } from "./activity-grammar";
import type { ActivityPersonIdentity } from "./activity-people-rows";
import { type ActivityPeriod, periodLabel } from "./activity-period";
import type { ActivityCategory } from "./activity-search";

import type { ActivityCategoryChartState } from "./activity-category-chart";
import { activityCategory } from "./activity-kind-defs";
import { ActivityEmpty, type ActivityAbsence } from "./ActivityEmpty";
import { ActivityTrendChart } from "./ActivityTrendChart";
import { ActivityWorkLog, type ActivityWorkLogState, type WorkLogSubject } from "./ActivityWorkLog";
import { CopyWorkAction } from "./CopyWorkAction";

export interface ActivityCategoryLevelProps {
	nested?: boolean;
	path: LevelPath;
	category: ActivityCategory;
	/** The period and whose activity it is: "Last 30 days · Ada Lovelace". */
	period: ActivityPeriod;
	person?: ActivityPersonIdentity;
	/** The actual supported series and distinct-work headline for this category. */
	chart: ActivityCategoryChartState;
	/** The owner's timeline, filtered to the category's kinds. */
	workLog: ActivityWorkLogState;
	subject: WorkLogSubject;
	/** The period has no matching person, or the route cannot identify them. */
	absent?: ActivityAbsence;
}

/** One category of activity grown out of its tile: the same bars with a date axis, then its timeline. */
export function ActivityCategoryLevel({
	nested,
	path,
	category,
	period,
	person,
	chart,
	workLog,
	subject,
	absent = false,
}: ActivityCategoryLevelProps) {
	const grammar = useActivityGrammar();
	const title = activityCategory(category, grammar).label;
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={title}
				description={
					<span>
						{periodLabel(period)}
						{person && (
							<>
								{" "}
								· <ItemReference to={person.reference} level="named" />
							</>
						)}
					</span>
				}
			/>
			<DrawerBody className="flex flex-col gap-8 pt-2">
				{absent === false ? (
					<>
						<ActivityTrendChart state={chart} />
						<Section
							level={3}
							size="lg"
							title="Timeline"
							actions={
								workLog.status === "ready" &&
								workLog.items.length > 0 &&
								workLog.copy !== undefined ? (
									<CopyWorkAction {...workLog.copy} />
								) : undefined
							}
						>
							<ActivityWorkLog state={workLog} subject={subject} />
						</Section>
					</>
				) : (
					<ActivityEmpty absent={absent} />
				)}
			</DrawerBody>
		</>
	);
}
