import { ScanSearchIcon, TriangleAlertIcon } from "lucide-react";
import { useState } from "react";

import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import type { ReviewPracticeCounts } from "@/api/types.gen";
import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { OPEN_ROW_BAR, PracticeTableRow } from "@/components/patterns/results/RecordRow";
import {
	RecordTable,
	type RecordTableColumn,
	RecordTableSkeleton,
} from "@/components/patterns/results/RecordTable";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { Badge } from "@/components/ui/badge";
import { TableCell, TableRow } from "@/components/ui/table";
import {
	exactCount,
	REVIEW_FIGURE_WITHHELD,
	shownFigure,
	type ShownSum,
	sumText,
} from "@/lib/small-counts";
import { CHECK_COUNT_DEFS } from "@/modules/reviews/runs/check-count-defs";

import { PRACTICE_MARKER_THRESHOLDS } from "@/domain/reviews/review-attention-thresholds";
import type { CurrentPractice } from "@/modules/reviews/history/practice-facet";
import {
	needsALookFirst,
	PRACTICE_MARKER_DEFS,
	practiceMarker,
} from "@/modules/reviews/history/review-attention";
import { checkSlots, slotsTotal } from "@/modules/reviews/history/review-outcomes";
import { ReviewSortSelect, type ReviewSortItem } from "@/modules/reviews/history/ReviewSortSelect";
import { OVERVIEW_TYPE } from "@/modules/reviews/history/shared/overview-type-scale";
import type { OverviewRegionState } from "@/modules/reviews/history/shared/review-states";
import { isArchived, ShowArchivedSwitch } from "@/modules/reviews/history/ShowArchivedSwitch";
import {
	feedbackComposed,
	type PracticeTotals,
	practiceTotals,
	practiceTotalsNotes,
} from "./practice-totals";

export interface PracticeCountsTableProps {
	workspaceSlug: string;
	state: OverviewRegionState;
	/**
	 * The workspace's practices, to tell which are archived; absent while they load, when
	 * none is hidden.
	 */
	practices: readonly CurrentPractice[] | undefined;
	/**
	 * The switch for archived practices and the order, held by the route so they live in the URL; the
	 * table keeps them itself when absent.
	 */
	filter?: PracticeCountsFilter;
}

export interface PracticeCountsFilter {
	showArchived: boolean;
	/** The ordering; absent, the default, "Needs attention first". */
	sort?: PracticeSort;
	onChange: (patch: Partial<Pick<PracticeCountsFilter, "showArchived" | "sort">>) => void;
}

const SKELETON_ROWS = 4;

/** The heads, each one line: the outcome's own word, and the long meaning in the head's (i). */
const NOT_MET = CHECK_COUNT_DEFS.notMet.label;
const DOES_NOT_APPLY = CHECK_COUNT_DEFS.doesNotApply.label;
const COULD_NOT_DETERMINE = CHECK_COUNT_DEFS.couldNotDetermine.label;
const DISPUTED = "Disputed";
const DELIVERED = "Feedback delivered";

/**
 * A count column: centred, head and figures alike, so each head stands right over its figures.
 * Every head may take two lines, so the six columns stay narrow and the table fits one page; its
 * (i) sits beside the words. A figure never wraps, so every row keeps one height. Stacked on a
 * narrow screen, the figures stay at the start of their line.
 */
const COUNT_COLUMN = "w-32 whitespace-normal text-center";
const COUNT_CELL = "text-start @2xl:text-center";

const { minimumResults, neverAppliesShare, oftenUndecidedShare } = PRACTICE_MARKER_THRESHOLDS;

/** How each column's count is reached, for its (i). */
const COLUMN_INFO = {
	checks:
		"Every check about this practice in the range from operational reviews: met, partly met, not met, answered, does not apply and could not determine.",
	notMet: "The checks of this practice whose outcome was not met, out of all its checks.",
	doesNotApply: `The checks where the practice did not apply to the work, out of all its checks. From ${minimumResults} checks, a practice where ${Math.round(neverAppliesShare * 100)}% or more do not apply is marked "${PRACTICE_MARKER_DEFS.NEVER_APPLIES.label}".`,
	couldNotDetermine: `The checks where the review could not decide, out of all its checks. From ${minimumResults} checks, a practice where ${Math.round(oftenUndecidedShare * 100)}% or more could not be determined is marked "${PRACTICE_MARKER_DEFS.OFTEN_UNDECIDED.label}".`,
	disputed:
		"The checks with a dispute that nobody has decided yet, out of all its checks. Each also counts under its own answer. A check without a dispute is not confirmed correct.",
	feedbackDelivered:
		"The feedback about this practice that reached the developer, out of all the feedback composed about it in the range: delivered, waiting, withheld, rejected or failed. A piece replaced by a newer one is not counted.",
} as const;

