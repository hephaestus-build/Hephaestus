import { Link, useSearch } from "@tanstack/react-router";
import { type ReactElement, type ReactNode, Suspense, useState } from "react";

import { ownItemReads } from "@/app/work/own-item-reads";
import type { LevelStep } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import { LevelLoading } from "@/components/patterns/status/LevelStates";
import { DrawerBody } from "@/components/ui/drawer";
import type { Arrival } from "@/domain/items/ArrivalTarget";
import { refText } from "@/domain/items/ladder";
import {
	itemLevel,
	itemOfLevel,
	partLevel,
	type WorkLevel,
} from "@/domain/items/levels/level-kinds";
import { useWorkTrail } from "@/domain/items/levels/work-trail";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import type { ActivityPeriod } from "@/modules/context/queries/activity/activity-period";
import {
	arrivalOf,
	WORK_STACK_KINDS,
	type WorkStackKind,
} from "@/modules/context/queries/activity/activity-search";
import { useOpenedItems } from "@/modules/context/queries/item/use-opened-item";
import type { WorkItemContainerProps } from "@/modules/context/queries/item/WorkItemContainer";
import { LevelActions } from "@/modules/context/queries/levels/LevelActions";
import { LevelBar } from "@/modules/context/queries/levels/LevelBar";
import { type WorkLevelAt, WorkLevelStack } from "@/modules/context/queries/levels/WorkLevelStack";
import { partLabel } from "@/modules/context/queries/work/item-part";

import { listItems, listTitle, useListLevel, WorkListLevel } from "./-WorkListLevel";

/** What the levels show and do beyond the work itself. The route joins it. */
export interface WorkLevelActions {
	renderItem: (item: Omit<WorkItemContainerProps, "reads" | "review" | "question">) => ReactElement;
	/** Opens the conversation about an item. Absent where the reader gets no answer. */
	onAsk?: (itemId: string) => void;
}

interface WorkLevelsProps extends WorkLevelActions {
	workspaceSlug: string;
	stack: WorkLevel<WorkStackKind>[];
	onClose: (depth: number) => void;
	/** The heading that takes focus when the row that opened the stack has left the page. */
	removedFocusId?: string;
	/** The page under the stack, as the first crumb. */
	pageLabel: string;
	period: ActivityPeriod;
}

const ITEM_NAME = "Work";

/**
 * The levels over a tab of Work, from the route's `detail`: the work of a query, an item and a
 * part of it. A link that replaces a level leaves the way back on the trail.
 */
export function WorkLevels({
	workspaceSlug,
	stack,
	onClose,
	removedFocusId,
	pageLabel,
	period,
	renderItem,
	onAsk,
}: WorkLevelsProps) {
	const arrival = arrivalOf(useSearch({ strict: false, select: (search) => search.at }));
	const { trail, backTo } = useWorkTrail(WORK_STACK_KINDS);
	const list = useListLevel(workspaceSlug, stack, period);
	const items = stack.flatMap(({ kind, id }) => (kind === "item" ? [itemOfLevel(id)] : []));
	const itemIds = items.map(({ id }) => id);
	const itemOf = useOpenedItems(ownItemReads, workspaceSlug, items);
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
			case "list": {
				return listTitle(level.id);
			}
			case "item": {
				return itemNames[itemOfLevel(level.id).id] ?? ITEM_NAME;
			}
			case "part": {
				const item = index === undefined ? undefined : stack[index - 1];
				const response = item?.kind === "item" ? itemOf(itemOfLevel(item.id).id) : undefined;
				// Only the tool can name a part. Until it does, the crumb names the item.
				return (response && partLabel(level.id, response)) ?? (item ? labelOf(item) : ITEM_NAME);
			}
		}
	};
	// Only a list has an order that Previous and Next can follow.
	const stepAt = (itemId: string, { context }: WorkLevelAt): LevelStep | undefined => {
		const rows = context.list === undefined ? [] : listItems(list);
		const index = rows.findIndex(({ id }) => itemOfLevel(id).id === itemId);
		if (index === -1 || rows.length < 2) {
			return undefined;
		}
		return { noun: "work", previous: stepLink(rows[index - 1]), next: stepLink(rows[index + 1]) };
	};
	/** The item of a level by the id of the level, which names the work and may name its type. */
	const itemAt = (levelId: string, at: WorkLevelAt, part?: string): ReactNode => {
		const { id, type } = itemOfLevel(levelId);
		return (
			<ItemLevel
				workspaceSlug={workspaceSlug}
				itemId={id}
				type={type}
				part={part}
				at={at}
				step={part === undefined ? stepAt(id, at) : undefined}
				arrival={part === undefined && at.depth === stack.length - 1 ? arrival : undefined}
				name={labelOf(itemLevel(id, type))}
				current={part === undefined ? undefined : labelOf(partLevel(part), at.depth)}
				renderItem={renderItem}
				onAsk={onAsk}
			/>
		);
	};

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
				list: (entry, at) => (
					<WorkListLevel workspaceSlug={workspaceSlug} id={entry.id} at={at} read={list} />
				),
				item: (entry, at): ReactNode => itemAt(entry.id, at),
				part: (entry, at): ReactNode =>
					at.context.item === undefined ? null : itemAt(at.context.item, at, entry.id),
			}}
		/>
	);
}

function stepLink(level: WorkLevel<"item"> | undefined) {
	return level === undefined ? undefined : (
		<WorkLevelLink level={level} levelSearch={{ at: undefined }} inPlace />
	);
}

function ItemLevel({
	workspaceSlug,
	itemId,
	type,
	part,
	at,
	step,
	arrival,
	name,
	current,
	renderItem,
	onAsk,
}: WorkLevelActions & {
	workspaceSlug: string;
	itemId: string;
	/** The type of the item as the tools name it, where the address has it. */
	type?: string;
	part?: string;
	at: WorkLevelAt;
	step?: LevelStep;
	/** What the link that opened the item points at inside it. */
	arrival?: Arrival;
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
				step={step}
				actions={
					<LevelActions
						onAsk={onAsk && (() => onAsk(itemId))}
						page={
							<Link
								to="/w/$workspaceSlug/work/items/$itemId"
								params={{ workspaceSlug, itemId }}
								search={{ type }}
								hash={part === undefined ? undefined : encodeURI(part).replaceAll("#", "%23")}
							/>
						}
					/>
				}
			/>
			<DrawerBody>
				<Suspense fallback={<LevelLoading label="Loading work…" />}>
					{renderItem({
						workspaceSlug,
						itemId,
						type,
						panel: true,
						part,
						at: arrival,
						partLink: (anchor) => <WorkLevelLink level={partLevel(anchor)} />,
					})}
				</Suspense>
			</DrawerBody>
		</>
	);
}
