import { Library, MoreHorizontal, Plus } from "lucide-react";
import { type ReactElement, useId, useState } from "react";

import { GroupVisualPicker } from "@/areas/learning/material/admin/GroupVisualPicker";
import {
	type CatalogEntryMoveActions,
	type CatalogMoveActions,
	SortableCatalogTree,
	UNASSIGNED_CATALOG_BUCKET,
} from "@/areas/learning/material/admin/SortableCatalogTree";
import { PracticeIcon } from "@/components/icons/concept-icons";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Item, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { accountName } from "@/domain/people/account-name";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { andList, nameOrder } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import type { LearningRef, ManagedEntry } from "./learning-api";
import { competenciesOf, LEARNING_STATE_DEFS, learningPlace } from "./learning-words";
import { type ListChange, MaterialCompetenciesDialog } from "./MaterialCompetenciesDialog";

export interface LearningManagePending {
	/** The order of the competencies is on its way to the server. */
	competencyOrder: boolean;
	/** The entries with a change on its way, by key. */
	keys: ReadonlySet<string>;
}

export interface LearningManagePageProps {
	state: PanelState<{
		entries: readonly ManagedEntry[];
		/** Set when the latest read failed, so `entries` are the last known ones. */
		refreshFailure?: RefreshFailure;
	}>;
	pending: LearningManagePending;
	/** What the admin typed to find a competency or a practice by its name. The route keeps it in the address. */
	nameFilter: string;
	onNameFilterChange: (nameFilter: string) => void;
	/**
	 * For a practice that the workspace took from the catalog: the names of its competencies in the
	 * catalog that the workspace does not have. The route reads them from the catalog. A practice
	 * without such a competency has no item.
	 */
	missingCompetencies: ReadonlyMap<string, readonly string[]>;
	/** A link without content to the Manage page of one competency or practice. */
	entryLink: (entry: LearningRef) => ReactElement;
	/** A link without content to the page that compares each new text of the catalog with ours. */
	releasesLink: ReactElement;
	/** A link without content to the catalog of the instance. */
	catalogLink: ReactElement;
	/** Asks for the name, then starts a draft. */
	onCreate: (kind: "COMPETENCY" | "PRACTICE") => void;
	onOrderCompetencies: (order: ListChange) => void;
	/** The order of the practices under one competency. */
	onOrderMaterial: (competency: ManagedEntry, order: ListChange) => void;
	/** Answers whether the change is saved. */
	onSetCompetencies: (material: ManagedEntry, competencies: ListChange) => Promise<boolean>;
	onSetLook: (competency: ManagedEntry, look: { icon?: string; color?: string }) => void;
	/** Runs at once. The host offers Undo. */
	onSetState: (entry: ManagedEntry, state: "ACTIVE" | "ARCHIVED") => void;
	/** Asks first: a deleted entry does not come back. */
	onDelete: (entry: ManagedEntry) => void;
}

/**
 * Learning > Manage: every competency of a workspace in its order, with the practices under each, in
 * every state. A practice stands under each of its competencies, and under Other when it has none.
 *
 * An admin sets the order by drag, keyboard or menu, chooses the competencies of a practice, and
 * archives, restores or deletes an entry. The text of an entry is edited on its own page.
 */
export function LearningManagePage({
	state,
	onCreate,
	catalogLink,
	...list
}: LearningManagePageProps) {
	const headingId = useId();
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title="Learning"
				description="Competencies in the order that members see, and the practices under each."
				actions={
					<div className="flex flex-wrap gap-2">
						<Button variant="outline" render={catalogLink}>
							<Library />
							Take from the catalog
						</Button>
						<Button variant="outline" onClick={() => onCreate("COMPETENCY")}>
							<Plus />
							New competency
						</Button>
						<Button onClick={() => onCreate("PRACTICE")}>
							<Plus />
							New practice
						</Button>
					</div>
				}
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading competencies and practices">
					<div className="space-y-2">
						{LOADING_ROWS.map((row) => (
							<Skeleton key={row} className="h-16 w-full" />
						))}
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load competencies and practices"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="We could not refresh this list" {...state.refreshFailure} />
			)}
			{state.status === "ready" &&
				(state.entries.length === 0 ? (
					<EmptyState
						icon={<PracticeIcon aria-hidden />}
						title="Nothing to learn here yet"
						headingLevel={2}
						description="Take competencies and their practices from the catalog, or write your own."
						action={<Button render={catalogLink}>Take from the catalog</Button>}
					/>
				) : (
					<ManageList entries={state.entries} removedFocusId={headingId} {...list} />
				))}
		</PageLayout>
	);
}