export type PracticeSort = "ATTENTION" | "BUSIEST";

/** The orderings the table offers, the default first. */
export const PRACTICE_SORTS: readonly [ReviewSortItem<PracticeSort>, ReviewSortItem<PracticeSort>] =
	[
		{ value: "ATTENTION", label: "Needs attention first" },
		{ value: "BUSIEST", label: "Busiest first" },
	];

const TABLE_LABELS: Record<PracticeSort, string> = {
	ATTENTION: "Practices by priority",
	BUSIEST: "Practices, busiest first",
};

/**
 * A practice's row has no time to stand beside, so on a narrow screen its name heads the row and each
 * count, named by its column, takes a line of its own across the row.
 */
const STACKED_FULL_WIDTH =
	"@max-2xl:[&>td]:col-span-2! @max-2xl:[&>td]:col-start-1! @max-2xl:[&>td]:row-span-1!";

export function PracticeCountsTable({
	workspaceSlug,
	state,
	practices,
	filter,
}: PracticeCountsTableProps) {
	const [ownShowArchived, setOwnShowArchived] = useState(false);
	const [ownSort, setOwnSort] = useState<PracticeSort>("ATTENTION");
	const sort = filter ? (filter.sort ?? "ATTENTION") : ownSort;
	const tableLabel = TABLE_LABELS[sort];
	const showArchived = filter?.showArchived ?? ownShowArchived;
	const setShowArchived = (next: boolean) =>
		filter ? filter.onChange({ showArchived: next }) : setOwnShowArchived(next);
	const setSort = (next: PracticeSort) =>
		filter ? filter.onChange({ sort: next }) : setOwnSort(next);
	// Another range's empty answer, standing in while this one loads, says nothing about this one:
	// the rows wait in their shape instead of claiming the range is empty.
	const recorded =
		state.status === "ready" && !(state.stale && state.overview.practices.length === 0)
			? state.overview.practices
			: undefined;
	const archived = (recorded ?? []).filter((counts) =>
		isArchived(counts.practiceSlug, practices),
	).length;
	const filtered = recorded?.filter(
		(counts) => showArchived || !isArchived(counts.practiceSlug, practices),
	);
	const shown = filtered && sort === "ATTENTION" ? needsALookFirst(filtered) : filtered;
	// The tiles' own figures under the rows, and a line wherever the rows add up to something else.
	const totals =
		state.status === "ready" && shown ? practiceTotals(state.overview, shown) : undefined;
	const notes = totals ? practiceTotalsNotes(totals) : [];
	const columns: readonly RecordTableColumn[] = [
		{ label: "Practice" },
		// Six columns of counts, each head at most two lines; the practice's name takes the rest.
		{
			label: "Checks",
			className: COUNT_COLUMN,
			info: <ColumnInfo label="Checks">{COLUMN_INFO.checks}</ColumnInfo>,
		},
		{
			label: NOT_MET,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={NOT_MET}>{COLUMN_INFO.notMet}</ColumnInfo>,
		},
		{
			label: DOES_NOT_APPLY,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={DOES_NOT_APPLY}>{COLUMN_INFO.doesNotApply}</ColumnInfo>,
		},
		{
			label: COULD_NOT_DETERMINE,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={COULD_NOT_DETERMINE}>{COLUMN_INFO.couldNotDetermine}</ColumnInfo>,
		},
		{
			label: DISPUTED,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={DISPUTED}>{COLUMN_INFO.disputed}</ColumnInfo>,
		},
		{
			label: DELIVERED,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={DELIVERED}>{COLUMN_INFO.feedbackDelivered}</ColumnInfo>,
		},
		{ label: "Open", srOnly: true, className: "w-32" },
	];
	if (recorded?.length === 0) {
		return (
			<EmptyState
				icon={<ScanSearchIcon />}
				title="No practice figures in this range"
				description="Practices appear here once an operational review records a check about them. Personal reviews are not counted."
			/>
		);
	}
	return (
		<div className="space-y-3">
			<div role="group" aria-label="Practice filters" className="flex flex-wrap items-center gap-2">
				<ShowArchivedSwitch
					checked={showArchived}
					onCheckedChange={setShowArchived}
					hidden={archived}
				/>
				<div className="ml-auto">
					<ReviewSortSelect
						items={PRACTICE_SORTS}
						value={sort}
						onChange={(next) => setSort(next ?? "ATTENTION")}
					/>
				</div>
			</div>
			{shown ? (
				<RecordTable
					aria-label={tableLabel}
					columns={columns}
					rows={shown}
					rowKey={(counts) => counts.practiceSlug}
					renderRow={(counts) => (
						<PracticeCountsRow workspaceSlug={workspaceSlug} counts={counts} />
					)}
					empty={
						<span className="text-muted-foreground">
							No practice in this range matches these filters.
						</span>
					}
					totals={totals && <TotalsRow totals={totals} />}
					footer={
						<>
							{notes.length > 0 && <TotalsNotes notes={notes} />}
							<StackedColumnInfo />
						</>
					}
					stale={state.status === "ready" && state.stale}
				/>
			) : (
				<RecordTableSkeleton aria-label={tableLabel} columns={columns} rows={SKELETON_ROWS} />
			)}
		</div>
	);
}

