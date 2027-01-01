import { Fragment, type ReactNode } from "react";

import { cn } from "cn";
import { groupByDay } from "@/areas/reviews/practice-trace/review-groups";
import type { StatusDef } from "@/components/patterns/status/status-def";
import {
	Table,
	TableBody,
	TableCell,
	TableFooter,
	TableHead,
	TableHeader,
	TableRow,
	TableSkeleton,
} from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { formatDayTime, formatTime, formatUtcShortDay } from "@/lib/dates";

import { OPEN_ROW_BAR } from "@/areas/reviews/vocabulary/PracticeTable";
import { UTC_DAY_TITLE } from "@/areas/reviews/vocabulary/review-content-state";
import { StatusGlyph, StatusIcon } from "@/components/practice-vocabulary/StatusTooltip";

/** One head of a record table; each row draws a cell under every one. */
export interface RecordTableColumn {
	/** The head's words; a column with only a control in it names itself for a screen reader alone. */
	label: string;
	srOnly?: boolean;
	/** A count: tabular figures, aligned to the right, head and cells alike. */
	numeric?: boolean;
	/** The id of a note that explains the head, such as the line under the table. */
	describedBy?: string;
	/** A control after the head's words, such as an (i) that explains what the column holds. */
	info?: ReactNode;
	className?: string;
}

/**
 * The column of the work that a record is about. An item reference measures its own width, so its
 * column needs one from here. The width grows with the table. A fixed one would press the record's
 * own column, which has none, to its longest word in a table that has just stopped stacking.
 */
export const WORK_COLUMN: RecordTableColumn = {
	label: "Work",
	className: "w-52 @4xl:w-72 @6xl:w-96",
};

/**
 * The row's own cell at its end, with its menu and its "Open …" link, sits at the top of the row,
 * as every other cell does, so the controls stand at one place in every table whatever a row's
 * height.
 */
const ROW_END_TOP = "[&_tbody_td:last-child]:align-top";

// A label above the first cell needs room above the entire row when the table stacks.
const LABELLED_ROW = [
	"[&_tr:has([data-row-label])]:outline-1 [&_tr:has([data-row-label])]:-outline-offset-1 [&_tr:has([data-row-label])]:outline-brand",
	"@2xl:[&_tr:has([data-row-label])>td]:pt-7 @max-2xl:[&_tr:has([data-row-label])]:pt-7",
].join(" ");

// Keep the column headings accessible. On phones the timestamp takes its own line so the
// record and its actions have the full width. Wider stacked rows share a time column.
const STACKED = [
	"@max-2xl:block @max-2xl:min-w-0",
	"@max-2xl:[&_thead]:sr-only @max-2xl:[&_tbody]:block @max-2xl:[&_tfoot]:block",
	"@max-2xl:[&_tr]:grid @max-sm:[&_tr]:grid-cols-1 @sm:@max-2xl:[&_tr]:grid-cols-[minmax(6rem,auto)_minmax(0,1fr)] @max-2xl:[&_tr]:gap-x-3 @max-2xl:[&_tr]:px-2 @max-2xl:[&_tr]:py-2.5",
	"@max-2xl:[&_tr:has(th)]:p-0 @max-2xl:[&_th[scope=rowgroup]]:col-span-full",

	"@sm:@max-2xl:[&_td]:col-start-2 @max-2xl:[&_td]:block @max-2xl:[&_td]:p-0 @max-2xl:[&_td]:pb-1.5 @max-2xl:[&_td]:text-start @max-2xl:[&_td]:whitespace-normal",
	"@max-2xl:[&_[data-row-link]]:whitespace-normal",
	"@max-2xl:[&_td:first-child]:col-start-1 @sm:@max-2xl:[&_td:first-child]:row-span-12",
	"@max-2xl:[&_td[colspan]]:col-span-full! @max-2xl:[&_td[colspan]]:col-start-1!",
	"@max-2xl:[&_td[data-label]]:before:text-muted-foreground @max-2xl:[&_td[data-label]]:before:content-[attr(data-label)_':_']",
	// The menu of a row stands at the end of the line of the row's link, which is the last line.
	"@max-2xl:[&_tr]:relative @max-2xl:[&_td[data-row-actions]]:absolute @max-2xl:[&_td[data-row-actions]]:right-2 @max-2xl:[&_td[data-row-actions]]:bottom-1",
].join(" ");

