import { Link } from "@tanstack/react-router";
import { Library, ListChecks, MoreHorizontal, Plus } from "lucide-react";
import { type ReactNode, useState } from "react";
import { REVIEWED_BY_LABELS } from "@/components/practice-vocabulary/reviewed-by-defs";
import { useWorkOptions } from "@/lib/work-options";

import { cn } from "cn";
import type { Practice, PracticeGroup } from "@/api/types.gen";
import {
	type CatalogWorkType,
	practiceKindFilters,
} from "@/areas/practices/admin/practice-editor/constants";
import { GroupVisualPicker } from "@/areas/practices/admin/practice-editor/GroupVisualPicker";
import {
	type CatalogEntryMoveActions,
	type CatalogMoveActions,
	SortableCatalogTree,
	UNASSIGNED_CATALOG_BUCKET,
} from "@/areas/practices/admin/practice-editor/SortableCatalogTree";
import type { AdoptablePractice } from "@/areas/practices/admin/practices/catalog-adoption";
import { PracticeListSkeleton } from "@/areas/practices/admin/practices/PracticeSkeletons";
import { WorkspaceAvailablePracticeList } from "@/areas/practices/admin/practices/WorkspaceAvailablePracticeList";
import {
	type GroupDetails,
	WorkspaceGroupDetailsDialog,
} from "@/areas/practices/admin/practices/WorkspaceGroupDetailsDialog";
import { FeedbackModeBadge } from "@/areas/practices/vocabulary/FeedbackModeBadge";
import { PRACTICE_STATE_DEFS } from "@/areas/practices/vocabulary/practice-state-defs";
import { PROFILE_VISIBILITY_DEFS } from "@/areas/practices/vocabulary/profile-visibility-defs";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FeedbackModeSourceNote } from "@/components/practice-vocabulary/FeedbackModeSourceNote";
import { practiceFormLevel } from "@/components/practice-vocabulary/practice-setup-address";
import { Button, buttonVariants } from "@/components/ui/button";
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
import { Switch } from "@/components/ui/switch";
import { Toggle } from "@/components/ui/toggle";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { WorkTypeLabel } from "@/integrations/items/WorkTypeLabel";
import { itemKindNoun } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";
import { currentDefinition } from "@/lib/practice-definition";
import { feedbackModeSourceOf, postsNothingOnTheWork } from "@/lib/practice-feedback-mode";
import { hasText } from "@/lib/text";

import { WorkspaceCatalogOriginBadge, canResetToCatalog } from "./WorkspaceCatalogOriginBadge";

export type FocusFilter = string;

interface PracticeRow {
	slug: string;
	groupSlug: string | null;
	position: number;
	name: string;
	practice: Practice;
}

export interface PracticeCatalogPendingState {
	groupSlugs: ReadonlySet<string>;
	practiceSlugs: ReadonlySet<string>;
	groupStructure: boolean;
	blockedMoveDestinationSlugs: ReadonlySet<string>;
	blockedPracticeOrderBuckets: ReadonlySet<string>;
	creatingGroup: boolean;
}

export type LibraryState = PanelState<{ practices: AdoptablePractice[] }>;

export interface PracticeLibrary {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	state: LibraryState;
}

export interface WorkspacePracticeCatalogProps {
	itemTypes?: readonly CatalogWorkType[];
	waiting?: ReadonlySet<string>;
	workspaceSlug: string;
	groups: PracticeGroup[];
	practices: Practice[];
	pending: PracticeCatalogPendingState;
	focusFilter: FocusFilter;
	onFocusFilterChange: (f: FocusFilter) => void;
	onCreateGroup: (details: GroupDetails) => Promise<boolean>;
	onUpdateGroup: (group: PracticeGroup, details: GroupDetails) => Promise<boolean>;
	onSetGroupShownToDevelopers: (group: PracticeGroup, shownToPeople: boolean) => void;
	onDeleteGroup: (group: PracticeGroup) => void;
	/**
	 * The id of the heading that takes focus when a group leaves while its actions button has focus, as
	 * after a confirmation dismissed while the delete ran.
	 */
	removedFocusId: string;
	onResetGroup: (slug: string) => void;
	onReorderGroups: (orderedSlugs: string[]) => void;
	onSetGroupVisual: (group: PracticeGroup, patch: { icon?: string; color?: string }) => void;
	onDeletePractice: (practice: Practice) => void;
	/** Asks before the practice is stopped; see `WorkspaceStopPracticeDialog`. */
	onStopPractice: (practice: Practice) => void;
	onResumePractice: (practice: Practice) => void;
	/** Asks before the catalog's version replaces the practice; see `WorkspaceResetToCatalogDialog`. */
	onResetPractice: (practice: Practice) => void;
	/** Saves the practice as a ZIP archive of its folder of files. */
	onDownloadPractice: (practice: Practice) => void;
	onMovePractice: (practiceSlug: string, groupSlug: string | null, position: number) => void;
	library?: PracticeLibrary;
}

