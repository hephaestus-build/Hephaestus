import {
	createColumnHelper,
	functionalUpdate,
	type Row,
	type SortingState,
	useTable,
} from "@tanstack/react-table";
// oxlint-disable-next-line no-restricted-imports -- TanStack Table keys its column and row models on the identity of `columns`, `data` and controlled state, which the compiler memoises as an optimisation rather than a promise.
import { type ReactElement, useMemo, useState } from "react";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";

import { cn } from "cn";
import type { ActivityPeople } from "@/api/types.gen";
import {
	type DataTableFeatures,
	dataTableFeatures,
} from "@/components/patterns/results/data-table";
import { DataTableHeader, DataTableCells } from "@/components/patterns/results/DataTableHeader";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Table, TableBody, TableRow } from "@/components/ui/table";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { nameOrder } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { ItemReference, ItemScope, useRefScope } from "@/integrations/items/ItemReference";
import { describeText, refText, refKey } from "@/integrations/items/ladder";
import { NoneMark } from "./ActionChip";
import { ambiguousKeys, repositoryNoun } from "./activity-options";
import { activityPersonName, type PeopleRow, type PeopleRows } from "./activity-people-rows";
import { type PeopleSort, PEOPLE_SORTS } from "./activity-search";
import { ActivityCountCell, ActivityCountHeader, type CountedCategory } from "./ActivityCountCell";
import { ActivityEmpty } from "./ActivityEmpty";
import { ActivitySparkline } from "./ActivitySparkline";
import { PeopleSkeletonRows } from "./PeopleSkeletonRows";
import { PersonLastWork } from "./PersonLastWork";

/**
 * The people once they are in, whether they are the previous period's while another loads, and why
 * reading them again failed while they stay.
 */
export type PeopleTableState = PanelState<{
	people: PeopleRows;
	stale: boolean;
	refreshFailure?: RefreshFailure;
}>;

/** Workspace activity's people, with the automation and coverage the table leaves to its page. */
export type ActivityPeopleState = PanelState<{
	people: ActivityPeople;
	stale: boolean;
	refreshFailure?: RefreshFailure;
}>;

export interface PeopleOrder {
	sort: PeopleSort;
	desc: boolean;
}

export interface ActivityPeopleTableProps {
	state: PeopleTableState;
	/**
	 * Members see each person's last work first, and weeks in the person's level. The public page
	 * names no work in its list, and shows the weeks there.
	 */
	audience: "members" | "public";
	order: PeopleOrder;
	onOrderChange: (order: PeopleOrder) => void;
	/** The repositories the table counts, by full path; none is every repository. */
	repo: readonly string[];
	/**
	 * Where a person's name leads, as the element the name renders through: a level over the page, or
	 * the person's page at the provider.
	 */
	personLink: (person: PeopleRow["person"]) => ReactElement;
	/** The page's heading, which takes focus when a person's row leaves the table while its link has it. */
	removedFocusId: string;
	/** A sync is running, so an empty table may not stay empty. Public readers do not get this fact. */
	syncing?: boolean;
}

/** A step of rows to render at a time: enough to scroll through, few enough to render at once. */
const ROWS_STEP = 50;

/** "Zoë" and "ZOE" find "zoe": the search folds case and accents, as a name typed from memory does. */
const fold = (text: string): string =>
	text
		.normalize("NFD")
		.replaceAll(/\p{Mn}/gu, "")
		.toLowerCase();

/** A person, with all that `PersonCell` shows: that cell is one function and reads only its row. */
interface TableRowData extends PeopleRow {
	name: string;
	searchable: string;
	link?: ActivityPeopleTableProps["personLink"];
	removedFocusId: string;
	/** Their first contribution to the workspace is in the range. */
	first: boolean;
}

const columnHelper = createColumnHelper<DataTableFeatures, TableRowData>();

/** The count that each category column shows first and sorts by. */
const CATEGORY_COUNTS = {
	"pull-requests": (row) => row.counts.pullRequestsOpened,
	reviews: (row) => row.counts.pullRequestsReviewed,
	issues: (row) => row.counts.issuesOpened,
} as const satisfies Record<CountedCategory, (row: PeopleRow) => number>;