const LOADING_ROWS = [1, 2, 3, 4, 5];

interface CompetencyGroup {
	slug: string;
	name: string;
	position: number;
	entry: ManagedEntry;
}

/** One place of a practice: under one competency, or under Other. A practice can have several. */
interface MaterialRow {
	slug: string;
	name: string;
	groupSlug: string | null;
	position: number;
	entry: ManagedEntry;
	competency: ManagedEntry | null;
}

const isCompetency = (entry: LearningRef) => entry.kind === "COMPETENCY";
const keyOf = ({ key }: LearningRef) => key;

function ManageList({
	entries,
	pending,
	nameFilter,
	onNameFilterChange,
	missingCompetencies,
	removedFocusId,
	entryLink,
	releasesLink,
	onOrderCompetencies,
	onOrderMaterial,
	onSetCompetencies,
	onSetLook,
	onSetState,
	onDelete,
}: Omit<LearningManagePageProps, "state" | "onCreate" | "catalogLink"> & {
	entries: readonly ManagedEntry[];
	removedFocusId: string;
}) {
	// The parent keeps the practice while the dialog closes, so the dialog does not empty under the reader.
	const [choosing, setChoosing] = useState<{ key: string; open: boolean } | null>(null);
	const byKey = new Map(entries.map((entry) => [entry.key, entry]));
	const competencies = competenciesOf(entries);
	const groups: CompetencyGroup[] = competencies.map((entry, position) => ({
		slug: entry.key,
		name: entry.name,
		position,
		entry,
	}));
	const rows: MaterialRow[] = [
		...competencies.flatMap((competency) =>
			competency.material.flatMap((ref, position) => {
				const entry = byKey.get(ref.key);
				return entry === undefined
					? []
					: [
							{
								slug: `${competency.key}/${entry.key}`,
								name: entry.name,
								groupSlug: competency.key,
								position,
								entry,
								competency,
							},
						];
			}),
		),
		...entries
			.filter((entry) => !isCompetency(entry) && entry.competencies.length === 0)
			.sort((a, b) => nameOrder.compare(a.name, b.name))
			.map((entry, position) => ({
				slug: `/${entry.key}`,
				name: entry.name,
				groupSlug: null,
				position,
				entry,
				competency: null,
			})),
	];
	const rowBySlug = new Map(rows.map((row) => [row.slug, row]));
	const competencyKeys = competencies.map(keyOf);
	const offered = entries.filter((entry) => entry.releaseOffered);
	const sought = nameFilter.trim().toLocaleLowerCase();
	const found = [
		...competencies,
		...entries
			.filter((entry) => !isCompetency(entry))
			.sort((a, b) => nameOrder.compare(a.name, b.name)),
	].filter(({ name }) => name.toLocaleLowerCase().includes(sought));

	return (
		<div className="space-y-4">
			{offered.length > 0 && (
				<Alert>
					<Library aria-hidden />
					<AlertTitle>The catalog has a new text for {namesOf(offered)}</AlertTitle>
					<AlertDescription>Your text stays as it is until you decide.</AlertDescription>
					<AlertAction>
						<Button variant="outline" size="sm" render={releasesLink}>
							Compare
						</Button>
					</AlertAction>
				</Alert>
			)}
			<SearchInput
				aria-label="Filter by name"
				placeholder="Filter by name"
				value={nameFilter}
				onChange={(event) => onNameFilterChange(event.target.value)}
				className="sm:max-w-xs"
			/>
			{sought === "" ? (
				<SortableCatalogTree
					groups={groups}
					entries={rows}
					groupNoun="competency"
					unassignedLabel="Other"
					groupReorderDisabled={pending.competencyOrder}
					disabledGroupSlugs={pending.keys}
					disabledEntrySlugs={
						new Set(
							rows
								.filter(
									({ entry, competency }) =>
										pending.keys.has(entry.key) ||
										(competency !== null && pending.keys.has(competency.key)),
								)
								.map(({ slug }) => slug),
						)
					}
					blockedEntryOrderBuckets={pending.keys}
					// Other has no order of its own: it is sorted by name.
					canOrderUnassigned={false}
					// A drag sets the order under one competency. The dialog chooses the competencies, because a
					// practice can stand under several, and a drop could mean "also here" or "no longer there".
					blockedMoveDestinationSlugs={new Set([UNASSIGNED_CATALOG_BUCKET, ...competencyKeys])}
					showEntryReorderHandles
					onReorderGroups={(to) => onOrderCompetencies({ from: competencyKeys, to })}
					onPlaceEntry={(slug, _competencyKey, position) => {
						const row = rowBySlug.get(slug);
						if (row?.competency == null) {
							return;
						}
						const from = row.competency.material.map(keyOf);
						const to = from.filter((key) => key !== row.entry.key);
						to.splice(position, 0, row.entry.key);
						onOrderMaterial(row.competency, { from, to });
					}}
					renderGroupLeading={({ entry }) => (
						<GroupVisualPicker
							name={entry.name}
							icon={entry.icon}
							color={entry.color}
							savesOnChange
							onChange={(look) => onSetLook(entry, look)}
							disabled={pending.keys.has(entry.key)}
						/>
					)}
					renderGroupMeta={({ entry }) => <EntryBadges entry={entry} />}
					renderGroupActions={({ entry }, move) => (
						<EntryActions
							entry={entry}
							move={move}
							pending={pending.keys.has(entry.key)}
							removedFocusId={removedFocusId}
							editLink={entryLink(entry)}
							onSetState={onSetState}
							onDelete={onDelete}
						/>
					)}
					renderEntryContent={({ entry, competency }) => (
						<ItemContent className="min-w-0">
							<ItemTitle className="w-full min-w-0">
								<InlineLink tone="inherit" render={entryLink(entry)}>
									{entry.name}
								</InlineLink>
							</ItemTitle>
							<ItemDescription>
								<MetaRow
									captions={[
										alsoUnder(entry, competency),
										competency === null && notHere(missingCompetencies.get(entry.key) ?? []),
										draftSaved(entry),
									]}
									badges={<EntryBadges entry={entry} />}
								/>
							</ItemDescription>
						</ItemContent>
					)}
					renderEntryActions={({ entry, competency }, move) => (
						<EntryActions
							entry={entry}
							move={competency === null ? { ...move, canMoveUp: false, canMoveDown: false } : move}
							pending={pending.keys.has(entry.key)}
							removedFocusId={removedFocusId}
							editLink={entryLink(entry)}
							onChooseCompetencies={
								competencies.length === 0
									? undefined
									: () => setChoosing({ key: entry.key, open: true })
							}
							onSetState={onSetState}
							onDelete={onDelete}
						/>
					)}
					getEmptyLabel={(competencyKey) =>
						competencyKey === null ? "Every practice has a competency" : "No practices here yet"
					}
				/>
			) : (
				<FoundEntries entries={found} entryLink={entryLink} />
			)}
			<MaterialCompetenciesDialog
				material={(choosing && byKey.get(choosing.key)) ?? null}
				competencies={competencies}
				open={choosing?.open === true}
				pending={choosing !== null && pending.keys.has(choosing.key)}
				onOpenChange={(open) => setChoosing((current) => current && { ...current, open })}
				onSubmit={onSetCompetencies}
			/>
		</div>
	);
}