export function WorkspacePracticeCatalog({
	waiting,
	workspaceSlug,
	groups,
	itemTypes,
	practices,
	pending,
	focusFilter,
	onFocusFilterChange,
	onCreateGroup,
	onUpdateGroup,
	onSetGroupShownToDevelopers,
	onDeleteGroup,
	removedFocusId,
	onResetGroup,
	onReorderGroups,
	onSetGroupVisual,
	onDeletePractice,
	onStopPractice,
	onResumePractice,
	onResetPractice,
	onDownloadPractice,
	onMovePractice,
	library,
}: WorkspacePracticeCatalogProps) {
	const options = useWorkOptions();
	const filters = practiceKindFilters(
		library?.state.status === "ready" ? [...practices, ...library.state.practices] : practices,
		focusFilter,
		options,
		itemTypes,
	);
	const [namingGroup, setNamingGroup] = useState<PracticeGroup | null | undefined>(undefined);
	const rows: PracticeRow[] = practices.map((practice) => ({
		slug: practice.slug,
		groupSlug: practice.groupSlug,
		position: practice.position,
		name: currentDefinition(practice).name,
		practice,
	}));
	const visiblePracticeSlugs = new Set(
		practices
			.filter((practice) => focusFilter === "ALL" || practice.kind === focusFilter)
			.map((practice) => practice.slug),
	);
	const visibleCatalogPractices =
		library?.state.status === "ready"
			? library.state.practices.filter(
					(practice) => focusFilter === "ALL" || practice.kind === focusFilter,
				)
			: undefined;
	const forceOpenGroupSlugs =
		focusFilter === "ALL"
			? undefined
			: new Set(
					practices
						.filter((practice) => visiblePracticeSlugs.has(practice.slug))
						.map((practice) => practice.groupSlug)
						.filter((slug): slug is string => Boolean(slug)),
				);
	const groupNames = new Map(groups.map((group) => [group.slug, group.name]));
	const inheritedFromFor = (practice: Practice) =>
		(hasText(practice.groupSlug) ? groupNames.get(practice.groupSlug) : null) ?? null;

	let catalogContent: ReactNode;
	if (library?.state.status === "error") {
		catalogContent = (
			<QueryErrorAlert
				error={library.state.error}
				title="We could not load the catalog"
				pending={library.state.pending}
				onRetry={library.state.onRetry}
			/>
		);
	} else if (visibleCatalogPractices) {
		catalogContent = (
			<WorkspaceAvailablePracticeList
				practices={visibleCatalogPractices}
				existingGroupSlugs={new Set(groups.map((group) => group.slug))}
			/>
		);
	} else {
		catalogContent = <PracticeListSkeleton rows={4} />;
	}

	return (
		<div className="space-y-4">
			<CatalogToolbar
				filters={filters}
				focusFilter={focusFilter}
				onFocusFilterChange={onFocusFilterChange}
				onCreateGroup={() => setNamingGroup(null)}
				creatingGroup={pending.creatingGroup}
				groupStructurePending={pending.groupStructure}
				library={library}
			/>
			{library?.open === true && (
				<Section
					size="sm"
					title="Instance catalog"
					description="Add a practice to your workspace to get your own copy. Later catalog updates apply only when you accept them."
					// Arrives rather than appears: the toggle is above it, so a section that simply exists
					// on the next frame gives no clue where it came from. Short, and off under
					// `prefers-reduced-motion`, where the arrival is the information and the travel is not.
					className="rounded-lg border bg-muted/50 p-4 motion-safe:transition-[opacity,translate] motion-safe:duration-200 motion-safe:ease-enter motion-safe:starting:-translate-y-2 motion-safe:starting:opacity-0"
				>
					{catalogContent}
				</Section>
			)}
			{focusFilter !== "ALL" && (
				<p className="text-sm text-muted-foreground">Clear the filter to reorder practices.</p>
			)}

			<SortableCatalogTree
				groups={groups}
				entries={rows}
				visibleEntrySlugs={visiblePracticeSlugs}
				forceOpenGroupSlugs={forceOpenGroupSlugs}
				groupReorderDisabled={pending.groupStructure}
				disabledGroupSlugs={pending.groupSlugs}
				disabledEntrySlugs={pending.practiceSlugs}
				blockedEntryOrderBuckets={pending.blockedPracticeOrderBuckets}
				blockedMoveDestinationSlugs={pending.blockedMoveDestinationSlugs}
				showEntryReorderHandles={focusFilter === "ALL"}
				onReorderGroups={onReorderGroups}
				onPlaceEntry={onMovePractice}
				renderGroupLeading={(group) => (
					<GroupVisualPicker
						name={group.name}
						icon={group.icon}
						color={group.color}
						savesOnChange
						onChange={(patch) => onSetGroupVisual(group, patch)}
						disabled={pending.groupSlugs.has(group.slug)}
					/>
				)}
				renderGroupMeta={(group) => (
					<>
						{!group.shownToPeople && <StatusBadge def={PROFILE_VISIBILITY_DEFS.HIDDEN} />}
						<WorkspaceCatalogOriginBadge origin={group.catalogOrigin} kind="group" />
					</>
				)}
				renderGroupActions={(group, move) => (
					<GroupActions
						group={group}
						move={move}

						pending={pending.groupSlugs.has(group.slug)}
						structurePending={pending.groupStructure}
						onRename={() => setNamingGroup(group)}
						onSetShownToDevelopers={onSetGroupShownToDevelopers}
						onDelete={onDeleteGroup}
						removedFocusId={removedFocusId}
						onReset={onResetGroup}
					/>
				)}
				renderEntryContent={(row) => (
					<PracticeRowDetails
						itemType={itemTypes?.find((type) => type.kind === row.practice.kind)}
						waiting={waiting?.has(row.slug)}
						practice={row.practice}
						inheritedFrom={inheritedFromFor(row.practice)}
						title={
							<DetailStackLink
								entry={{ kind: "practice", id: row.slug }}
								className="rounded-sm break-words hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-hidden"
							>
								{row.name}
							</DetailStackLink>
						}
					/>
				)}
				renderEntryActions={(row, move) => (
					<PracticeActions
						practice={row.practice}
						workspaceSlug={workspaceSlug}
						groups={groups}
						move={move}

						pending={pending.practiceSlugs.has(row.slug)}
						onDelete={onDeletePractice}
						onStop={onStopPractice}
						onResume={onResumePractice}
						onReset={onResetPractice}
						onDownload={onDownloadPractice}
					/>
				)}
				getEmptyLabel={(groupSlug, total) => {
					if (total > 0) {
						return "No matching practices";
					}
					return groupSlug === null ? "Nothing unassigned" : "No practices here";
				}}
			/>

			{groups.length === 0 && practices.length === 0 ? (
				<EmptyState
					className="min-h-56"
					icon={<ListChecks aria-hidden />}
					title="No practices yet"
					description="Add one from the instance catalog, or write your own."
					action={
						<Button onClick={() => library?.onOpenChange(true)} disabled={!library}>
							<Library className="mr-1.5 size-4" aria-hidden />
							Show catalog
						</Button>
					}
				/>
			) : (
				focusFilter !== "ALL" &&
				visiblePracticeSlugs.size === 0 && (
					// Without a way out, the reader is left with per-group "No matching practices" strings
					// and a banner telling them to clear a filter, and no control that clears it.
					<EmptyState
						className="min-h-56"
						icon={<ListChecks aria-hidden />}
						title="No practices match this filter"
						description={`Nothing in this workspace reviews ${itemKindNoun(focusFilter, 2, options)}.`}
						action={
							<Button variant="outline" onClick={() => onFocusFilterChange("ALL")}>
								Clear the filter
							</Button>
						}
					/>
				)
			)}

			<WorkspaceGroupDetailsDialog
				group={namingGroup ?? null}
				open={namingGroup !== undefined}
				pending={namingGroup ? pending.groupSlugs.has(namingGroup.slug) : pending.creatingGroup}
				onOpenChange={(open) => {
					if (!open) {
						setNamingGroup(undefined);
					}
				}}
				onSubmit={async (details) =>
					namingGroup ? onUpdateGroup(namingGroup, details) : onCreateGroup(details)
				}
			/>
		</div>
	);
}