/**
 * Everyone who contributed in the scope, one row per person, sorted in the browser by any column.
 * People with equal values stay in name order, and no row has a position number. The rows render a
 * step at a time as the end scrolls into view.
 */
export function ActivityPeopleTable({
	state,
	audience,
	order,
	onOrderChange,
	repo,
	personLink,
	removedFocusId,
	syncing = false,
}: ActivityPeopleTableProps) {
	const [search, setSearch] = useState("");
	const [shown, setShown] = useState(ROWS_STEP);
	const people = state.status === "ready" ? state.people.people : undefined;
	const from = state.status === "ready" ? state.people.from : undefined;
	const to = state.status === "ready" ? state.people.to : undefined;
	const automation = state.status === "ready" ? state.people.automation : undefined;
	const firstContributorIds =
		state.status === "ready" ? state.people.highlights.firstContributors : undefined;
	const unnamedNotCounted = state.status === "ready" && state.people.unnamedNotCounted === true;

	// The table's `data`, in name order: the sorted row model keeps the data's order on a tie, so
	// people with the same count stay in name order in either direction.
	const data = useMemo(() => {
		const firstContributors = new Set(firstContributorIds);
		const repeated = ambiguousKeys(
			[...(people ?? []), ...(automation ?? [])].map(({ person }) => person.login),
		);
		return (people ?? [])
			.map((row): TableRowData => ({
				...row,
				name: activityPersonName(row.person),
				searchable: fold(refText(row.person.reference, "placed")),
				link:
					repeated.has(row.person.login) || !isAvailableReference(row.person.reference)
						? undefined
						: personLink,
				removedFocusId,
				first:
					firstContributors.has(row.person.id) &&
					(typeof row.person.id === "number" || !repeated.has(row.person.login)),
			}))
			.sort((a, b) => nameOrder.compare(a.name, b.name));
	}, [people, automation, firstContributorIds, personLink, removedFocusId]);
	const sorting = useMemo<SortingState>(
		() => [{ id: order.sort, desc: order.desc }],
		[order.sort, order.desc],
	);
	const columns = useMemo(() => {
		const countColumn = (category: CountedCategory) =>
			columnHelper.accessor(CATEGORY_COUNTS[category], {
				id: category,
				header: () => <ActivityCountHeader category={category} />,
				meta: { numeric: true },
				cell: ({ row }) => <ActivityCountCell category={category} counts={row.original.counts} />,
			});
		const person = columnHelper.accessor((row) => row.name, {
			id: "name" satisfies PeopleSort,
			header: "Person",
			sortDescFirst: false,
			sortFn: (a, b) => nameOrder.compare(a.original.name, b.original.name),
			meta: {
				// The person stays in place while the figures scroll, above the `z-10` chips and lines. The
				// edge marks where the figures pass under.
				className: "sticky left-0 z-20 border-r bg-card",
			},
			cell: PersonCell,
		});
		const contributions = columnHelper.accessor((row) => row.counts.contributions, {
			id: "contributions" satisfies PeopleSort,
			header: () => (
				<>
					<span className="sm:hidden">
						Total<span className="sr-only"> contributions</span>
					</span>
					<span className="hidden sm:inline">Contributions</span>
				</>
			),
			meta: { numeric: true },
			cell: ({ getValue }) => <Figure count={getValue()} strong={audience === "public"} />,
		});
		const categories = [
			countColumn("pull-requests"),
			countColumn("reviews"),
			countColumn("issues"),
		];
		if (audience === "members") {
			return columnHelper.columns([
				person,
				columnHelper.accessor((row) => row.lastWork?.occurredAt.getTime(), {
					id: "last-work" satisfies PeopleSort,
					header: "Last work",
					// No last work is not the oldest work, so it stays at the end in both directions.
					sortUndefined: "last",
					sortDescFirst: true,
					cell: ({ row }) =>
						row.original.lastWork ? (
							<PersonLastWork lastWork={row.original.lastWork} />
						) : (
							<NoneMark />
						),
				}),
				...categories,
				contributions,
			]);
		}
		return columnHelper.columns([
			person,
			contributions,
			...categories,
			columnHelper.accessor((row) => row.counts.activeWeeks, {
				id: "active-weeks" satisfies PeopleSort,
				header: () => (
					<>
						<span aria-hidden>Weeks</span>
						<span className="sr-only">Active weeks</span>
					</>
				),
				meta: { numeric: true },
				cell: ({ getValue }) => <Figure count={getValue()} />,
			}),
			columnHelper.display({
				id: "trend",
				header: () => (
					<>
						<span aria-hidden>Trend</span>
						<span className="sr-only">Weekly trend</span>
					</>
				),
				meta: { className: "w-px pr-3" },
				cell: ({ row }) =>
					from && to && <ActivitySparkline weeks={row.original.weeks} span={{ from, to }} />,
			}),
		]);
	}, [audience, from, to]);

	const table = useTable({
		features: dataTableFeatures,
		data,
		columns,
		// By person, not by index: a person who leaves the list must not hand their link, and the
		// focus on it, to the next person.
		getRowId: ({ person }, index) => {
			if (typeof person.id === "number") {
				return String(person.id);
			}
			return isVisibleReference(person.reference)
				? refKey(person.reference)
				: `unavailable-${index}`;
		},
		enableSortingRemoval: false,
		onSortingChange: (updater) => {
			const [next] = functionalUpdate(updater, sorting);
			const sort = PEOPLE_SORTS.find((candidate) => candidate === next?.id);
			if (next && sort) {
				onOrderChange({ sort, desc: next.desc });
			}
		},
		onGlobalFilterChange: (updater) => {
			const next: unknown = functionalUpdate(updater, search);
			setSearch(typeof next === "string" ? next : "");
		},
		globalFilterFn: (row: Row<DataTableFeatures, TableRowData>, _columnId, filterValue) => {
			const needle: unknown = filterValue;

			return typeof needle === "string" && row.original.searchable.includes(fold(needle.trim()));
		},
		state: {
			sorting,
			globalFilter: search,
			pagination: { pageIndex: 0, pageSize: shown },
		},
	});

	const toolbar = (
		<SearchInput
			className="w-full sm:w-64"
			placeholder="Search people"
			aria-label="Search people"
			value={search}
			onChange={(event) => table.setGlobalFilter(event.target.value)}
		/>
	);
	const stale = state.status === "ready" && state.stale;
	const found = table.getFilteredRowModel().rows.length;
	const columnCount = table.getVisibleLeafColumns().length;
	const empty = state.status === "ready" && data.length === 0;

	// The toolbar and the count stay mounted through every state, so the count's live region exists
	// before its first words.
	return (
		<div className="space-y-3">
			<div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between sm:gap-4">
				{toolbar}
				<p role="status" className="text-sm text-muted-foreground tabular-nums">
					{state.status === "ready" && !empty && peopleCount(found, data.length, search)}
				</p>
			</div>
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load people"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{/* The people already read stay, but a reader must know they may be out of date. */}
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert
					error={state.refreshFailure.error}
					title="We could not refresh people"
					pending={state.refreshFailure.pending}
					onRetry={state.refreshFailure.onRetry}
				/>
			)}
			{empty && (
				<div aria-busy={stale || undefined} data-stale={stale}>
					<ActivityEmpty
						peopleTitle={emptyTitle(
							repo.length > 0,
							unnamedNotCounted,
							repositoryNoun(state.people.repositories ?? []).many,
						)}
						syncing={syncing}
					/>
				</div>
			)}
			{state.status !== "error" && !empty && (
				<>
					<ItemScope
						items={[
							...(automation ?? []).map(({ person }) => person.reference),
							...data.flatMap(({ person, lastWork }) =>
								lastWork?.work ? [person.reference, lastWork.work.reference] : [person.reference],
							),
						]}
					>
						<Table
							bordered
							aria-label="People"
							aria-busy={state.status === "loading" || stale || undefined}
							className="sm:min-w-200"
							data-stale={stale}
							// Reserve the pinned person column in the browser's logical scroll region.
							containerClassName="scroll-ps-41 sm:scroll-ps-63"
							// Native focus skips a button already inside the scrollport, even when a pinned cell covers it.
							onFocusCapture={(event) => {
								const { target } = event;
								if (!(target instanceof HTMLButtonElement)) {
									return;
								}
								const head = target.closest("th");
								if (head === null || getComputedStyle(head).position === "sticky") {
									return;
								}
								target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" });
							}}
						>
							<DataTableHeader table={table} />
							<TableBody>
								{state.status === "loading" && <PeopleSkeletonRows colSpan={columnCount} />}
								{table.getRowModel().rows.map((row) => (
									<TableRow key={row.id} className="relative">
										<DataTableCells cells={row.getVisibleCells()} />
									</TableRow>
								))}
							</TableBody>
						</Table>
					</ItemScope>
					{/* Keep the empty state outside the table's horizontal scroll. */}
					{state.status === "ready" && found === 0 && (
						<EmptyState
							variant="plain"
							title="No one matches your search"
							description="Try a different name."
						/>
					)}
					<LoadMore
						hasMore={table.getCanNextPage()}
						onLoadMore={() => setShown((count) => count + ROWS_STEP)}
						items="more people"
					/>
				</>
			)}
		</div>
	);
}

