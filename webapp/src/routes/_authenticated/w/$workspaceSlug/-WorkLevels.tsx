import { useQueries } from "@tanstack/react-query";
import { Link, useNavigate, useSearch } from "@tanstack/react-router";
import { type ReactElement, type ReactNode, Suspense, useState } from "react";

import { getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import type { UserInfo } from "@/api/types.gen";
import { chooseSubject, subjectOf } from "@/areas/mentor/lib/question-subject";
import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import { categoryChartStateOf } from "@/areas/work/activity/activity-category-chart";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { activityCategory } from "@/areas/work/activity/activity-kind-defs";
import { activityPersonName } from "@/areas/work/activity/activity-people-rows";
import type { ActivityPeriod } from "@/areas/work/activity/activity-period";
import { arrivalOf, openCategory, type WorkStackKind } from "@/areas/work/activity/activity-search";
import { timelineItemIds } from "@/areas/work/activity/activity-timeline";
import { ActivityCategoryLevel } from "@/areas/work/activity/ActivityCategoryLevel";
import type { ActivityAbsence } from "@/areas/work/activity/ActivityEmpty";
import { ActivityTiles } from "@/areas/work/activity/ActivityTiles";
import type { ActivityWorkLogState } from "@/areas/work/activity/ActivityWorkLog";
import { PersonActivityLevel } from "@/areas/work/activity/PersonActivityLevel";
import { memberRepositoryState } from "@/areas/work/activity/PersonActivitySections";
import type { LevelStep } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import { DrawerBody } from "@/components/ui/drawer";
import { useConversationAnswers } from "@/hooks/use-conversation-in-navigation";
import { useNow } from "@/hooks/use-now";
import type { Arrival } from "@/integrations/items/ArrivalTarget";
import { partLabel } from "@/integrations/items/item-part";
import { refText } from "@/integrations/items/ladder";
import { itemLevel, partLevel, type WorkLevel } from "@/integrations/levels/level-kinds";
import { LevelActions } from "@/integrations/levels/LevelActions";
import { LevelBar } from "@/integrations/levels/LevelBar";
import { LevelLoading } from "@/integrations/levels/LevelStates";
import { useWorkTrail } from "@/integrations/levels/work-trail";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { type WorkLevelAt, WorkLevelStack } from "@/integrations/levels/WorkLevelStack";
import { isVisibleReference } from "@/lib/item-reference";

import { listItemIds, listTitle, useListLevel, WorkListLevel } from "./-WorkListLevel";
import { WorkItem } from "./-workspace-details";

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
	/** The timeline of the page, where it is not `owner.workLog`. Its rows give Previous and Next. */
	pageWorkLog?: ActivityWorkLogState;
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
 * The levels over a tab of Work, from the route's `detail`: a person, the work of a query, one
 * category of their work, an item and a part of it. A link that replaces a level leaves the way back on the trail.
 */
export function WorkLevels({
	workspaceSlug,
	kinds,
	stack,
	onClose,
	removedFocusId,
	pageLabel,
	period,
	pageWorkLog,
	owner,
}: WorkLevelsProps) {
	const grammar = useActivityGrammar();
	const today = new Date(useNow());
	const arrival = arrivalOf(useSearch({ strict: false, select: (search) => search.at }));
	const { trail, backTo } = useWorkTrail(kinds);
	const list = useListLevel(workspaceSlug, stack, period);
	const itemIds = stack.flatMap(({ kind, id }) => (kind === "item" ? [id] : []));
	// Reads nothing itself: it names an item from the answer that the item's own level fetched.
	const items = useQueries({
		queries: itemIds.map((itemId) => ({
			...getWorkItemOptions({ path: { workspaceSlug, itemId } }),
			enabled: false,
			gcTime: 0,
		})),
	});
	const itemOf = (itemId: string) => items[itemIds.indexOf(itemId)]?.data;
	// The trail names an item after its level closed, when its answer has left the cache.
	const [itemNames, setItemNames] = useState<Record<string, string>>({});
	const named = itemIds.flatMap((itemId) => {
		const reference = itemOf(itemId)?.item.reference;
		return isVisibleReference(reference) ? [[itemId, refText(reference, "named")] as const] : [];
	});
	if (named.some(([itemId, name]) => itemNames[itemId] !== name)) {
		setItemNames({ ...itemNames, ...Object.fromEntries(named) });
	}
	const labelOf = (level: WorkLevel<WorkStackKind>, index?: number): string => {
		switch (level.kind) {
			case "person": {
				return activityPersonName(owner.user?.login === level.id ? owner.user : undefined);
			}
			case "list": {
				return listTitle(level.id);
			}
			case "activity": {
				const category = openCategory([level]);
				return category === undefined ? level.id : activityCategory(category, grammar).label;
			}
			case "item": {
				return itemNames[level.id] ?? ITEM_NAME;
			}
			case "part": {
				const item = index === undefined ? undefined : stack[index - 1];
				const response = item?.kind === "item" ? itemOf(item.id) : undefined;
				// Only the tool can name a part. Until it does, the crumb names the item.
				return (response && partLabel(level.id, response)) ?? (item ? labelOf(item) : ITEM_NAME);
			}
		}
	};
	// The rows that opened the item: the list or the timeline of the level behind it, or the page's.
	const rowsAt = (context: WorkLevelAt["context"]): readonly string[] => {
		if (context.list !== undefined) {
			return listItemIds(list);
		}
		let log = pageWorkLog ?? owner.workLog;
		if (context.activity !== undefined) {
			log = owner.categoryWorkLog;
		} else if (context.person !== undefined) {
			log = owner.workLog;
		}
		return log.status === "ready" && log.period !== undefined
			? timelineItemIds(log.items, log.period, today, log.sourceItems)
			: [];
	};
	const stepAt = (itemId: string, { context }: WorkLevelAt): LevelStep | undefined => {
		const ids = rowsAt(context);
		const index = ids.indexOf(itemId);
		if (index === -1 || ids.length < 2) {
			return undefined;
		}
		return { noun: "work", previous: stepLink(ids[index - 1]), next: stepLink(ids[index + 1]) };
	};
	const itemAt = (itemId: string, at: WorkLevelAt, part?: string): ReactNode => (
		<ItemLevel
			workspaceSlug={workspaceSlug}
			itemId={itemId}
			part={part}
			at={at}
			step={part === undefined ? stepAt(itemId, at) : undefined}
			arrival={part === undefined && at.depth === stack.length - 1 ? arrival : undefined}
			name={labelOf(itemLevel(itemId))}
			current={part === undefined ? undefined : labelOf(partLevel(part), at.depth)}
		/>
	);

	return (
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
					<PersonActivityLevel
						nested={at.nested}
						path={at.path}
						identityLoading={
							owner.user === undefined &&
							(owner.absent === undefined || owner.absent === false) &&
							owner.overview.status === "loading"
						}
						user={owner.user?.login === entry.id ? owner.user : undefined}
						userId={owner.user?.id}
						absent={owner.absent}
						period={period}
						summary={<ActivityTiles state={owner.overview} />}
						repositories={memberRepositoryState(owner.overview)}
						workLog={owner.workLog}
						automationAction={owner.automationAction}
						hideAction={owner.hideAction}
					/>
				),
				list: (entry, at) => (
					<WorkListLevel workspaceSlug={workspaceSlug} id={entry.id} at={at} read={list} />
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
	);
}

function stepLink(itemId: string | undefined) {
	return itemId === undefined ? undefined : (
		<WorkLevelLink level={itemLevel(itemId)} levelSearch={{ at: undefined }} inPlace />
	);
}

function ItemLevel({
	workspaceSlug,
	itemId,
	part,
	at,
	step,
	arrival,
	name,
	current,
}: {
	workspaceSlug: string;
	itemId: string;
	part?: string;
	at: WorkLevelAt;
	step?: LevelStep;
	/** What the link that opened the item points at inside it. */
	arrival?: Arrival;
	name: string;
	/** The part's name, where the level is a part. */
	current?: string;
}) {
	const navigate = useNavigate();
	const canAsk = useConversationAnswers();
	const askAbout = () => {
		// The open work names itself when its answer is here.
		const subject = subjectOf(workspaceSlug);
		chooseSubject(workspaceSlug, subject?.about.itemId === itemId ? subject : undefined);
		void navigate({ to: "/w/$workspaceSlug/conversation", params: { workspaceSlug } });
	};
	return (
		<>
			<LevelBar
				nested={at.nested}
				path={at.path}
				current={current ?? name}
				title={current === undefined ? name : `${current} · ${name}`}
				step={step}
				actions={
					<LevelActions
						onAsk={canAsk ? askAbout : undefined}
						page={
							<Link
								to="/w/$workspaceSlug/work/items/$itemId"
								params={{ workspaceSlug, itemId }}
								hash={part === undefined ? undefined : encodeURI(part).replaceAll("#", "%23")}
							/>
						}
					/>
				}
			/>
			<DrawerBody>
				<Suspense fallback={<LevelLoading label="Loading work…" />}>
					<WorkItem
						workspaceSlug={workspaceSlug}
						itemId={itemId}
						panel
						part={part}
						at={arrival}
						partLink={(anchor) => <WorkLevelLink level={partLevel(anchor)} />}
					/>
				</Suspense>
			</DrawerBody>
		</>
	);
}