function CatalogToolbar({
	filters,
	focusFilter,
	onFocusFilterChange,
	onCreateGroup,
	creatingGroup,
	groupStructurePending,
	library,
}: {
	filters: ReturnType<typeof practiceKindFilters>;
	focusFilter: FocusFilter;
	onFocusFilterChange: (filter: FocusFilter) => void;
	onCreateGroup: () => void;
	creatingGroup: boolean;
	groupStructurePending: boolean;
	library?: PracticeLibrary;
}) {
	return (
		<div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
			<FilterToggle
				className="sm:shrink-0"
				label="Filter by kind of work"
				options={filters.map((option) => ({
					...option,
					content:
						"events" in option ? (
							<WorkTypeLabel itemKind={option.value} label={option.label} events={option.events} />
						) : undefined,
				}))}
				value={focusFilter}
				onChange={(filter) => onFocusFilterChange(filter)}
			/>
			<div className="grid gap-2 sm:flex">
				<Toggle
					variant="outline"
					pressed={library?.open ?? false}
					onPressedChange={(pressed) => library?.onOpenChange(pressed)}
				>
					<Library />
					Show catalog
				</Toggle>
				<Button
					variant="outline"
					onClick={onCreateGroup}
					disabled={groupStructurePending && !creatingGroup}
				>
					<Plus />
					Create group
				</Button>
				<DetailStackLink
					entry={practiceFormLevel()}
					className={cn(buttonVariants(), "w-full sm:w-auto")}
				>
					<Plus />
					Create practice
				</DetailStackLink>
			</div>
		</div>
	);
}

