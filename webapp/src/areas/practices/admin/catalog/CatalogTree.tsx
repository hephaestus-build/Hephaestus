import { MoreHorizontal } from "lucide-react";
import type { CatalogWorkType } from "@/areas/practices/admin/practice-editor/constants";

import type { CatalogGroup, CatalogPractice } from "@/api/types.gen";
import {
	type CatalogEntryMoveActions,
	type CatalogMoveActions,
	SortableCatalogTree,
	UNASSIGNED_CATALOG_BUCKET,
} from "@/areas/practices/admin/practice-editor/SortableCatalogTree";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuRadioGroup,
	DropdownMenuRadioItem,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Spinner } from "@/components/ui/spinner";
import { Switch } from "@/components/ui/switch";
import { hasText } from "@/lib/text";
import { useSpinDelay } from "@/lib/use-spin-delay";

import { catalogGroupLevel, catalogPracticeLevel } from "./catalog-search";
import { CatalogEntryBadges } from "./CatalogEntryBadges";

interface TreePractice {
	slug: string;
	name: string;
	groupSlug: string | null;
	position: number;
	missingGroupSlug?: string;
	moveSourceGroupSlug?: string;
	practice: CatalogPractice;
}

// Automated review is the default; badge only exceptions.
const REVIEWED_BY_BADGE = {
	HEPHAESTUS: undefined,
	PEOPLE: "Reviewed by people",
	NOBODY: "Guidance only",
} as const satisfies Record<CatalogPractice["definition"]["reviewedBy"]["by"], string | undefined>;

export interface CatalogTreeProps {
	itemTypes?: readonly CatalogWorkType[];
	groups: readonly CatalogGroup[];
	practices: readonly CatalogPractice[];
	visibleGroupSlugs: ReadonlySet<string>;
	visiblePracticeSlugs: ReadonlySet<string>;
	forceOpenGroupSlugs?: ReadonlySet<string>;
	canReorder: boolean;
	writePending: boolean;
	pendingPracticeSlugs: ReadonlySet<string>;
	pendingGroupSlugs: ReadonlySet<string>;
	onPracticeStatusChange: (practice: CatalogPractice, offered: boolean) => void;
	onGroupStatusChange: (group: CatalogGroup, offered: boolean) => void;
	onExcludeGroup: (group: CatalogGroup) => void;
	onReorderGroups: (orderedSlugs: string[]) => void;
	onPlacePractice: (practiceSlug: string, groupSlug: string | null, position: number) => void;
}

export function CatalogTree({
	itemTypes,
	groups,
	practices,
	visibleGroupSlugs,
	visiblePracticeSlugs,
	forceOpenGroupSlugs,
	canReorder,
	writePending,
	pendingPracticeSlugs,
	pendingGroupSlugs,
	onPracticeStatusChange,
	onGroupStatusChange,
	onExcludeGroup,
	onReorderGroups,
	onPlacePractice,
}: CatalogTreeProps) {
	const knownGroups = new Set(groups.map((group) => group.slug));
	const treePractices: TreePractice[] = practices.map((practice) => {
		const missingGroupSlug =
			hasText(practice.groupSlug) && !knownGroups.has(practice.groupSlug)
				? practice.groupSlug
				: undefined;
		return {
			slug: practice.slug,
			name: practice.definition.name,
			groupSlug: missingGroupSlug === undefined ? practice.groupSlug : null,
			position: practice.position,
			missingGroupSlug,
			moveSourceGroupSlug: missingGroupSlug,
			practice,
		};
	});
	const allPracticeSlugs = new Set(practices.map((practice) => practice.slug));
	const blockedBuckets = canReorder
		? new Set<string>()
		: new Set([...groups.map((group) => group.slug), UNASSIGNED_CATALOG_BUCKET]);

	return (
		<SortableCatalogTree
			groups={groups.filter((group) => visibleGroupSlugs.has(group.slug))}
			entries={treePractices}
			visibleEntrySlugs={visiblePracticeSlugs}
			forceOpenGroupSlugs={forceOpenGroupSlugs}
			groupReorderDisabled={!canReorder || writePending}
			disabledGroupSlugs={pendingGroupSlugs}
			// The grips stay in the page while a write runs: a grip that unmounts takes focus with it.
			disabledEntrySlugs={writePending ? allPracticeSlugs : pendingPracticeSlugs}
			blockedEntryOrderBuckets={blockedBuckets}
			blockedMoveDestinationSlugs={blockedBuckets}
			showEntryReorderHandles={canReorder}
			onReorderGroups={onReorderGroups}
			onPlaceEntry={onPlacePractice}
			renderGroupLeading={(group) => (
				<GroupPill
					slug={group.slug}
					name={group.name}
					icon={group.icon ?? undefined}
					color={group.color ?? undefined}
				/>
			)}
			renderGroupMeta={(group) => <CatalogEntryBadges status={group} kind="group" />}
			renderGroupActions={(group, move) => (
				<GroupActions
					group={group}
					move={move}

					pending={pendingGroupSlugs.has(group.slug)}
					disabled={writePending}
					onStatusChange={onGroupStatusChange}
					onExclude={onExcludeGroup}
				/>
			)}
			renderEntryContent={(entry) => (
				<PracticeDetails
					entry={entry}
					itemType={itemTypes?.find((type) => type.kind === entry.practice.kind)}
				/>
			)}
			renderEntryActions={(entry, move) => (
				<PracticeActions
					entry={entry}
					groups={groups}
					move={move}

					pending={pendingPracticeSlugs.has(entry.slug)}
					disabled={writePending}
					onStatusChange={onPracticeStatusChange}
				/>
			)}
			getEmptyLabel={(groupSlug, total) => {
				if (total > 0) {
					return "No matching practices";
				}
				return groupSlug === null ? "Nothing unassigned" : "No practices here";
			}}
		/>
	);
}

