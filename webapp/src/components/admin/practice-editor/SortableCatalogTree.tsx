import { GripVertical } from "lucide-react";
import { type ReactNode, useId, useRef, useState } from "react";

import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemGroup } from "@/components/ui/item";
import { byPosition } from "@/hooks/practice-catalog-cache";

import { catalogOrder } from "./catalog-order";

export const UNASSIGNED_CATALOG_BUCKET = "__unassigned__";

export interface SortableCatalogGroup {
	position: number;
	name: string;
	slug: string;
}

export interface SortableCatalogEntry {
	groupSlug: string | null;
	position: number;
	moveSourceGroupSlug?: string;
	name: string;
	slug: string;
	/** The entry may move up and down inside its group, but never into another one. */
	groupLocked?: boolean;
}

/** Restores focus to the row's action trigger after a reorder moves it. */
export type ActionTriggerRef = (node: HTMLButtonElement | null) => void;

export interface CatalogMoveActions {
	canMoveDown: boolean;
	canMoveUp: boolean;
	moveDown: () => void;
	moveUp: () => void;
}

export interface CatalogEntryMoveActions extends CatalogMoveActions {
	canMoveTo: (groupSlug: string | null) => boolean;
	currentGroupSlug: string | null;
	moveTo: (groupSlug: string | null) => void;
}

export interface SortableCatalogTreeProps<
	TGroup extends SortableCatalogGroup,
	TEntry extends SortableCatalogEntry,
> {
	groups: readonly TGroup[];
	entries: readonly TEntry[];
	visibleEntrySlugs?: ReadonlySet<string>;
	forceOpenGroupSlugs?: ReadonlySet<string>;
	groupReorderDisabled: boolean;
	disabledGroupSlugs: ReadonlySet<string>;
	disabledEntrySlugs: ReadonlySet<string>;
	blockedEntryOrderBuckets: ReadonlySet<string>;
	blockedMoveDestinationSlugs: ReadonlySet<string>;
	showEntryReorderHandles: boolean;
	onReorderGroups: (orderedSlugs: string[]) => void;
	onPlaceEntry: (entrySlug: string, groupSlug: string | null, position: number) => void;
	renderGroupLeading?: (group: TGroup) => ReactNode;
	renderGroupMeta?: (group: TGroup) => ReactNode;
	renderGroupActions: (
		group: TGroup,
		actions: CatalogMoveActions,
		actionTriggerRef: ActionTriggerRef,
	) => ReactNode;
	renderEntryContent: (entry: TEntry) => ReactNode;
	renderEntryActions: (
		entry: TEntry,
		actions: CatalogEntryMoveActions,
		actionTriggerRef: ActionTriggerRef,
	) => ReactNode;
	getEmptyLabel: (groupSlug: string | null, total: number) => ReactNode;
	unassignedLabel?: string;
}

const handleClassName =
	"shrink-0 cursor-grab touch-none active:cursor-grabbing disabled:cursor-default";
const bucketClassName = "min-h-12 rounded-md border border-transparent";

const bucketOf = (groupSlug: string | null) => groupSlug ?? UNASSIGNED_CATALOG_BUCKET;
const sourceOf = (entry: SortableCatalogEntry) =>
	entry.moveSourceGroupSlug ?? bucketOf(entry.groupSlug);

export function SortableCatalogTree<
	TGroup extends SortableCatalogGroup,
	TEntry extends SortableCatalogEntry,