/** "A", "A and B", or the first three names and how many more. */
function namesOf(entries: readonly LearningRef[]) {
	const names = entries.map(({ name }) => name);
	return andList.format(
		names.length > 4 ? [...names.slice(0, 3), `${names.length - 3} more`] : names,
	);
}

function draftSaved({ draft }: ManagedEntry) {
	return (
		draft !== null && (
			<span key="draft">
				Draft saved <RelativeTime value={draft.updatedAt} />
				{draft.updatedBy !== null && ` by ${accountName(draft.updatedBy)}`}
			</span>
		)
	);
}

/**
 * The competencies and practices that the filter found, each once. A row opens the page of its entry,
 * where every action is. The order is not shown, so it cannot change here.
 */
function FoundEntries({
	entries,
	entryLink,
}: Pick<LearningManagePageProps, "entryLink"> & { entries: readonly ManagedEntry[] }) {
	return (
		<>
			<p role="status" className="text-sm text-muted-foreground">
				{entries.length === 0
					? "No competency or practice has this in its name."
					: `${entries.length} found.`}
			</p>
			{entries.length > 0 && (
				<ItemGroup role="list" variant="outline">
					{entries.map((entry) => (
						<Item key={entry.key} role="listitem" variant="row">
							<ItemContent>
								<ItemTitle>
									<InlineLink tone="inherit" render={entryLink(entry)}>
										{entry.name}
									</InlineLink>
								</ItemTitle>
								<ItemDescription>
									<MetaRow
										captions={[<span key="place">{learningPlace(entry)}</span>, draftSaved(entry)]}
										badges={<EntryBadges entry={entry} />}
									/>
								</ItemDescription>
							</ItemContent>
						</Item>
					))}
				</ItemGroup>
			)}
		</>
	);
}

