import { format } from "date-fns";
import { TriangleAlertIcon } from "lucide-react";
import { useState } from "react";
import { connectionScope, type SyncSource } from "@/areas/connections/lib/settings";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/ladder";
import { useScopeGlyph } from "@/integrations/registry";
import { toolSource } from "@/integrations/tools";
import { isVisibleReference } from "@/lib/item-reference";

import { cn } from "cn";
import type { SyncResourceCount, SyncResourceState } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { TipPopover } from "@/components/patterns/content/TipPopover";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { FOCUS_RING } from "@/components/ui/focus";
import { SearchInput } from "@/components/ui/input-group";
import { PopoverTitle } from "@/components/ui/popover";
import { Progress } from "@/components/ui/progress";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableFooter,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { asDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { andList, capitalise, hasText } from "@/lib/text";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";
import { SyncErrorTip } from "./SyncErrorTip";

import { freshnessTone, stateLabel, phaseLabel } from "./sync-format";

type ClassKey = SyncResourceCount["key"];

/**
 * The count columns, in reading order, and the fold from wire classes to them. A column folds more
 * than one class only for Comments, where the issue/review split is an implementation detail of the
 * mirror rather than a distinction an admin acts on — the two are the same pipeline in the same
 * repository, and the split is still spelled out in the cell's popover so a stalled half is never
 * hidden.
 */
const CLASS_COLUMNS = [
	{ key: "issues", label: "Issues", sourceKeys: ["issues"] },
	{ key: "pullRequests", label: "Code changes", sourceKeys: ["pullRequests"] },
	{ key: "reviews", label: "Reviews", sourceKeys: ["reviews"] },
	{ key: "comments", label: "Comments", sourceKeys: ["issueComments", "reviewComments"] },
	{ key: "commits", label: "Commits", sourceKeys: ["commits"] },
	{ key: "messages", label: "Messages", sourceKeys: ["messages"] },
	{ key: "documents", label: "Documents", sourceKeys: ["documents"] },
] as const satisfies readonly { key: string; label: string; sourceKeys: readonly ClassKey[] }[];

type ClassColumn = Omit<(typeof CLASS_COLUMNS)[number], "label"> & { label: string };

/** The classes an SCM repository mirrors — see {@link WorkspaceSyncResourcesTableProps.expectedClassKeys}. */
export const SCM_CLASS_KEYS: ClassKey[] = [
	"issues",
	"pullRequests",
	"reviews",
	"issueComments",
	"reviewComments",
	"commits",
];

/** The sibling volume above which a class summing to 0 reads as a silently broken pipeline, not an empty one. */
const PIPELINE_BREAK_SIBLING_MIN = 50;

function columnsFor(classKeys: Iterable<ClassKey>, entry?: SyncSource): ClassColumn[] {
	const present = new Set(classKeys);
	return CLASS_COLUMNS.filter((column) => column.sourceKeys.some((key) => present.has(key))).map(
		(column) =>
			column.key === "pullRequests" ? { ...column, label: phaseLabel(column.key, entry) } : column,
	);
}

function classKeysOf(resources: SyncResourceState[]): ClassKey[] {
	return resources.flatMap((resource) => resource.counts.map((count) => count.key));
}

/** The counts a column reports for one resource, in the column's own class order. */
function membersOf(resource: SyncResourceState, column: ClassColumn): SyncResourceCount[] {
	return column.sourceKeys.flatMap((key) => resource.counts.filter((count) => count.key === key));
}

/** A column's total mirrored rows for one resource — the sum across its source classes. */
function columnTotal(resource: SyncResourceState, column: ClassColumn): number {
	return membersOf(resource, column).reduce((sum, member) => sum + member.count, 0);
}

function absolute(date: Date): string {
	return format(date, "d MMM yyyy, HH:mm:ss");
}

function countLabel(count: SyncResourceCount, entry?: SyncSource) {
	return count.key === "pullRequests" ? phaseLabel(count.key, entry) : count.label;
}

/** The per-class watermarks a resource actually carries — for SCM, only issues and pull requests. */
function watermarksOf(
	resource: SyncResourceState,
	entry?: SyncSource,
): { label: string; date: Date }[] {
	return resource.counts.flatMap((count) => {
		const date = asDate(count.lastSyncedAt);
		return date ? [{ label: countLabel(count, entry), date }] : [];
	});
}

/** The classes present in the breakdown that carry no per-class watermark of their own. */
function untrackedLabelsOf(resource: SyncResourceState, entry?: SyncSource): string[] {
	return resource.counts
		.filter((count) => asDate(count.lastSyncedAt) == null)
		.map((count) => countLabel(count, entry).toLowerCase());
}

/**
 * Whether a resource's per-class watermarks disagree: at least one class fresh while another is stale.
 *
 * This is the one real per-class failure the counts cannot show — the resource's headline `lastSyncedAt`
 * is the newest of its watermarks, so a repository whose PRs stopped days ago still reads "minutes ago".
 * A marker in the freshness cell restores the fact the rollup hides; the popover names the laggard.
 */
function hasWatermarkDivergence(resource: SyncResourceState): boolean {
	return (
		resource.counts.some(({ freshness }) => freshness === "FRESH") &&
		resource.counts.some(({ freshness }) => freshness === "STALE" || freshness === "VERY_STALE")
	);
}

function isErrorState(resource: SyncResourceState): boolean {
	return resource.state.toUpperCase() === "ERROR" || resource.lastError != null;
}

function isBackfilling(resource: SyncResourceState): boolean {
	return resource.backfillPercent != null && resource.backfillPercent < 100;
}

/** A resource the admin should look at: it errored, or it is behind (or never made) its schedule. */
function isAttention(resource: SyncResourceState): boolean {
	const { freshness } = resource;
	return (
		isErrorState(resource) ||
		freshness === "STALE" ||
		freshness === "VERY_STALE" ||
		freshness === "NEVER"
	);
}

/**
 * The triage tier that puts the one broken repository among seventy at the top by default:
 * error → veryStale → stale → never → backfilling → fresh/unknown. A user-clicked column sort overrides.
 */
function triageRank(resource: SyncResourceState): number {
	if (isErrorState(resource)) {
		return 0;
	}
	if (resource.freshness === "VERY_STALE") {
		return 1;
	}
	if (resource.freshness === "STALE") {
		return 2;
	}
	if (resource.freshness === "NEVER") {
		return 3;
	}
	if (isBackfilling(resource)) {
		return 4;
	}
	return 5;
}

type SortKey = "name" | "lastSynced" | ClassColumn["key"];
interface SortState {
	key: SortKey;
	dir: "asc" | "desc";
}

function defaultDir(key: SortKey): "asc" | "desc" {
	// Name reads A–Z; the freshness column reads oldest-first, so a manual sort mirrors triage intent;
	// counts read largest-first, where the volume is.
	return key === "name" || key === "lastSynced" ? "asc" : "desc";
}

function compareResources(
	a: SyncResourceState,
	b: SyncResourceState,
	sortState: SortState | null,
	columns: ClassColumn[],
): number {
	if (!sortState) {
		const rankDelta = triageRank(a) - triageRank(b);
		return rankDelta === 0 ? refText(a.reference).localeCompare(refText(b.reference)) : rankDelta;
	}
	let delta: number;
	if (sortState.key === "name") {
		delta = refText(a.reference).localeCompare(refText(b.reference));
	} else if (sortState.key === "lastSynced") {
		// A never-synced resource is the oldest reading there is, so it sorts first ascending.
		const da = asDate(a.lastSyncedAt)?.getTime() ?? Number.NEGATIVE_INFINITY;
		const db = asDate(b.lastSyncedAt)?.getTime() ?? Number.NEGATIVE_INFINITY;
		delta = da - db;
	} else {
		const column = columns.find((c) => c.key === sortState.key);
		delta = column ? columnTotal(a, column) - columnTotal(b, column) : 0;
	}
	if (delta === 0) {
		delta = refText(a.reference).localeCompare(refText(b.reference));
	}
	return sortState.dir === "asc" ? delta : -delta;
}

function ResourcesTableHeader({
	columns,
	resourceNoun,
	sortState = null,
	onSort,
}: {
	columns: ClassColumn[];
	resourceNoun: string;
	sortState?: SortState | null;
	onSort?: (key: SortKey) => void;
}) {
	const sort = (key: SortKey) =>
		onSort && {
			direction: sortState?.key === key ? sortState.dir : (false as const),
			onToggle: () => onSort(key),
		};
	return (
		<TableHeader sticky>
			<TableRow variant="static">
				<TableHead scope="col" sort={sort("name")}>
					{capitalise(resourceNoun)}
				</TableHead>
				<TableHead scope="col" sort={sort("lastSynced")}>
					Last synced
				</TableHead>
				{columns.map((column) => (
					<TableHead
						key={column.key}
						scope="col"
						numeric
						sort={sort(column.key)}
						className={WIDE_ONLY}
					>
						{capitalise(column.label)}
					</TableHead>
				))}
				<TableHead className="w-0 text-right">
					<span className="sr-only">Error</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

/** A narrow table has no room for the count columns, so the first cell of a row states them. */
const WIDE_ONLY = "max-sm:hidden";

function NarrowCounts({ counts }: { counts: { label: string; count: number | undefined }[] }) {
	const known = counts.filter((entry) => entry.count !== undefined);
	if (known.length === 0) {
		return null;
	}
	return (
		<span className="mt-0.5 block max-w-[30ch] text-xs font-normal whitespace-normal text-muted-foreground tabular-nums sm:hidden">
			{known
				.map(({ label, count }) => `${formatNumber(count ?? 0)} ${label.toLowerCase()}`)
				.join(" · ")}
		</span>
	);
}

/** A Slack ID can distinguish two channels with the same name. An SCM path often repeats the label. */
function ResourceNameCell({
	resource,
	resourceNoun,
	columns,
}: {
	resource: SyncResourceState;
	resourceNoun: string;
	columns: ClassColumn[];
}) {
	const percent = resource.backfillPercent;
	const isBackfillingRow = percent != null && percent < 100;
	const completedThrough = asDate(resource.backfillCompletedThrough);
	const name = refText(resource.reference);
	const showExternalId = isVisibleReference(resource.reference) && resource.externalId !== name;

	return (
		<TableCell>
			<TipPopover
				trigger={
					<button
						type="button"
						className={cn("block min-h-6 min-w-0 cursor-pointer rounded-sm text-start", FOCUS_RING)}
					/>
				}
				content={
					<div className="space-y-1.5 tabular-nums">
						<PopoverTitle>
							<ItemReference to={resource.reference} level="short" interactive={false} />
						</PopoverTitle>
						{showExternalId && (
							<p className="font-mono text-xs wrap-anywhere text-muted-foreground">
								{resource.externalId}
							</p>
						)}
						<DescriptionList variant="compact">
							<DescriptionListRow label="State">{stateLabel(resource.state)}</DescriptionListRow>
							{resource.itemCount != null && (
								<DescriptionListRow label="Records">
									{formatNumber(resource.itemCount)}
								</DescriptionListRow>
							)}
							{resource.upstreamCount != null && (
								<DescriptionListRow label="Upstream">
									{formatNumber(resource.upstreamCount)} records
								</DescriptionListRow>
							)}
							{percent != null && (
								<DescriptionListRow label="Backfill">{formatNumber(percent)}%</DescriptionListRow>
							)}
							{completedThrough && (
								<DescriptionListRow label="Backfilled to">
									{absolute(completedThrough)}
								</DescriptionListRow>
							)}
						</DescriptionList>
						{!completedThrough && percent === undefined && (
							<p className="text-xs text-muted-foreground">
								No backfill date is available for this {resourceNoun}.
							</p>
						)}
					</div>
				}
			>
				<span className="flex items-center gap-1.5">
					<StatusDot state={resource.state} />
					<span className="max-w-[26ch] truncate font-medium">
						<ItemReference to={resource.reference} level="short" interactive={false} />
					</span>
				</span>
				{showExternalId && (
					<span className="block max-w-[26ch] truncate font-mono text-xs text-muted-foreground">
						{resource.externalId}
					</span>
				)}
			</TipPopover>
			<NarrowCounts
				counts={columns.map((column) => ({
					label: column.label,
					count: membersOf(resource, column).length > 0 ? columnTotal(resource, column) : undefined,
				}))}
			/>
			{isBackfillingRow && (
				<div className="mt-1 flex items-center gap-2">
					<Progress
						value={percent}
						className="h-1 w-24"
						aria-label={`Backfill progress for ${name}`}
					/>
					<span className="text-xs text-muted-foreground tabular-nums">
						Backfilling · {percent}%
					</span>
				</div>
			)}
		</TableCell>
	);
}

const STATUS_DOT_TONE: Record<string, string> = {
	ERROR: "bg-destructive",
	PENDING: "bg-muted-foreground",
};

/**
 * The row's status marker. Only the states that qualify the row's numbers get a mark; the word itself
 * stays available to a screen reader, which cannot see a coloured dot.
 */
function StatusDot({ state }: { state: string }) {
	const tone = STATUS_DOT_TONE[state.toUpperCase()];
	if (tone === undefined) {
		return null;
	}
	return (
		<>
			<span className={cn("size-1.5 shrink-0 rounded-full", tone)} aria-hidden />
			<span className="sr-only">{stateLabel(state)}</span>
		</>
	);
}

/**
 * The one freshness column: the resource's `lastSyncedAt`, toned by the freshness that the server gives.
 *
 * The popover carries the per-class watermarks that actually exist (issues, pull requests) and names the
 * classes that ride along with the same pass and keep none of their own — so a missing per-class time
 * never reads as "this class stopped". When the two tracked watermarks disagree, a marker warns that the
 * headline reading is newer than one of the classes behind it.
 */
function LastSyncedCell({
	entry,
	resource,
	resourceNoun,
}: {
	resource: SyncResourceState;
	resourceNoun: string;
	entry?: SyncSource;
}) {
	const lastSynced = asDate(resource.lastSyncedAt);
	const missingTime =
		resource.freshness === "NEVER"
			? `This ${resourceNoun} has not synced yet.`
			: "Last sync time unavailable.";
	const watermarks = watermarksOf(resource, entry);
	const untracked = untrackedLabelsOf(resource, entry);
	const divergent = hasWatermarkDivergence(resource);

	return (
		<TableCell>
			<TipPopover
				trigger={
					<button
						type="button"
						className={cn(
							"inline-flex min-h-6 cursor-pointer items-center gap-1 rounded-sm text-xs",
							FOCUS_RING,
						)}
					/>
				}
				content={
					<div className="space-y-1.5 tabular-nums">
						<PopoverTitle>Last synced</PopoverTitle>
						{watermarks.length === 0 ? (
							<p className="text-muted-foreground">
								{lastSynced ? absolute(lastSynced) : missingTime}
							</p>
						) : (
							<DescriptionList variant="compact">
								{watermarks.map((watermark) => (
									<DescriptionListRow key={watermark.label} label={watermark.label}>
										{absolute(watermark.date)}
									</DescriptionListRow>
								))}
							</DescriptionList>
						)}
						{untracked.length > 0 && (
							<p className="text-xs text-muted-foreground">
								No separate sync time is available for {andList.format(untracked)}.
							</p>
						)}
					</div>
				}
			>
				<RelativeTime
					value={resource.lastSyncedAt}
					tone={freshnessTone(resource.freshness)}
					tooltip={false}
					fallback={resource.freshness === "NEVER" ? "Never" : "Unknown"}
				/>
				{divergent && (
					<TriangleAlertIcon
						className="size-3.5 text-warning"
						aria-label="Some record types last synced longer ago than this"
					/>
				)}
			</TipPopover>
		</TableCell>
	);
}

/**
 * One class's count for one resource. A judgement earns colour, but a bare count does not — zero is
 * broken on some repositories and normal on others — so a zero (or an absent class) is a faint dot that
 * lets the real volumes pop rather than a tinted number. The Comments column spells its issue/review
 * split out in a popover.
 */
function ClassCountCell({
	resource,
	column,
}: {
	resource: SyncResourceState;
	column: ClassColumn;
}) {
	const members = membersOf(resource, column);
	const total = members.reduce((sum, member) => sum + member.count, 0);

	if (members.length === 0) {
		return (
			<TableCell className={cn("text-end text-muted-foreground", WIDE_ONLY)}>
				<span aria-hidden>–</span>
				<span className="sr-only">{column.label} count unavailable</span>
			</TableCell>
		);
	}
	if (total === 0) {
		return (
			<TableCell className={cn("text-end", WIDE_ONLY)}>
				<span className="text-muted-foreground/50" aria-hidden>
					·
				</span>
				<span className="sr-only">0 {column.label}</span>
			</TableCell>
		);
	}

	if (members.length > 1) {
		return (
			<TableCell className={cn("text-end", WIDE_ONLY)}>
				<Tooltip toggleable type="description">
					<TooltipTrigger
						render={
							<button
								type="button"
								className={cn("min-h-6 min-w-6 cursor-pointer rounded-sm tabular-nums", FOCUS_RING)}
							/>
						}
					>
						{formatNumber(total)}
					</TooltipTrigger>
					<TooltipContent>
						<span className="tabular-nums">
							{members
								.map((member) => `${formatNumber(member.count)} ${member.label.toLowerCase()}`)
								.join(" · ")}
						</span>
					</TooltipContent>
				</Tooltip>
			</TableCell>
		);
	}

	return (
		<TableCell numeric className={WIDE_ONLY}>
			{formatNumber(total)}
		</TableCell>
	);
}

function ResourceErrorCell({ resource }: { resource: SyncResourceState }) {
	return (
		<TableCell className="text-end">
			{hasText(resource.lastError) && (
				<SyncErrorTip
					label={`Error for ${refText(resource.reference)}`}
					message={resource.lastError}
				/>
			)}
		</TableCell>
	);
}

/**
 * The fleet ledger row: per-class sums across every resource. A class summing to 0 while a sibling has
 * real volume is the silent-broken-pipeline signal, flagged here so it reads at a glance rather than
 * only per row. Disabled for single-class integrations, which have no sibling to compare against.
 */
function TotalsFooter({
	resources,
	columns,
	resourceNoun,
	resourceNounPlural,
}: {
	resources: SyncResourceState[];
	columns: ClassColumn[];
	resourceNoun: string;
	resourceNounPlural: string;
}) {
	const sums = columns.map((column) => ({
		column,
		complete: resources.every((resource) => membersOf(resource, column).length > 0),
		sum: resources.reduce((total, resource) => total + columnTotal(resource, column), 0),
	}));
	const canWarn = columns.length > 1;

	// Solid `bg-muted` (not `bg-card`): keeps the shadcn footer's distinct muted tint so the totals read
	// as a summary rather than one more data row, while staying opaque enough that scrolling rows don't
	// bleed through the sticky footer (the `bg-muted/50` default would). `border-t-2` sets it apart.
	return (
		<TableFooter sticky>
			<TableRow variant="static">
				<TableCell className="font-medium">
					All {resourceNounPlural}
					<NarrowCounts
						counts={sums.map(({ column, sum, complete }) => ({
							label: column.label,
							count: complete ? sum : undefined,
						}))}
					/>
				</TableCell>
				<TableCell />
				{sums.map(({ column, sum, complete }) => {
					if (!complete) {
						return (
							<TableCell key={column.key} numeric className={WIDE_ONLY}>
								–
							</TableCell>
						);
					}
					const broken =
						canWarn &&
						sum === 0 &&
						sums.some(
							(other) => other.column.key !== column.key && other.sum >= PIPELINE_BREAK_SIBLING_MIN,
						);
					if (broken) {
						return (
							<TableCell key={column.key} className={cn("text-end text-warning", WIDE_ONLY)}>
								<Tooltip toggleable type="description">
									<TooltipTrigger
										render={
											<button
												type="button"
												className={cn(
													"inline-flex min-h-6 min-w-6 cursor-pointer items-center gap-1 rounded-sm",
													FOCUS_RING,
												)}
											/>
										}
									>
										<TriangleAlertIcon className="size-3.5" aria-hidden />
										<span className="tabular-nums">0</span>
									</TooltipTrigger>
									<TooltipContent>
										<span>
											No {column.label.toLowerCase()} are mirrored in any {resourceNoun}. The{" "}
											{column.label.toLowerCase()} pipeline may not be running.
										</span>
									</TooltipContent>
								</Tooltip>
							</TableCell>
						);
					}
					return (
						<TableCell key={column.key} numeric className={WIDE_ONLY}>
							{formatNumber(sum)}
						</TableCell>
					);
				})}
				<TableCell className="w-0" />
			</TableRow>
		</TableFooter>
	);
}

export interface WorkspaceSyncResourcesTableProps {
	resources: SyncResourceState[];
	state: RetainedReadState;
	/** Controls the search when the caller owns it. Other callers search locally. */
	search?: { query: string; onChange: (query: string) => void };
	entry?: SyncSource;
	/**
	 * The classes this connection mirrors, as the caller knows them. The columns are the union of this
	 * and what the data reports, so a header that promises five columns while the rows are skeletons does
	 * not resolve into a different five, and a connection whose resources have all never synced still
	 * shows its class columns rather than collapsing to nothing.
	 */
	expectedClassKeys?: ClassKey[];
}

/**
 * Compare sync times and record counts across repositories, Slack channels or Outline collections.
 * Select a name for backfill details or a timestamp for the last sync of each record type.
 * The totals flag a pipeline that has no records where other types have many.
 */
export function WorkspaceSyncResourcesTable({
	resources,
	state,
	search,
	entry,
	expectedClassKeys,
}: WorkspaceSyncResourcesTableProps) {
	const ScopeIcon = useScopeGlyph(entry?.kind);
	const { one: resourceNoun, many: resourceNounPlural } = connectionScope(entry);
	const [localQuery, setLocalQuery] = useState("");
	const query = search?.query ?? localQuery;
	const setQuery = search?.onChange ?? setLocalQuery;
	const normalizedQuery = query.trim().toLowerCase();
	const [facet, setFacet] = useState<"all" | "attention" | "fresh">("all");
	const [sortState, setSortState] = useState<SortState | null>(null);

	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title={`Couldn’t load ${resourceNoun} sync status`}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}

	if (state.status === "loading") {
		const columns = columnsFor(expectedClassKeys ?? [], entry);
		return (
			<Table aria-busy aria-label={resourceNounPlural}>
				<ResourcesTableHeader columns={columns} resourceNoun={resourceNoun} />
				<TableSkeleton
					columns={["w-40", "w-24", ...columns.map(() => ({ width: "w-12", numeric: true })), null]}
					rows={5}
				/>
			</Table>
		);
	}

	const { refreshFailure } = state;
	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert
			title={`The ${resourceNoun} sync status may be out of date`}
			{...refreshFailure}
		/>
	);

	if (resources.length === 0 && !normalizedQuery) {
		if (refreshFailure !== undefined) {
			return refreshAlert;
		}
		return (
			<EmptyState
				icon={entry && toolSource(entry.kind).mark && <ScopeIcon aria-hidden />}
				title={`No ${resourceNounPlural} synced yet`}
				description={`Synced ${resourceNounPlural} and their record counts appear here once a sync runs.`}
			/>
		);
	}

	const columns = columnsFor([...(expectedClassKeys ?? []), ...classKeysOf(resources)], entry);
	const colSpan = columns.length + 3;

	const attentionCount = resources.filter(isAttention).length;
	const isFresh = (resource: SyncResourceState) =>
		resource.freshness === "FRESH" && !isAttention(resource);
	const freshCount = resources.filter(isFresh).length;
	const totalItems = resources.reduce((sum, r) => sum + (r.itemCount ?? 0), 0);
	// An integration that withholds its counts sends none, which is not zero records.
	const reportsRecords = resources.every((r) => r.itemCount != null);

	// The facet control only mounts while there is something to attend to, but `facet` state is
	// independent: a sync that clears the last attention row unmounts the toggle without resetting
	// `facet`, which would otherwise collapse the table to "no match". Fall back to "all" whenever the
	// toggle is not shown.
	const effectiveFacet = attentionCount > 0 ? facet : "all";

	const searched = normalizedQuery
		? resources.filter(
				(r) =>
					refText(r.reference).toLowerCase().includes(normalizedQuery) ||
					(isVisibleReference(r.reference) && r.externalId.toLowerCase().includes(normalizedQuery)),
			)
		: resources;
	let faceted = searched;
	if (effectiveFacet === "attention") {
		faceted = searched.filter(isAttention);
	} else if (effectiveFacet === "fresh") {
		faceted = searched.filter(isFresh);
	}
	const visible = [...faceted].sort((a, b) => compareResources(a, b, sortState, columns));

	// After a failed refresh, the rows are the last ones read, so a miss says so.
	let missMessage = `No ${resourceNounPlural} match the current filter.`;
	if (refreshFailure !== undefined) {
		missMessage = `None of the ${resourceNounPlural} last read match.`;
	} else if (normalizedQuery && searched.length === 0) {
		missMessage = `No ${resourceNounPlural} match “${query.trim()}”.`;
	}

	const clearFilters = () => {
		setQuery("");
		setFacet("all");
	};

	const onSort = (key: SortKey) => {
		setSortState((prev) => {
			if (!prev || prev.key !== key) {
				return { key, dir: defaultDir(key) };
			}
			if (prev.dir === defaultDir(key)) {
				return { key, dir: prev.dir === "asc" ? "desc" : "asc" };
			}
			return null;
		});
	};

	return (
		<div className="space-y-3">
			{refreshAlert}
			<div className="flex flex-wrap items-center gap-3">
				<SearchInput
					className="max-w-xs min-w-56 flex-1"
					value={query}
					onChange={(event) => setQuery(event.target.value)}
					placeholder={`Search ${resourceNounPlural}…`}
					aria-label={`Search ${resourceNounPlural}`}
				/>

				{attentionCount > 0 && (
					<SegmentedControl
						value={facet}
						onValueChange={(value) => {
							setFacet(value === "attention" || value === "fresh" ? value : "all");
						}}
						aria-label={`Filter ${resourceNounPlural} by status`}
					>
						<SegmentedControlItem value="all">All</SegmentedControlItem>
						<SegmentedControlItem value="attention">
							Needs attention ({attentionCount})
						</SegmentedControlItem>
						<SegmentedControlItem value="fresh">Fresh ({freshCount})</SegmentedControlItem>
					</SegmentedControl>
				)}

				{/* Also the filter's live region: it already carries the `n of N` fact while filtering, so it
				    announces the result to assistive tech without a second, duplicated node to keep in sync. */}
				<p
					role="status"
					aria-live="polite"
					className="ml-auto text-sm text-muted-foreground tabular-nums"
				>
					{normalizedQuery ? (
						<>
							{visible.length} of {resources.length}{" "}
							{resources.length === 1 ? resourceNoun : resourceNounPlural}
						</>
					) : (
						<>
							{resources.length} {resources.length === 1 ? resourceNoun : resourceNounPlural}
							{reportsRecords &&
								` · ${formatNumber(totalItems)} ${totalItems === 1 ? "record" : "records"}`}
						</>
					)}
				</p>
			</div>

			{/* The cap and vertical scroll go on the table's own scroll container (see Table's
			    containerClassName), so the sticky header and totals footer clip and stick against it. */}
			<ItemScope items={resources.map((resource) => resource.reference)}>
				<Table
					bordered
					aria-label={resourceNounPlural}
					containerClassName="max-h-[70vh] overflow-y-auto"
				>
					<ResourcesTableHeader
						columns={columns}
						resourceNoun={resourceNoun}
						sortState={sortState}
						onSort={onSort}
					/>
					<TableBody>
						{visible.length === 0 ? (
							<TableRow variant="static">
								<TableCell colSpan={colSpan} className="h-24 text-center text-muted-foreground">
									{missMessage}{" "}
									<Button variant="ghost" size="sm" onClick={clearFilters}>
										Clear filters
									</Button>
								</TableCell>
							</TableRow>
						) : (
							visible.map((resource) => (
								<TableRow key={resource.id}>
									<ResourceNameCell
										resource={resource}
										resourceNoun={resourceNoun}
										columns={columns}
									/>
									<LastSyncedCell entry={entry} resource={resource} resourceNoun={resourceNoun} />
									{columns.map((column) => (
										<ClassCountCell key={column.key} resource={resource} column={column} />
									))}
									<ResourceErrorCell resource={resource} />
								</TableRow>
							))
						)}
					</TableBody>
					{resources.length > 1 && (
						<TotalsFooter
							resources={resources}
							columns={columns}
							resourceNoun={resourceNoun}
							resourceNounPlural={resourceNounPlural}
						/>
					)}
				</Table>
			</ItemScope>
		</div>
	);
}