interface RecordTableFrameProps {
	"aria-label": string;
	columns: readonly RecordTableColumn[];
	state?: "loading" | "stale";
	/** A note under the rows, inside the frame. */
	footer?: ReactNode;
	children: ReactNode;
}

/** The frame and its head; the caller draws the bodies. */
function RecordTableFrame({
	"aria-label": label,
	columns,
	state,
	footer,
	children,
}: RecordTableFrameProps) {
	return (
		// `shrink-0`: an `overflow-hidden` flex item has no automatic minimum size, so a level's
		// column would squash the frame and clip its last rows.
		<div className="@container shrink-0 overflow-hidden rounded-xl border bg-background">
			<Table
				aria-label={label}
				aria-busy={state !== undefined || undefined}
				data-stale={state === "stale"}
				className={cn("min-w-152", ROW_END_TOP, LABELLED_ROW, STACKED)}
			>
				<TableHeader>
					<TableRow>
						{columns.map((column) => (
							<TableHead
								key={column.label}
								numeric={column.numeric}
								aria-describedby={column.describedBy}
								className={column.className}
							>
								{column.srOnly === true && <span className="sr-only">{column.label}</span>}
								{column.srOnly !== true && column.info === undefined && column.label}
								{column.srOnly !== true && column.info !== undefined && (
									<span className="inline-flex items-center gap-1">
										{column.label}
										{column.info}
									</span>
								)}
							</TableHead>
						))}
					</TableRow>
				</TableHeader>
				{children}
			</Table>
			{footer}
		</div>
	);
}

/** What the table says when it has no rows, in a cell across every column. */
function EmptyBody({ span, children }: { span: number; children: ReactNode }) {
	return (
		<TableBody>
			<TableRow variant="static">
				{/* The cell is `whitespace-nowrap` by default, which the block's sentence must wrap out of. */}
				<TableCell colSpan={span} className="p-4 whitespace-normal">
					{children}
				</TableCell>
			</TableRow>
		</TableBody>
	);
}

interface RecordRowsProps<TRow> {
	"aria-label": string;
	columns: readonly RecordTableColumn[];
	rows: readonly TRow[];
	rowKey: (row: TRow) => string;
	/** One `PracticeTableRow` with a cell per column; the row draws its own link in the last. */
	renderRow: (row: TRow) => ReactNode;
	/** What the table says when there are no rows. */
	empty: ReactNode;
}

export interface RecordDayTableProps<TRow> extends RecordRowsProps<TRow> {
	/** The moment a row is listed at, which picks its day. Rows come newest first. */
	dateOf: (row: TRow) => Date;
	/** See `RecordGroupedTableProps.loadingMore`. */
	loadingMore?: number;
}

export function RecordDayTable<TRow>({ dateOf, rows, ...props }: RecordDayTableProps<TRow>) {
	const days = groupByDay(rows, dateOf, new Date(useNow()));
	return <RecordGroupedTable {...props} groups={days} />;
}

export interface RecordGroupedTableProps<TRow> extends Omit<RecordRowsProps<TRow>, "rows"> {
	/** The bodies in order, each under its heading; a table with none says `empty`. */
	groups: readonly { label: string; rows: readonly TRow[] }[];
	/**
	 * Placeholder rows after the last body while the next page loads. The table stays busy and
	 * keeps its columns.
	 */
	loadingMore?: number;
}

/**
 * Records one body per group under its heading: a day, or another order's rank, so every order of
 * a stream keeps the same shape.
 */
export function RecordGroupedTable<TRow>({
	"aria-label": label,
	columns,
	groups,
	rowKey,
	renderRow,
	empty,
	loadingMore = 0,
}: RecordGroupedTableProps<TRow>) {
	return (
		<RecordTableFrame
			aria-label={label}
			columns={columns}
			state={loadingMore > 0 ? "loading" : undefined}
		>
			{groups.length === 0 && <EmptyBody span={columns.length}>{empty}</EmptyBody>}
			{groups.map((group) => (
				<TableBody key={group.label}>
					{/* The previous body's last row drops its border, so the heading draws their shared edge. */}
					<TableRow variant="static" divider="both">
						<TableHead
							scope="rowgroup"
							colSpan={columns.length}
							className="h-auto bg-sidebar py-1.5 text-xs"
						>
							{group.label}
						</TableHead>
					</TableRow>
					{group.rows.map((row) => (
						<Fragment key={rowKey(row)}>{renderRow(row)}</Fragment>
					))}
				</TableBody>
			))}
			{loadingMore > 0 && (
				<TableSkeleton columns={skeletonColumns(columns)} rows={loadingMore} lines={2} continues />
			)}
		</RecordTableFrame>
	);
}