/** Why a practice of the catalog stands under Other: the workspace took it without its competency. */
function notHere(competencies: readonly string[]) {
	return (
		competencies.length > 0 && (
			<span key="not-here">
				{competencies.length === 1 ? "Its competency" : "Its competencies"}{" "}
				{andList.format(competencies)} {competencies.length === 1 ? "is" : "are"} not in this
				workspace
			</span>
		)
	);
}

function alsoUnder(entry: ManagedEntry, competency: ManagedEntry | null) {
	const others = entry.competencies.filter(({ key }) => key !== competency?.key);
	return (
		others.length > 0 && (
			<span key="also">Also under {andList.format(others.map(({ name }) => name))}</span>
		)
	);
}

function EntryBadges({ entry }: { entry: ManagedEntry }) {
	return (
		<>
			{entry.state !== "ACTIVE" && (
				<StatusBadge def={definitionFor(LEARNING_STATE_DEFS, entry.state)} />
			)}
			{/* Most rows come from the catalog unchanged, so only the changed ones say it. */}
			{entry.origin === "CHANGED_HERE" && <Badge variant="outline">Changed here</Badge>}
		</>
	);
}

function EntryActions({
	entry,
	move,
	pending,
	removedFocusId,
	editLink,
	onChooseCompetencies,
	onSetState,
	onDelete,
}: {
	entry: ManagedEntry;
	move: CatalogMoveActions | CatalogEntryMoveActions;
	pending: boolean;
	removedFocusId: string;
	editLink: ReactElement;
	/** Absent for a competency, and while the workspace has no competency to choose. */
	onChooseCompetencies?: () => void;
	onSetState: LearningManagePageProps["onSetState"];
	onDelete: LearningManagePageProps["onDelete"];
}) {
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);
	return (
		<span ref={keepFocusOnPage} className="contents">
			<DropdownMenu>
				<DropdownMenuTrigger
					render={
						<Button
							ref={move.triggerRef}
							variant="ghost"
							size="icon-sm"
							aria-label={`More actions for ${entry.name}`}
						>
							<MoreHorizontal className="size-4" />
						</Button>
					}
				/>
				{/* Outside the row: `CatalogMoveActions` says why. */}
				<DropdownMenuContent align="end" container={document.body} finalFocus={move.finalFocus}>
					<DropdownMenuItem render={editLink}>Edit</DropdownMenuItem>
					{onChooseCompetencies && (
						<DropdownMenuItem disabled={pending} onSelect={onChooseCompetencies}>
							Choose competencies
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
					{(entry.state !== "DRAFT" || entry.namedBy.length === 0) && <DropdownMenuSeparator />}
					{entry.state === "ACTIVE" && (
						<DropdownMenuItem disabled={pending} onSelect={() => onSetState(entry, "ARCHIVED")}>
							Archive
						</DropdownMenuItem>
					)}
					{entry.state === "ARCHIVED" && (
						<DropdownMenuItem disabled={pending} onSelect={() => onSetState(entry, "ACTIVE")}>
							Restore
						</DropdownMenuItem>
					)}
					{/* The server refuses to delete what a criterion, a Check or a Finding names. */}
					{entry.namedBy.length === 0 && (
						<DropdownMenuItem
							variant="destructive"
							disabled={pending}
							onSelect={() => onDelete(entry)}
						>
							Delete
						</DropdownMenuItem>
					)}
				</DropdownMenuContent>
			</DropdownMenu>
		</span>
	);
}