/**
 * The name is the row's link and its keyboard stop, stretched over its pinned cell so the identity is
 * the pointer target. A person whose first contribution to the workspace is in the range is new here.
 *
 * The column names this function as its cell, not an inline one. `FlexRender` renders the cell function
 * as a component, so a new function mounts every name again, and a focused link leaves. An inline cell
 * that reads the first contributors is a new function when they change, as when a new person is hidden.
 */
function PersonCell({ row }: { row: Row<DataTableFeatures, TableRowData> }) {
	const { person, link, removedFocusId, first } = row.original;
	const linkRef = useFocusOnLeave(removedFocusId);
	const scope = useRefScope();
	return (
		<div className="w-36 font-medium wrap-anywhere whitespace-normal sm:w-56">
			{link ? (
				<InlineLink
					ref={linkRef}
					render={link(person)}
					aria-label={describeText(person.reference, "named", undefined, scope)}
					className="block after:absolute after:inset-0"
				>
					<ItemReference to={person.reference} level="named" interactive={false} />
				</InlineLink>
			) : (
				<ItemReference to={person.reference} level="named" />
			)}
			{first && <NewBadge />}
		</div>
	);
}

const FIRST_CONTRIBUTION = "First contribution in this range";

/** Quiet, beside the name: someone to welcome, not a status. */
function NewBadge() {
	return (
		<Tooltip>
			<TooltipTrigger
				render={<Badge variant="muted" role="img" aria-label={FIRST_CONTRIBUTION} />}
				className="relative z-10 shrink-0"
			>
				<span aria-hidden>New</span>
			</TooltipTrigger>
			<TooltipContent>{FIRST_CONTRIBUTION}</TooltipContent>
		</Tooltip>
	);
}

/** One figure in a number column, or a dash for none: "17", "—". */
function Figure({ count, strong = false }: { count: number; strong?: boolean }) {
	if (count === 0) {
		return <NoneMark />;
	}
	return <span className={cn(strong && "font-semibold")}>{formatNumber(count)}</span>;
}

/**
 * What the list says when it has no row: where it may leave contributors out uncounted, it does not
 * say there was no activity.
 */
function emptyTitle(filtered: boolean, unnamedNotCounted: boolean, repositories: string): string {
	if (unnamedNotCounted) {
		return filtered
			? `No one named in these ${repositories} in this range`
			: "No one named in this range";
	}
	return filtered
		? `No activity in these ${repositories} in this range`
		: "No activity in this range";
}

/** "12 people", or what a search leaves of them: "3 of 12 people". */
function peopleCount(found: number, total: number, search: string): string {
	if (search.trim() !== "") {
		return `${found} of ${total} people`;
	}
	return `${total} ${total === 1 ? "person" : "people"}`;
}