export interface RecordTableProps<TRow> extends RecordRowsProps<TRow> {
	/** Keep the previous rows visible while a new range loads. */
	stale?: boolean;
	/** Rows after the records that stand for no record, such as a closing sentence; drawn when empty too. */
	after?: ReactNode;
	/** A row of totals in the table's foot, under every record. */
	totals?: ReactNode;
	footer?: ReactNode;
}

/** Records in one body, in the order given: a table that is no stream, such as an overview. */
export function RecordTable<TRow>({
	"aria-label": label,
	columns,
	rows,
	rowKey,
	renderRow,
	empty,
	stale = false,
	after,
	totals,
	footer,
}: RecordTableProps<TRow>) {
	return (
		<RecordTableFrame
			aria-label={label}
			columns={columns}
			state={stale ? "stale" : undefined}
			footer={footer}
		>
			<TableBody>
				{rows.length === 0 ? (
					<TableRow variant="static">
						<TableCell colSpan={columns.length} className="p-4 whitespace-normal">
							{empty}
						</TableCell>
					</TableRow>
				) : (
					rows.map((row) => <Fragment key={rowKey(row)}>{renderRow(row)}</Fragment>)
				)}
				{after}
			</TableBody>
			{totals !== undefined && <TableFooter>{totals}</TableFooter>}
		</RecordTableFrame>
	);
}

const SKELETON_WIDTHS = ["w-16", "w-48", "w-32", "w-24"];
function skeletonColumns(columns: readonly RecordTableColumn[]) {
	return columns.map((column, index) => {
		const width = column.numeric === true ? "w-10" : (SKELETON_WIDTHS[index] ?? "w-24");
		return {
			width: column.srOnly === true ? null : width,
			numeric: column.numeric,
			className: "align-top",
		};
	});
}

export interface RecordTableSkeletonProps {
	"aria-label": string;
	columns: readonly RecordTableColumn[];
	/**
	 * The page size the table is about to show. Deliberately undefaulted: a default can silently
	 * disagree with the caller's page size, and the rows then arrive by moving the page.
	 */
	rows: number;
	footer?: ReactNode;
}

/** The table's frame and head with placeholder rows, while the first page loads. */
export function RecordTableSkeleton({
	"aria-label": label,
	columns,
	rows,
	footer,
}: RecordTableSkeletonProps) {
	return (
		<RecordTableFrame aria-label={label} columns={columns} state="loading" footer={footer}>
			<TableSkeleton columns={skeletonColumns(columns)} rows={rows} />
		</RecordTableFrame>
	);
}

export interface RecordTimeCellProps {
	/** The record's state as an icon, whose tooltip says the words; absent when it is unknown. */
	status?: StatusDef;
	at: Date;
	/**
	 * `false` draws the state as a plain icon with no focus stop, for a list whose row keeps one
	 * control. The words still reach a screen reader and a pointer's native title.
	 */
	statusTooltip?: boolean;
	/**
	 * Names the day as well, for a table with no day headings: one in an order other than time, where
	 * the same day would otherwise head the rows again each time it came back.
	 */
	withDay?: boolean;
	/** The time names only its UTC day, as a HIDDEN review's times do: the cell says that day. */
	utcDay?: boolean;
}

/** The time of day beside the record's state; the day is the heading above, or `withDay` says it. */
export function RecordTimeCell({
	status,
	at,
	statusTooltip = true,
	withDay = false,
	utcDay = false,
}: RecordTimeCellProps) {
	const today = new Date(useNow());
	return (
		<TableCell className={cn(OPEN_ROW_BAR, "align-top whitespace-nowrap")}>
			<span className="flex min-w-0 items-center gap-2">
				{status !== undefined &&
					(statusTooltip ? <StatusIcon def={status} /> : <StatusGlyph def={status} />)}
				{utcDay ? (
					<time
						dateTime={at.toISOString().slice(0, 10)}
						title={UTC_DAY_TITLE}
						className="font-semibold"
					>
						{formatUtcShortDay(at)}
					</time>
				) : (
					<time dateTime={at.toISOString()} className="font-semibold">
						{withDay ? formatDayTime(at, today) : formatTime(at)}
					</time>
				)}
			</span>
		</TableCell>
	);
}