function GroupActions({
	group,
	move,

	pending,
	structurePending,
	onRename,
	onSetShownToDevelopers,
	onDelete,
	removedFocusId,
	onReset,
}: {
	group: PracticeGroup;
	move: CatalogMoveActions;

	pending: boolean;
	structurePending: boolean;
	onRename: () => void;
	onSetShownToDevelopers: (group: PracticeGroup, shownToPeople: boolean) => void;
	onDelete: (group: PracticeGroup) => void;
	removedFocusId: string;
	onReset: (slug: string) => void;
}) {
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);
	return (
		<span ref={keepFocusOnPage} className="contents">
			<Switch
				className="hidden sm:inline-flex"
				checked={group.shownToPeople}
				// The switch shows the saved value, so it refuses the change and asks for it instead.
				onCheckedChange={(shownToPeople, details) => {
					details.cancel();
					onSetShownToDevelopers(group, shownToPeople);
				}}
				disabled={pending}
				aria-label={`Show ${group.name} on Practices pages`}
				data-agent-confirm={`Shows or hides ${group.name} on the Practices pages of this workspace.`}
			/>
			<DropdownMenu>
				<DropdownMenuTrigger
					disabled={pending}
					focusableWhenDisabled
					render={
						<Button
							ref={move.triggerRef}
							variant="ghost"
							size="icon-sm"
							className="aria-disabled:opacity-50"
							aria-label={`More actions for ${group.name}`}
						>
							<MoreHorizontal className="size-4" />
						</Button>
					}
				/>
				{/* Outside the row: `CatalogMoveActions` says why. */}
				<DropdownMenuContent align="end" container={document.body} finalFocus={move.finalFocus}>
					<DropdownMenuItem disabled={pending} onSelect={onRename}>
						Rename
					</DropdownMenuItem>
					<DropdownMenuItem
						disabled={pending}
						onSelect={() => onSetShownToDevelopers(group, !group.shownToPeople)}
					>
						{group.shownToPeople ? "Hide from Practices pages" : "Show on Practices pages"}
					</DropdownMenuItem>
					{canResetToCatalog(group.catalogOrigin) && (
						<DropdownMenuItem disabled={pending} onSelect={() => onReset(group.slug)}>
							Reset to catalog
						</DropdownMenuItem>
					)}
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
					<DropdownMenuItem
						variant="destructive"
						disabled={pending || structurePending}
						onSelect={() => onDelete(group)}
					>
						Delete group
					</DropdownMenuItem>
				</DropdownMenuContent>
			</DropdownMenu>
		</span>
	);
}