>({
	groups,
	entries,
	visibleEntrySlugs,
	forceOpenGroupSlugs,
	groupReorderDisabled,
	disabledGroupSlugs,
	disabledEntrySlugs,
	blockedEntryOrderBuckets,
	blockedMoveDestinationSlugs,
	showEntryReorderHandles,
	onReorderGroups,
	onPlaceEntry,
	renderGroupLeading,
	renderGroupMeta,
	renderGroupActions,
	renderEntryContent,
	renderEntryActions,
	getEmptyLabel,
	unassignedLabel = "Unassigned",
}: SortableCatalogTreeProps<TGroup, TEntry>) {
	const [collapsedGroups, setCollapsedGroups] = useState<readonly string[]>([]);
	const focusAfterMove = useRef<string | null>(null);
	const instructionsId = useId();
	const missingGroupInstructionsId = useId();
	const groupOrder = [...groups].sort(byPosition).map(({ slug }) => slug);
	const groupBySlug = new Map(groups.map((group) => [group.slug, group]));
	const entryBySlug = new Map(entries.map((entry) => [entry.slug, entry]));
	const entryLists: Record<string, string[]> = Object.fromEntries(
		[...groupOrder, UNASSIGNED_CATALOG_BUCKET, ...entries.map(sourceOf)].map((slug) => [slug, []]),
	);
	const unassignedSources = [
		...new Set(
			entries.flatMap(({ moveSourceGroupSlug }) =>
				moveSourceGroupSlug === undefined ? [] : [moveSourceGroupSlug],
			),
		),
	];
	for (const entry of [...entries].sort(byPosition)) {
		entryLists[sourceOf(entry)]?.push(entry.slug);
	}

	const canMoveGroup = (slug: string) => !groupReorderDisabled && !disabledGroupSlugs.has(slug);
	const canMoveEntry = (slug: string) => showEntryReorderHandles && !disabledEntrySlugs.has(slug);
	const canReorderEntries = (bucket: string) =>
		!blockedEntryOrderBuckets.has(bucket) && !unassignedSources.includes(bucket);
	const canPickUpEntry = (slug: string) => {
		const entry = entryBySlug.get(slug);
		return entry !== undefined && canMoveEntry(slug) && canReorderEntries(sourceOf(entry));
	};
	const acceptsEntry = (slug: string, destination: string) => {
		const entry = entryBySlug.get(slug);
		return (
			entry !== undefined &&
			(destination === UNASSIGNED_CATALOG_BUCKET || groupBySlug.has(destination)) &&
			!blockedMoveDestinationSlugs.has(destination) &&
			(entry.groupLocked !== true || bucketOf(entry.groupSlug) === destination)
		);
	};

	const registerActionTrigger = (key: string) => (node: HTMLButtonElement | null) => {
		if (node && !node.disabled && focusAfterMove.current === key) {
			node.focus();
			if (document.activeElement === node) {
				focusAfterMove.current = null;
			}
		}
	};

	return (
		<catalogOrder.Root
			className="space-y-2"
			groupOrder={groupOrder}
			entryLists={entryLists}
			rules={{
				canMoveGroup,
				canMoveEntry,
				canPickUpEntry,
				canReorderEntries,
				acceptsEntry,
				groupLabel: (slug) => groupBySlug.get(slug)?.name,
				entryLabel: (slug) => entryBySlug.get(slug)?.name,
				listLabel: (slug) =>
					slug === UNASSIGNED_CATALOG_BUCKET ? unassignedLabel : groupBySlug.get(slug)?.name,
				listOrder: [...groupOrder, ...unassignedSources, UNASSIGNED_CATALOG_BUCKET],
				onGroupMove: (order, menuSlug) => {
					if (menuSlug !== undefined) {
						focusAfterMove.current = `group:${menuSlug}`;
					}
					onReorderGroups(order);
				},
				onEntryMove: (slug, destination, position, fromMenu) => {
					const groupSlug = destination === UNASSIGNED_CATALOG_BUCKET ? null : destination;
					if (groupSlug !== null) {
						setCollapsedGroups((collapsed) =>
							collapsed.includes(groupSlug)
								? collapsed.filter((group) => group !== groupSlug)
								: collapsed,
						);
					}
					if (fromMenu) {
						focusAfterMove.current = `entry:${slug}`;
					}
					onPlaceEntry(slug, groupSlug, position);
				},
			}}
		>
			{({ order, lists, openingGroup, moveGroup, moveEntry }) => {
				const renderBucket = (groupSlug: string | null, slugs: string[]) => {
					const visible = slugs.filter((slug) => visibleEntrySlugs?.has(slug) ?? true);
					return visible.length === 0 ? (
						<p className="flex min-h-12 items-center px-2 py-3 text-sm text-muted-foreground">
							{getEmptyLabel(groupSlug, slugs.length)}
						</p>
					) : (
						<ItemGroup className="gap-0.5">
							{visible.map((slug) => {
								const entry = entryBySlug.get(slug);
								if (entry === undefined) {
									return null;
								}
								const currentGroupSlug = entry.moveSourceGroupSlug ?? entry.groupSlug;
								const source = sourceOf(entry);
								const sourceEntries = entryLists[source] ?? [];
								const index = sourceEntries.indexOf(slug);
								const canReorder = canPickUpEntry(slug);
								const canMoveUp = canReorder && index > 0;
								const canMoveDown = canReorder && index !== -1 && index < sourceEntries.length - 1;
								const canMoveTo = (destination: string | null) =>
									canMoveEntry(slug) &&
									destination !== currentGroupSlug &&
									acceptsEntry(slug, bucketOf(destination));

								return (
									<catalogOrder.Entry
										key={slug}
										value={slug}
										render={<Item role="listitem" variant="interactive" size="xs" />}
										className="flex-nowrap data-dragging:opacity-40 data-moving:bg-accent/50"
									>
										{showEntryReorderHandles && (
											<catalogOrder.EntryHandle
												value={slug}
												render={<Button variant="quiet" size="icon-sm" />}
												className={handleClassName}
												aria-label={`Reorder ${entry.name}`}
												aria-describedby={
													entry.moveSourceGroupSlug === undefined
														? instructionsId
														: missingGroupInstructionsId
												}
												disabled={!canReorder}
											>
												<GripVertical className="size-4" aria-hidden />
											</catalogOrder.EntryHandle>
										)}
										{renderEntryContent(entry)}
										<ItemActions className="ml-auto">
											{renderEntryActions(
												entry,
												{
													canMoveUp,
													canMoveDown,
													moveUp: () => {
														if (canMoveUp) {
															moveEntry(slug, source, index - 1);
														}
													},
													moveDown: () => {
														if (canMoveDown) {
															moveEntry(slug, source, index + 1);
														}
													},
													currentGroupSlug,
													canMoveTo,
													moveTo: (destination) => {
														if (canMoveTo(destination)) {
															const bucket = bucketOf(destination);
															moveEntry(slug, bucket, entryLists[bucket]?.length ?? 0);
														}
													},
												},
												registerActionTrigger(`entry:${slug}`),
											)}
										</ItemActions>
									</catalogOrder.Entry>
								);
							})}
						</ItemGroup>
					);
				};

				// Practices whose group is missing appear in Unassigned, but keep their saved source
				// until the user moves them. They do not occupy positions in the Unassigned list.
				const unassigned = [
					...(lists[UNASSIGNED_CATALOG_BUCKET] ?? []),
					...unassignedSources.flatMap((slug) => lists[slug] ?? []),
				];

				return (
					<>
						<p id={instructionsId} className="sr-only">
							Press Space to pick up a row. Use Up and Down to change its position. For a practice,
							use Left and Right to change groups. Press Space to drop or Escape to cancel. You can
							also move a row from its actions menu.
						</p>
						{unassignedSources.length > 0 && (
							<p id={missingGroupInstructionsId} className="sr-only">
								The group no longer exists. Use the actions menu to move this practice.
							</p>
						)}
						<Accordion
							className="space-y-2"
							multiple
							value={order.filter(
								(slug) =>
									forceOpenGroupSlugs?.has(slug) === true ||
									openingGroup === slug ||
									!collapsedGroups.includes(slug),
							)}
							onValueChange={(open) => {
								// Groups hidden by a filter keep their previous collapsed state.
								setCollapsedGroups((collapsed) => [
									...collapsed.filter((slug) => !groupBySlug.has(slug) || slug === openingGroup),
									...order.filter((slug) => slug !== openingGroup && !open.includes(slug)),
								]);
							}}
						>
							{order.map((slug) => {
								const group = groupBySlug.get(slug);
								if (group === undefined) {
									return null;
								}
								const index = groupOrder.indexOf(slug);
								const disabled = !canMoveGroup(slug);
								const canMoveUp = !disabled && index > 0;
								const canMoveDown = !disabled && index < groupOrder.length - 1;
								const slugs = lists[slug] ?? [];
								return (
									<catalogOrder.Group
										key={slug}
										value={slug}
										render={<AccordionItem value={slug} variant="card" />}
										className="data-dragging:opacity-40 data-moving:border-primary/60 data-receiving:border-primary/60"
									>
										<div className="flex items-center gap-2 rounded-lg px-2">
											<catalogOrder.GroupHandle
												value={slug}
												render={<Button variant="quiet" size="icon" />}
												className={handleClassName}
												aria-label={`Reorder ${group.name}`}
												aria-describedby={instructionsId}
												disabled={disabled}
											>
												<GripVertical className="size-4" aria-hidden />
											</catalogOrder.GroupHandle>
											{renderGroupLeading?.(group)}
											<AccordionTrigger
												headingLevel={2}
												disabled={forceOpenGroupSlugs?.has(slug)}
												className="py-2.5 hover:no-underline disabled:opacity-100"
											>
												<span className="flex min-w-0 flex-wrap items-center gap-2">
													<span className="min-w-0 font-medium break-words">{group.name}</span>
													<Badge variant="secondary" className="shrink-0">
														{slugs.length}
													</Badge>
													{renderGroupMeta?.(group)}
												</span>
											</AccordionTrigger>
											<div className="ml-auto flex items-center gap-2">
												{renderGroupActions(
													group,
													{
														canMoveUp,
														canMoveDown,
														moveUp: () => {
															if (canMoveUp) {
																moveGroup(slug, index - 1);
															}
														},
														moveDown: () => {
															if (canMoveDown) {
																moveGroup(slug, index + 1);
															}
														},
													},
													registerActionTrigger(`group:${slug}`),
												)}
											</div>
										</div>
										<AccordionContent
											render={<div className="animate-none!" />}
											className="px-2 pb-2 sm:pl-9"
										>
											<div className={bucketClassName}>{renderBucket(slug, slugs)}</div>
										</AccordionContent>
									</catalogOrder.Group>
								);
							})}
						</Accordion>

						{(entries.length > 0 || groups.length > 0) && (
							<catalogOrder.List
								value={UNASSIGNED_CATALOG_BUCKET}
								className="rounded-lg border border-dashed data-receiving:border-primary/60 data-receiving:bg-accent/50"
							>
								<div className="flex items-center gap-2 border-b border-dashed px-3 py-2">
									<span className="text-sm font-semibold text-muted-foreground">
										{unassignedLabel}
									</span>
									<Badge variant="secondary">{unassigned.length}</Badge>
								</div>
								<div className="px-2 py-1">
									<div className={bucketClassName}>{renderBucket(null, unassigned)}</div>
								</div>
							</catalogOrder.List>
						)}
					</>
				);
			}}
		</catalogOrder.Root>
	);
}