/** A count, muted when there is none of it; with `of`, out of that whole: "19 of 89". */
function Count({ value, of }: { value: ShownSum; of?: ShownSum }) {
	if (value.missing > 0) {
		return <span className={cn("whitespace-normal", OVERVIEW_TYPE.meta)}>{sumText(value)}</span>;
	}
	const whole = of === undefined ? undefined : exactCount(of);
	return (
		<span className={cn(value.count === 0 && "text-muted-foreground")}>
			{value.count}
			{whole !== undefined && whole > 0 && (
				<span className="text-muted-foreground"> of {whole}</span>
			)}
		</span>
	);
}

/** The cells of columns that the server withholds together: one cell that says so once. */
function WithheldCells({ columns }: { columns: number }) {
	return (
		<TableCell colSpan={columns} data-label="Counts" className={cn(COUNT_CELL, OVERVIEW_TYPE.meta)}>
			{REVIEW_FIGURE_WITHHELD}
		</TableCell>
	);
}

/** How many columns count checks, before the one that counts feedback. */
const RESULT_COLUMNS = 5;

type CountCell = [label: string, value: ShownSum, of?: ShownSum];

/** The six counts of a row or of the totals, in the order of the columns. */
function CountCells({
	checks,
	feedback,
	className,
}: Pick<PracticeTotals, "checks" | "feedback"> & { className?: string }) {
	if (checks === null && feedback === null) {
		return <WithheldCells columns={RESULT_COLUMNS + 1} />;
	}
	const cells: CountCell[] = [];
	if (checks !== null) {
		cells.push(
			["Checks", checks.total],
			[NOT_MET, checks.notMet, checks.total],
			[DOES_NOT_APPLY, checks.doesNotApply, checks.total],
			[COULD_NOT_DETERMINE, checks.couldNotDetermine, checks.total],
			[DISPUTED, checks.disputed, checks.total],
		);
	}
	if (feedback !== null) {
		cells.push([DELIVERED, feedback.delivered, feedback.composed]);
	}
	const drawn = cells.map(([label, value, of]) => (
		<TableCell key={label} numeric data-label={label} className={cn(COUNT_CELL, className)}>
			<Count value={value} of={of} />
		</TableCell>
	));
	return (
		<>
			{checks === null && <WithheldCells columns={RESULT_COLUMNS} />}
			{drawn}
			{feedback === null && <WithheldCells columns={1} />}
		</>
	);
}

/**
 * The last row: every practice of the range, filtered or not, in the figures the tiles above show,
 * so the table and the tiles say the same.
 */
function TotalsRow({ totals }: { totals: PracticeTotals }) {
	return (
		<TableRow variant="static" className={STACKED_FULL_WIDTH}>
			<TableCell className="font-semibold">All practices</TableCell>
			<CountCells checks={totals.checks} feedback={totals.feedback} className="font-semibold" />
			<TableCell />
		</TableRow>
	);
}