function GroupActions({
	group,
	move,

	pending,
	disabled,
	onStatusChange,
	onExclude,
}: {
	group: CatalogGroup;
	move: CatalogMoveActions;

	pending: boolean;
	disabled: boolean;
	onStatusChange: (group: CatalogGroup, offered: boolean) => void;
	onExclude: (group: CatalogGroup) => void;
}) {
	return (
		<>
			<SavingStatus name={group.name} pending={pending} />
			<Switch
				className="hidden sm:inline-flex"
				checked={!group.excluded}
				// The switch shows the saved choice: an include waits for the server, and an exclude asks first.
				onCheckedChange={(offered, details) => {
					details.cancel();
					if (offered) {
						onStatusChange(group, true);
					} else {
						onExclude(group);
					}
				}}
				disabled={disabled}
				aria-busy={pending}
				aria-label={`Include ${group.name} for workspaces`}
				data-agent-confirm={`Includes or excludes ${group.name} in the catalog of every workspace.`}
			/>
			<DropdownMenu>
				<DropdownMenuTrigger
					render={
						<Button
							ref={move.triggerRef}
							variant="ghost"
							size="icon-sm"
							disabled={disabled}
							aria-label={`More actions for ${group.name}`}
						>
							<MoreHorizontal className="size-4" />
						</Button>
					}
				/>
				{/* Outside the row: `CatalogMoveActions` says why. */}
				<DropdownMenuContent align="end" container={document.body} finalFocus={move.finalFocus}>
					<DropdownMenuItem render={<DetailStackLink entry={catalogGroupLevel(group.slug)} />}>
						Edit group
					</DropdownMenuItem>
					<DropdownMenuSeparator />
					<DropdownMenuGroup>
						<DropdownMenuLabel>Order</DropdownMenuLabel>
						<DropdownMenuItem disabled={!move.canMoveUp} onSelect={move.moveUp}>
							Move up
						</DropdownMenuItem>
						<DropdownMenuItem disabled={!move.canMoveDown} onSelect={move.moveDown}>
							Move down
						</DropdownMenuItem>
					</DropdownMenuGroup>
					<DropdownMenuSeparator />
					{group.excluded ? (
						<DropdownMenuItem onSelect={() => onStatusChange(group, true)}>
							Include for workspaces
						</DropdownMenuItem>
					) : (
						<DropdownMenuItem variant="destructive" onSelect={() => onExclude(group)}>
							Exclude from workspaces
						</DropdownMenuItem>
					)}
				</DropdownMenuContent>
			</DropdownMenu>
		</>
	);
}

function PracticeDetails({ entry, itemType }: { entry: TreePractice; itemType?: CatalogWorkType }) {
	const { practice } = entry;
	const parentUnavailable =
		hasText(entry.missingGroupSlug) || (!practice.excluded && !practice.offered);
	const reviewedBy = REVIEWED_BY_BADGE[practice.definition.reviewedBy.by];
	return (
		<ItemContent className="min-w-0">
			<ItemTitle className="w-full min-w-0">
				<DetailStackLink
					entry={catalogPracticeLevel(practice.slug)}
					className="rounded-sm break-words hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-hidden"
				>
					{entry.name}
				</DetailStackLink>
			</ItemTitle>
			<ItemDescription className="flex flex-wrap items-center gap-1.5">
				<WorkTypeLabel itemKind={practice.kind} events={itemType?.events} />
				{reviewedBy !== undefined && <Badge variant="outline">{reviewedBy}</Badge>}
				{hasText(practice.blockedReason) && (
					<span className="wrap-anywhere">{practice.blockedReason}</span>
				)}
				{!hasText(practice.blockedReason) && parentUnavailable && (
					<Badge variant="outline">
						{hasText(entry.missingGroupSlug)
							? "Group no longer exists"
							: "Excluded because its group is excluded"}
					</Badge>
				)}
				<CatalogEntryBadges status={practice} kind="practice" />
			</ItemDescription>
		</ItemContent>
	);
}