function PracticeActions({
	practice,
	workspaceSlug,
	groups,
	move,

	pending,
	onDelete,
	onStop,
	onResume,
	onReset,
	onDownload,
}: {
	practice: Practice;
	workspaceSlug: string;
	groups: PracticeGroup[];
	move: CatalogEntryMoveActions;

	pending: boolean;
	onDelete: (practice: Practice) => void;
	onStop: (practice: Practice) => void;
	onResume: (practice: Practice) => void;
	onReset: (practice: Practice) => void;
	onDownload: (practice: Practice) => void;
}) {
	// The server resumes no practice whose current version still has a script.
	const hasScript = currentDefinition(practice).script !== null;
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button
						ref={move.triggerRef}
						variant="ghost"
						size="icon-sm"
						aria-label={`More actions for ${currentDefinition(practice).name}`}
					>
						<MoreHorizontal className="size-4" />
					</Button>
				}
			/>
			{/* Outside the row: `CatalogMoveActions` says why. */}
			<DropdownMenuContent align="end" container={document.body} finalFocus={move.finalFocus}>
				<DropdownMenuItem render={<DetailStackLink entry={practiceFormLevel(practice.slug)} />}>
					Edit practice
				</DropdownMenuItem>
				<DropdownMenuItem onSelect={() => onDownload(practice)}>Download as files</DropdownMenuItem>
				<DropdownMenuSeparator />
				<DropdownMenuItem
					render={
						<Link
							to="/w/$workspaceSlug/admin/practices/review"
							params={{ workspaceSlug }}
							search={{}}
						/>
					}
				>
					Change in review settings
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
						value={practice.groupSlug ?? UNASSIGNED_CATALOG_BUCKET}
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
						{groups.map((group) => (
							<DropdownMenuRadioItem
								key={group.slug}
								value={group.slug}
								disabled={move.currentGroupSlug !== group.slug && !move.canMoveTo(group.slug)}
								closeOnSelect
							>
								{group.name}
							</DropdownMenuRadioItem>
						))}
					</DropdownMenuRadioGroup>
				</DropdownMenuGroup>
				<DropdownMenuSeparator />
				{canResetToCatalog(practice.catalogOrigin) && (
					<DropdownMenuItem disabled={pending} onSelect={() => onReset(practice)}>
						Reset to catalog
					</DropdownMenuItem>
				)}
				{practice.state === "STOPPED" ? (
					<DropdownMenuItem disabled={pending || hasScript} onSelect={() => onResume(practice)}>
						Resume practice
					</DropdownMenuItem>
				) : (
					<DropdownMenuItem disabled={pending} onSelect={() => onStop(practice)}>
						Stop practice
					</DropdownMenuItem>
				)}
				<DropdownMenuItem
					variant="destructive"
					disabled={pending}
					onSelect={() => onDelete(practice)}
				>
					Delete practice
				</DropdownMenuItem>
			</DropdownMenuContent>
		</DropdownMenu>
	);
}

function PracticeRowDetails({
	itemType,
	waiting,
	practice,
	title,
	inheritedFrom,
}: {
	itemType?: CatalogWorkType;
	practice: Practice;
	title: ReactNode;
	waiting?: boolean;
	inheritedFrom: string | null;
}) {
	const {
		reviewedBy: { by },
		script,
	} = currentDefinition(practice);
	return (
		<ItemContent className="min-w-0">
			<ItemTitle className="w-full min-w-0">{title}</ItemTitle>
			<ItemDescription>
				<MetaRow
					captions={[
						<WorkTypeLabel key="work" itemKind={practice.kind} events={itemType?.events} />,
						...(practice.state === "STOPPED" && script !== null
							? [<span key="script">Its script needs to become a workflow</span>]
							: []),
						...(waiting === true ? [<span key="waiting">Version waiting for review</span>] : []),
						<FeedbackModeSourceNote
							key="source"
							source={feedbackModeSourceOf(practice.feedbackMode, "PRACTICE", inheritedFrom)}
						/>,
						...(postsNothingOnTheWork(practice.feedbackMode)
							? [<span key="work-copy-off">Nothing is posted on the work</span>]
							: []),
						...(by === "HEPHAESTUS"
							? []
							: [
									<span key="reviewed-by">Reviewed by {REVIEWED_BY_LABELS[by].toLowerCase()}</span>,
								]),
					]}
					badges={
						<>
							{practice.state === "STOPPED" && <StatusBadge def={PRACTICE_STATE_DEFS.STOPPED} />}
							<FeedbackModeBadge feedbackMode={practice.feedbackMode.effective} />
							<WorkspaceCatalogOriginBadge origin={practice.catalogOrigin} kind="practice" />
						</>
					}
				/>
			</ItemDescription>
		</ItemContent>
	);
}
