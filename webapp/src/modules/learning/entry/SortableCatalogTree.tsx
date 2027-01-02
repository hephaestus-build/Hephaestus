import { keepFocus } from "@ui-sdk/core";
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

import { byPosition, catalogOrder, type MoveSource } from "@/modules/learning/entry/catalog-order";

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
}

/**
 * A menu that calls these renders outside the row, with `container`. UI SDK's `move` puts focus back
 * on the control at the same place in the moved row, and counts the items of a menu open in the row,
 * which are gone once the menu closes.
 */
export interface CatalogMoveActions {
	/** Attach to the actions button and the menu content. A move can replace the button. */
	triggerRef: (node: HTMLButtonElement | null) => void;
	finalFocus: () => HTMLButtonElement | null;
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
	renderGroupActions: (group: TGroup, actions: CatalogMoveActions) => ReactNode;
	renderEntryContent: (entry: TEntry) => ReactNode;
	renderEntryActions: (entry: TEntry, actions: CatalogEntryMoveActions) => ReactNode;
	getEmptyLabel: (groupSlug: string | null, total: number) => ReactNode;
	unassignedLabel?: string;
	/** What a group is called when a move is announced. */
	groupNoun?: string;
	/** Off where the caller sorts the unassigned rows itself: they then have no grip and no order to change. */
	canOrderUnassigned?: boolean;
	/** For a long list: a reader with a keyboard then passes the groups and not every row. */
	startsClosed?: boolean;
}

