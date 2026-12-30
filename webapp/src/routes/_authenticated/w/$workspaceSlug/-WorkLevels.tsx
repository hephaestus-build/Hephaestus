import { useQueries } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { Maximize2Icon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import type { UserInfo } from "@/api/types.gen";
import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import { categoryChartStateOf } from "@/areas/work/activity/activity-category-chart";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { activityCategory } from "@/areas/work/activity/activity-kind-defs";
import { activityPersonName } from "@/areas/work/activity/activity-people-rows";
import type { ActivityPeriod } from "@/areas/work/activity/activity-period";
import { openCategory, type WorkStackKind } from "@/areas/work/activity/activity-search";
import { ActivityCategoryLevel } from "@/areas/work/activity/ActivityCategoryLevel";
import type { ActivityAbsence } from "@/areas/work/activity/ActivityEmpty";
import { ActivityTiles } from "@/areas/work/activity/ActivityTiles";
import type { ActivityWorkLogState } from "@/areas/work/activity/ActivityWorkLog";
import {
	activityPersonIdentity,
	PersonActivityBody,
} from "@/areas/work/activity/PersonActivityLevel";
import { memberRepositoryState } from "@/areas/work/activity/PersonActivitySections";
import { WorkLinkTarget } from "@/components/patterns/details/WorkLink";
import { DrawerBody } from "@/components/ui/drawer";
import { partLabel } from "@/integrations/items/item-part";
import { refText } from "@/integrations/items/ladder";
import { itemLevel, partLevel, type WorkLevel } from "@/integrations/levels/level-kinds";
import { LevelActions } from "@/integrations/levels/LevelActions";
import { LevelBar } from "@/integrations/levels/LevelBar";
import { PersonLevelHeader } from "@/integrations/levels/PersonLevelHeader";
import { useWorkTrail } from "@/integrations/levels/work-trail";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { type WorkLevelAt, WorkLevelStack } from "@/integrations/levels/WorkLevelStack";
import { isVisibleReference } from "@/lib/item-reference";

import { WorkItem } from "./-WorkItem";

/** One person's reads for the levels: the period's overview, the timeline, and one category's. */
export interface WorkLevelReads {
	overview: ActivityOverviewState;
	workLog: ActivityWorkLogState;
	categoryWorkLog: ActivityWorkLogState;
}

export interface WorkLevelsProps {
	workspaceSlug: string;
	/** The kinds that the tab opens, as it parsed `stack` with. */
	kinds: readonly WorkStackKind[];
	stack: WorkLevel<WorkStackKind>[];
	onClose: (depth: number) => void;
	/** The heading that takes focus when the row that opened the stack has left the page. */
	removedFocusId?: string;
	/** The page under the stack, as the first crumb. */
	pageLabel: string;
	period: ActivityPeriod;
	owner: WorkLevelReads & {
		user?: UserInfo;
		/** The period has no matching person, or the route cannot identify them. */
		absent?: ActivityAbsence;
		automationAction?: ReactElement;
		hideAction?: ReactElement;
	};
}

const ITEM_NAME = "Work";

/**
 * The levels over a tab of Work, from the route's `detail`: a person, one category of their work, an
 * item and a part of it. Inside them a link to work opens its level here, so the way back is the
 * trail.
 */
export function WorkLevels({
	workspaceSlug,
	kinds,
	stack,
	onClose,
	removedFocusId,
	pageLabel,
	period,
	owner,
}: WorkLevelsProps) {
	const grammar = useActivityGrammar();
	const { trail, backTo } = useWorkTrail(kinds);
	const itemIds = [...stack, ...trail].flatMap(({ kind, id }) => (kind === "item" ? [id] : []));
	// Reads nothing itself: it names an item from the answer that the item's own level fetched.
	const items = useQueries({
		queries: itemIds.map((itemId) => ({
			...getWorkItemOptions({ path: { workspaceSlug, itemId } }),
			enabled: false,
			gcTime: 0,
		})),
	});
	const itemOf = (itemId: string) => items[itemIds.indexOf(itemId)]?.data;
	const labelOf = (level: WorkLevel<WorkStackKind>, index?: number): string => {
		switch (level.kind) {
			case "person": {
				return activityPersonName(owner.user?.login === level.id ? owner.user : undefined);
			}
			case "activity": {
				const category = openCategory([level]);
				return category === undefined ? level.id : activityCategory(category, grammar).label;
			}
			case "item": {
				const reference = itemOf(level.id)?.item.reference;
				return isVisibleReference(reference) ? refText(reference, "named") : ITEM_NAME;
			}
			case "part": {
				const item = index === undefined ? undefined : stack[index - 1];
				const response = item?.kind === "item" ? itemOf(item.id) : undefined;
				// Only the tool can name a part. Until it does, the crumb names the item.
				return (response && partLabel(level.id, response)) ?? (item ? labelOf(item) : ITEM_NAME);
			}
		}
	};
	const itemAt = (itemId: string, at: WorkLevelAt, part?: string): ReactNode => (
		<ItemLevel
			workspaceSlug={workspaceSlug}
			itemId={itemId}
			part={part}
			at={at}
			name={labelOf(itemLevel(itemId))}
			current={part === undefined ? undefined : labelOf(partLevel(part), at.depth)}
		/>
	);

	return (
		<WorkLinkTarget
			value={({ itemId, hash, ...props }) => (
				<WorkLevelLink {...props} level={itemLevel(itemId)} hash={hash} />
			)}
		>
			<WorkLevelStack
				stack={stack}
				onClose={onClose}
				removedFocusId={removedFocusId}
				pageLabel={pageLabel}
				labelOf={labelOf}
				trail={trail.map((level) => ({ label: labelOf(level), personal: true }))}
				onBackTo={backTo}
				levels={{
					person: (entry, at) => (
						<>
							<PersonLevelHeader
								nested={at.nested}
								path={at.path}
								loading={
									owner.user === undefined &&
									(owner.absent === undefined || owner.absent === false) &&
									owner.overview.status === "loading"
								}
								{...activityPersonIdentity(owner.user?.login === entry.id ? owner.user : undefined)}
							/>
							<PersonActivityBody
								userId={owner.user?.id}
								absent={owner.absent}
								period={period}
								summary={<ActivityTiles state={owner.overview} />}
								repositories={memberRepositoryState(owner.overview)}
								workLog={owner.workLog}
								automationAction={owner.automationAction}
								hideAction={owner.hideAction}
							/>
						</>
					),
					activity: (entry, at) => {
						const category = openCategory([entry]);
						return (
							category !== undefined && (
								<ActivityCategoryLevel
									nested={at.nested}
									path={at.path}
									category={category}
									period={period}
									person={at.context.person === undefined ? undefined : owner.user}
									chart={categoryChartStateOf(owner.overview, category)}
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
							)
						);
					},
					item: (entry, at): ReactNode => itemAt(entry.id, at),
					part: (entry, at): ReactNode =>
						at.context.item === undefined ? null : itemAt(at.context.item, at, entry.id),
				}}
			/>
		</WorkLinkTarget>
	);
}

function ItemLevel({
	workspaceSlug,
	itemId,
	part,
	at,
	name,
	current,
}: {
	workspaceSlug: string;
	itemId: string;
	part?: string;
	at: WorkLevelAt;
	name: string;
	/** The part's name, where the level is a part. */
	current?: string;
}) {
	return (
		<>
			<LevelBar
				nested={at.nested}
				path={at.path}
				current={current ?? name}
				title={current === undefined ? name : `${current} · ${name}`}
				actions={
					<LevelActions
						actions={[
							{
								label: "Open as page",
								icon: Maximize2Icon,
								render: (
									<Link
										to="/w/$workspaceSlug/work/items/$itemId"
										params={{ workspaceSlug, itemId }}
										hash={part === undefined ? undefined : encodeURI(part).replaceAll("#", "%23")}
									/>
								),
							},
						]}
					/>
				}
			/>
			<DrawerBody>
				<WorkItem
					workspaceSlug={workspaceSlug}
					itemId={itemId}
					panel
					part={part}
					partLink={(anchor) => <WorkLevelLink level={partLevel(anchor)} />}
				/>
			</DrawerBody>
		</>
	);
}