function PracticeActions({
	entry,
	groups,
	move,

	pending,
	disabled,
	onStatusChange,
}: {
	entry: TreePractice;
	groups: readonly CatalogGroup[];
	move: CatalogEntryMoveActions;

	pending: boolean;
	disabled: boolean;
	onStatusChange: (practice: CatalogPractice, offered: boolean) => void;
}) {
	const { practice } = entry;
	const missingGroup = hasText(entry.missingGroupSlug);
	const group = hasText(entry.groupSlug)
		? groups.find((candidate) => candidate.slug === entry.groupSlug)
		: undefined;
	const parentUnavailable = missingGroup || group?.excluded === true;
	let includeLabel = "Include for workspaces";
	let switchLabel = `Include ${entry.name} for workspaces`;
	if (missingGroup) {
		includeLabel = "Move to Unassigned or an included group first";
		switchLabel = `${entry.name} cannot be included until it is moved out of the missing group`;
	} else if (parentUnavailable) {
		includeLabel = "Include when its group is included";
		switchLabel = practice.excluded
			? `${entry.name} is excluded from workspaces`
			: `${entry.name} is excluded because its group is excluded`;
	}
	return (
		<>
			<SavingStatus name={entry.name} pending={pending} />
			{!hasText(practice.blockedReason) && (
				<Switch
					className="hidden sm:inline-flex"
					checked={practice.offered}
					// The switch shows the saved choice, as the group's does.
					onCheckedChange={(offered, details) => {
						details.cancel();
						onStatusChange(practice, offered);
					}}
					disabled={disabled || parentUnavailable}
					aria-busy={pending}
					aria-label={switchLabel}
					data-agent-confirm={`Includes or excludes ${entry.name} in the catalog of every workspace.`}
				/>
			)}
			<DropdownMenu>
				<DropdownMenuTrigger
					render={
						<Button
							ref={move.triggerRef}
							variant="ghost"
							size="icon-sm"
							disabled={disabled}
							aria-label={`More actions for ${entry.name}`}
						>
							<MoreHorizontal className="size-4" />
						</Button>
					}
				/>
				{/* Outside the row: `CatalogMoveActions` says why. */}
				<DropdownMenuContent align="end" container={document.body} finalFocus={move.finalFocus}>
					<DropdownMenuItem
						render={<DetailStackLink entry={catalogPracticeLevel(practice.slug)} />}
					>
						Edit practice
					</DropdownMenuItem>
					<DropdownMenuSeparator />
					<DropdownMenuGroup>
						<DropdownMenuLabel>Order</DropdownMenuLabel>
						<DropdownMenuItem disabled={!move.canMoveUp} onSelect={move.moveUp}>
							Move up
						</DropdownMenuItem>
						<DropdownMenuItem disabled={!move.canMoveDown} onSelect={move.moveDown}>
							Move down
						</DropdownMenuItem>
					</DropdownMenuGroup>
					<DropdownMenuSeparator />
					<DropdownMenuGroup>
						<DropdownMenuLabel>Move to</DropdownMenuLabel>
						<DropdownMenuRadioGroup
							value={entry.missingGroupSlug ?? entry.groupSlug ?? UNASSIGNED_CATALOG_BUCKET}
							onValueChange={(value) =>
								move.moveTo(value === UNASSIGNED_CATALOG_BUCKET ? null : value)
							}
						>
							<DropdownMenuRadioItem
								value={UNASSIGNED_CATALOG_BUCKET}
								disabled={move.currentGroupSlug !== null && !move.canMoveTo(null)}
								closeOnSelect
							>
								Unassigned
							</DropdownMenuRadioItem>
							{groups.map((destination) => (
								<DropdownMenuRadioItem
									key={destination.slug}
									value={destination.slug}
									disabled={
										move.currentGroupSlug !== destination.slug && !move.canMoveTo(destination.slug)
									}
									closeOnSelect
								>
									{destination.name}
									{destination.excluded && " (excluded)"}
								</DropdownMenuRadioItem>
							))}
						</DropdownMenuRadioGroup>
					</DropdownMenuGroup>
					<DropdownMenuSeparator />
					{practice.excluded ? (
						<DropdownMenuItem
							disabled={missingGroup}
							onSelect={() => onStatusChange(practice, true)}
						>
							{hasText(practice.blockedReason) ? "Remove exclusion" : includeLabel}
						</DropdownMenuItem>
					) : (
						<DropdownMenuItem
							variant="destructive"
							onSelect={() => onStatusChange(practice, false)}
						>
							Exclude from workspaces
						</DropdownMenuItem>
					)}
				</DropdownMenuContent>
			</DropdownMenu>
		</>
	);
}

/**
 * The row's save, said once. The live region mounts with the row and only its text changes, so a
 * screen reader announces "Saving …" when a save starts (ARIA22). A save that ends within a second
 * shows and says nothing (`webapp/DESIGN.md` § Loading and errors). The spinner is only seen.
 */
function SavingStatus({ name, pending }: { name: string; pending: boolean }) {
	const showSaving = useSpinDelay(pending, { delay: 1000, minDuration: 500 });
	return (
		<>
			{showSaving && <Spinner className="size-4 text-muted-foreground" />}
			<span role="status" className="sr-only">
				{showSaving ? `Saving ${name}…` : ""}
			</span>
		</>
	);
}