const handleClassName =
	"shrink-0 cursor-grab touch-none active:cursor-grabbing aria-disabled:cursor-default aria-disabled:opacity-50";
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
	groupNoun = "group",
	canOrderUnassigned = true,
	startsClosed = false,
}: SortableCatalogTreeProps<TGroup, TEntry>) {
	const [collapsedGroups, setCollapsedGroups] = useState<readonly string[]>(() =>
		startsClosed ? groups.map(({ slug }) => slug) : [],
	);
	// The control that started a move, until the move's save settles. `sawSave` tells a render that
	// has not yet seen the save start from one that sees it end.
	const focusAfterMove = useRef<{ key: string; sawSave: boolean; node?: HTMLButtonElement } | null>(
		null,
	);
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
		!blockedEntryOrderBuckets.has(bucket) &&
		!unassignedSources.includes(bucket) &&
		(canOrderUnassigned || bucket !== UNASSIGNED_CATALOG_BUCKET);
	const canPickUpEntry = (slug: string) => {
		const entry = entryBySlug.get(slug);
		return entry !== undefined && canMoveEntry(slug) && canReorderEntries(sourceOf(entry));
	};
	const acceptsEntry = (slug: string, destination: string) => {
		const entry = entryBySlug.get(slug);
		return (
			entry !== undefined &&
			(destination === UNASSIGNED_CATALOG_BUCKET || groupBySlug.has(destination)) &&
			!blockedMoveDestinationSlugs.has(destination)
		);
	};

	const entriesChangeLists = [...groupOrder, UNASSIGNED_CATALOG_BUCKET].some(
		(slug) => !blockedMoveDestinationSlugs.has(slug),
	);

	const unassignedMissingRows = (movedSlug: string) =>
		unassignedSources
			.flatMap((source) => entryLists[source] ?? [])
			.filter((slug) => slug !== movedSlug).length;

	const followMove = (kind: "group" | "entry", slug: string, source: MoveSource) => {
		if (source !== "pointer") {
			focusAfterMove.current = {
				key: `${source === "menu" ? "action" : "grip"}:${kind}:${slug}`,
				sawSave: false,
			};
		}
	};

	/**
	 * A save can remount the row, and a refused save puts it back in its saved group. Either loses
	 * focus. The control that started the move takes it back, but only while focus is lost: a reader
	 * who has moved on keeps their place. The control stays the target until its save has started and
	 * ended, so a rollback gets the same restore as the move. The target ends with the save, whether
	 * or not focus came back, so a later render never pulls focus away from another task.
	 */
	const registerFocusTarget =
		(key: string, saving: boolean) => (node: HTMLButtonElement | null) => {
			const target = focusAfterMove.current;
			if (node === null || target?.key !== key) {
				return;
			}
			if (saving) {
				target.sawSave = true;
			}
			target.node = node;
			keepFocus(() => (node.isConnected && !node.disabled ? node : undefined));
			if (!saving && target.sawSave) {
				focusAfterMove.current = null;
			}
		};

	const menuFocus = (key: string, saving: boolean) => ({
		triggerRef: registerFocusTarget(key, saving),
		finalFocus: () => {
			const target = focusAfterMove.current;
			return target?.key === key ? (target.node ?? null) : null;
		},
	});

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
				groupLabel: (slug) => {
					const name = groupBySlug.get(slug)?.name;
					return name === undefined ? undefined : `${name} ${groupNoun}`;
				},
				entryLabel: (slug) => entryBySlug.get(slug)?.name,
				listLabel: (slug) =>
					slug === UNASSIGNED_CATALOG_BUCKET ? unassignedLabel : groupBySlug.get(slug)?.name,
				listOrder: [...groupOrder, ...unassignedSources, UNASSIGNED_CATALOG_BUCKET],
				// Practices whose group is missing show in Unassigned, which the user counts, but they
				// stay out of its list.
				listTotal: (list, total, key) =>
					list === UNASSIGNED_CATALOG_BUCKET ? total + unassignedMissingRows(key) : total,
				onGroupMove: (order, slug, source) => {
					if (slug !== undefined) {
						followMove("group", slug, source);
					}
					onReorderGroups(order);
				},
				onEntryMove: (slug, destination, position, source) => {
					const groupSlug = destination === UNASSIGNED_CATALOG_BUCKET ? null : destination;
					if (groupSlug !== null) {
						setCollapsedGroups((collapsed) =>
							collapsed.includes(groupSlug)
								? collapsed.filter((group) => group !== groupSlug)
								: collapsed,
						);
					}
					followMove("entry", slug, source);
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
								const saving = disabledEntrySlugs.has(slug);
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
										{showEntryReorderHandles &&
											(canOrderUnassigned || source !== UNASSIGNED_CATALOG_BUCKET) && (
												<catalogOrder.EntryHandle
													value={slug}
													render={<Button variant="quiet" size="icon-sm" focusableWhenDisabled />}
													className={handleClassName}
													ref={registerFocusTarget(`grip:entry:${slug}`, saving)}
													aria-label={`Reorder ${entry.name}`}
													aria-describedby={
														entry.moveSourceGroupSlug === undefined
															? instructionsId
															: missingGroupInstructionsId
													}
													// A native `disabled` would blur the grip that a save started from, and the reason
													// above would stay out of reach of Tab.
													disabled={!canReorder}
												>
													<GripVertical className="size-4" aria-hidden />
												</catalogOrder.EntryHandle>
											)}
										{renderEntryContent(entry)}
										<ItemActions className="ml-auto">
											{renderEntryActions(entry, {
												...menuFocus(`action:entry:${slug}`, saving),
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
											})}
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
							Press Space to pick up a row. Use Up and Down to change its position.
							{entriesChangeLists && " For a practice, use Left and Right to change groups."} Press
							Space to drop or Escape to cancel. You can also move a row from its actions menu.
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
												render={<Button variant="quiet" size="icon" focusableWhenDisabled />}
												className={handleClassName}
												ref={registerFocusTarget(`grip:group:${slug}`, disabled)}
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
												{renderGroupActions(group, {
													...menuFocus(`action:group:${slug}`, disabled),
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
												})}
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

						{(canOrderUnassigned
							? entries.length > 0 || groups.length > 0
							: unassigned.length > 0) && (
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