/** Why the rows add up to something other than the totals, under the table. */
function TotalsNotes({ notes }: { notes: readonly string[] }) {
	return (
		<div className={cn("space-y-1 border-t px-3 py-2", OVERVIEW_TYPE.note)}>
			{notes.map((note) => (
				<p key={note}>{note}</p>
			))}
		</div>
	);
}

/**
 * Every column's (i) in one, for the stacked layout: there the heads are hidden, so their (i)
 * cannot be reached, and the thresholds behind a marker are only said there.
 */
function StackedColumnInfo() {
	const label = "How the counts are reached";
	return (
		<div
			className={cn("flex items-center gap-1 border-t px-3 py-2 @2xl:hidden", OVERVIEW_TYPE.note)}
		>
			{label}
			<InfoTip label={label}>
				<InfoLines
					lines={[
						{ term: "Checks", text: COLUMN_INFO.checks },
						{ term: NOT_MET, text: COLUMN_INFO.notMet },
						{ term: DOES_NOT_APPLY, text: COLUMN_INFO.doesNotApply },
						{ term: COULD_NOT_DETERMINE, text: COLUMN_INFO.couldNotDetermine },
						{ term: DISPUTED, text: COLUMN_INFO.disputed },
						{ term: DELIVERED, text: COLUMN_INFO.feedbackDelivered },
					]}
				/>
			</InfoTip>
		</div>
	);
}

/** A column head's (i): how its count is reached, opened by hover, a press or a tap. */
function ColumnInfo({ label, children }: { label: string; children: string }) {
	return (
		<InfoTip label={`How ${label} is counted`} className="font-normal">
			<p>{children}</p>
		</InfoTip>
	);
}

/**
 * The one marker a practice earns, beside its name on the same line, its reason with the numbers
 * read out and on hover.
 */
function Marker({ counts }: { counts: ReviewPracticeCounts }) {
	const found = practiceMarker(counts.checks);
	if (found === undefined) {
		return null;
	}
	const def = PRACTICE_MARKER_DEFS[found.marker];
	const reason = def.reason(found.count, found.whole);
	return (
		<Badge variant="outline" title={reason} data-marker={found.marker} className="shrink-0">
			<TriangleAlertIcon aria-hidden />
			{def.label}
			<span className="sr-only">. {reason}</span>
		</Badge>
	);
}

/** A practice's counts as the cells draw them; a withheld row has neither. */
function rowCounts({
	checks,
	disputedAnswers,
	feedback,
}: ReviewPracticeCounts): Pick<PracticeTotals, "checks" | "feedback"> {
	return {
		checks: checks && {
			total: slotsTotal(checkSlots(checks)),
			notMet: shownFigure(checks.notMet),
			doesNotApply: shownFigure(checks.doesNotApply),
			couldNotDetermine: shownFigure(checks.couldNotDetermine),
			disputed: shownFigure(disputedAnswers),
		},
		feedback: feedback && {
			delivered: shownFigure(feedback.delivered),
			composed: feedbackComposed(feedback),
		},
	};
}

function PracticeCountsRow({
	workspaceSlug,
	counts,
}: {
	workspaceSlug: string;
	counts: ReviewPracticeCounts;
}) {
	return (
		<PracticeTableRow
			className={STACKED_FULL_WIDTH}
			link={{
				text: "Open practice",
				name: counts.practiceName,
				render: (
					<Link
						to="/w/$workspaceSlug/learning/resources/$key"
						params={{ workspaceSlug, key: counts.practiceSlug }}
					/>
				),
			}}
		>
			{/* One line, whatever the name or marker, so every row is as high as the next: the name
			    truncates, with the whole of it on hover, and the marker stays beside it. */}
			<TableCell className={cn(OPEN_ROW_BAR, "@2xl:w-full @2xl:max-w-0")}>
				<span className="flex min-w-0 items-center gap-2">
					<span className="min-w-0 truncate font-semibold" title={counts.practiceName}>
						{counts.practiceName}
					</span>
					<Marker counts={counts} />
				</span>
			</TableCell>
			<CountCells {...rowCounts(counts)} />
		</PracticeTableRow>
	);
}
