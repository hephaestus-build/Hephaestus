import { ArrowDownIcon, ArrowUpIcon, ChevronsUpDownIcon } from "lucide-react";
import { type ComponentProps, useId, useLayoutEffect, useRef, useState } from "react";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { firstNonBlank, hasText } from "@/lib/text";

// Chrome's rule on every browser: an overflowing wrapper is a Tab stop only when nothing inside it
// takes focus, since arrow keys on a focused control already scroll it. It stays one while it holds
// focus, so a resize never drops the reader's place. It is measured before paint, so the stop exists
// from the first frame. A named table makes it a named group, not a region: a landmark would repeat
// the section around the table. An unnamed table names nothing, since a table referenced by
// `aria-labelledby` without a caption is named by all of its text.
const FOCUSABLE =
	'a[href], button:not(:disabled), input:not(:disabled), select:not(:disabled), textarea:not(:disabled), [tabindex]:not([tabindex="-1"]), [contenteditable="true"]';

/**
 * **Use it** to compare records by column, with a caption or a short accessible name.
 * **Not for** a list of independent summaries. Use Item.
 *
 * Use scoped headers. Mark quantities as numeric for aligned digits. A scrolling table with no controls
 * gets a keyboard stop while it overflows. The edges fade where more columns are available.
 * Keyboard focus clears the fade so the outline and cell contents remain visible.
 * Pass `sort` to a column heading to keep the direction and button in sync. For TanStack Table,
 * use `DataTableHeader` and `DataTableCells` to apply the column definitions to both.
 * Pass `stacked` to a table of records, such as people or models, and `label` to its cells. Leave it out
 * for a table of figures: there the reader compares down a column, so pin its first column instead.
 * Keep the heading visible while rows load. Set `aria-busy` on the table and use `TableSkeleton`.
 * Pass `columns` when several tables of one page show the same kind of record: with one list of widths
 * their columns line up, and a long value does not move the columns after it. A cell then cuts its own
 * text. Pass `rowHeight="two-lines"` when a cell holds a name with one line under it.
 *
 * [WAI tables](https://www.w3.org/WAI/tutorials/tables/)
 */
function Table({
	"aria-label": label,
	"aria-labelledby": labelledBy,
	className,
	containerClassName,
	bordered = false,
	stacked = false,
	columns,
	rowHeight = "content",
	id,
	children,
	...props
}: ComponentProps<"table"> & {
	/** Classes for the scrolling wrapper around the native table. */
	containerClassName?: string;
	/** Draws the rounded edge a data table standing on its own gets; off for a table inside a card. */
	bordered?: boolean;
	/** In a narrow container, each row becomes a block: its row heading and actions, then one line per cell. */
	stacked?: boolean;
	/**
	 * One width per column. The widths then hold, whatever the cells contain. Give the table a minimum
	 * width, so that it scrolls before the column that takes the rest closes.
	 */
	columns?: readonly TableColumn[];
	/** With `two-lines`, each body row is as high as a name with one line under it. */
	rowHeight?: "content" | "two-lines";
}) {
	const generatedId = useId();
	const tableId = id ?? generatedId;
	const captionReference = hasText(label) ? undefined : tableId;
	const regionLabelledBy = firstNonBlank(labelledBy, captionReference);
	const containerRef = useRef<HTMLDivElement>(null);
	const [overflowing, setOverflowing] = useState(false);
	const [captioned, setCaptioned] = useState(false);
	const [interactive, setInteractive] = useState(false);
	const [focused, setFocused] = useState(false);

	useLayoutEffect(() => {
		const container = containerRef.current;
		const table = container?.firstElementChild;
		if (container == null || !(table instanceof HTMLTableElement)) {
			return;
		}
		const measure = () => {
			setCaptioned(table.caption != null);
			setInteractive(table.querySelector(FOCUSABLE) != null);
			setOverflowing(
				container.scrollWidth > container.clientWidth ||
					container.scrollHeight > container.clientHeight,
			);
		};
		measure();
		if (typeof ResizeObserver === "undefined") {
			return;
		}
		const observer = new ResizeObserver(measure);
		observer.observe(container);
		observer.observe(table);
		return () => observer.disconnect();
	}, []);

	const stop = (overflowing && !interactive) || focused;
	const named = stop && (hasText(label) || hasText(labelledBy) || captioned);

	return (
		<div
			ref={containerRef}
			data-slot="table-container"
			data-overflowing={overflowing ? "" : undefined}
			className={cn(
				"relative w-full min-w-0 overflow-x-auto [--scroll-fade-size:1.5rem] focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring supports-[animation-timeline:scroll()]:data-overflowing:not-focus-within:scroll-fade-x",
				stacked && "@container/table",
				bordered &&
					"rounded-lg border bg-card text-card-foreground [&>table>thead:not(.sticky)]:bg-muted/50",
				// A pinned heading is opaque, so it repeats the header tint over its own fill.
				bordered &&
					"[&>table>thead:not(.sticky)_th.sticky]:bg-linear-to-r [&>table>thead:not(.sticky)_th.sticky]:from-muted/50 [&>table>thead:not(.sticky)_th.sticky]:to-muted/50",
				containerClassName,
			)}
			role={named ? "group" : undefined}
			aria-label={named ? label : undefined}
			aria-labelledby={named ? regionLabelledBy : undefined}
			tabIndex={stop ? 0 : undefined}
			onFocus={(event) => setFocused(event.target === event.currentTarget)}
			onBlur={(event) => {
				if (event.target === event.currentTarget) {
					setFocused(false);
				}
			}}
		>
			<table
				id={tableId}
				aria-label={label}
				aria-labelledby={labelledBy}
				data-slot="table"
				data-row-height={rowHeight}
				// The cells read their side padding from here, so one class on a cell replaces it at every width.
				className={cn(
					"w-full caption-bottom text-sm [--cell-inset:--spacing(2)] sm:[--cell-inset:--spacing(3)] @max-2xl/table:block @max-2xl/table:min-w-0",
					columns && "table-fixed",
					className,
				)}
				{...props}
			>
				{columns && (
					<colgroup>
						{columns.map((column, index) => {
							const { width, className: columnClass } =
								typeof column === "object" && column !== null ? column : { width: column };
							return (
								<col
									key={index}
									className={cn(width !== null && "w-(--column-width)", columnClass)}
									style={width === null ? undefined : { "--column-width": width }}
								/>
							);
						})}
					</colgroup>
				)}
				{children}
			</table>
		</div>
	);
}

/** A CSS length, or null for the column that takes the width that is left. */
export type TableColumn =
	| string
	| null
	| {
			width: string | null;
			/** Hide the column with the same classes as its cells. */
			className?: string;
	  };

/** Contains the rows that identify each column. */
function TableHeader({
	className,
	sticky = false,
	...props
}: ComponentProps<"thead"> & { sticky?: boolean }) {
	return (
		<thead
			data-slot="table-header"
			className={cn(
				"@max-2xl/table:block @max-2xl/table:not-has-[button]:sr-only [&_tr]:border-b",
				sticky && "sticky top-0 z-10 bg-card",
				className,
			)}
			{...props}
		/>
	);
}

/** A row group. Use a separate body for each named section. */
function TableBody({ className, ...props }: ComponentProps<"tbody">) {
	return (
		<tbody
			data-slot="table-body"
			className={cn("@max-2xl/table:block [&_tr:last-child]:border-0", className)}
			{...props}
		/>
	);
}

/** Use the same visibility and alignment as the corresponding data column. */
export interface TableSkeletonColumn {
	/** A width utility, or null for an empty cell. */
	width: string | null;
	className?: string;
	/** Align the placeholder with the end of the column. */
	numeric?: boolean;
}

/** One placeholder body under the actual headers. Use a separate body for rows already loaded. */
function TableSkeleton({
	columns,
	rows = 5,
	lines = 1,
	continues = false,
}: {
	/** One width per column. Pass null for a blank cell or an object for responsive and numeric columns. */
	columns: readonly (string | null | TableSkeletonColumn)[];
	/** Number of placeholder rows. Defaults to five. */
	rows?: number;
	/** Use two lines for a title and its details. */
	lines?: 1 | 2;
	/** Append to visible records without changing the existing column widths. */
	continues?: boolean;
}) {
	return (
		<TableBody aria-hidden className={continues ? "border-t" : undefined}>
			{Array.from({ length: rows }, (_, index) => (
				<TableRow key={index} variant="static" data-loading-row="">
					{columns.map((column, cellIndex) => {
						const { width, className, numeric } =
							typeof column === "object" && column !== null ? column : { width: column };
						return (
							<TableCell key={cellIndex} className={className}>
								{hasText(width) && (
									<div
										className={cn(
											// A zero intrinsic width keeps placeholders from widening loaded columns.
											continues && "w-0 min-w-full overflow-hidden",
											lines === 2 && "space-y-2 py-1",
										)}
									>
										<Skeleton
											className={cn(
												lines === 2 ? "h-4" : "h-5",
												width,
												numeric === true && "ms-auto",
												continues && "max-w-full",
											)}
										/>
										{lines === 2 && (
											<Skeleton
												className={cn("h-3 w-full max-w-24", numeric === true && "ms-auto")}
											/>
										)}
									</div>
								)}
							</TableCell>
						);
					})}
				</TableRow>
			))}
		</TableBody>
	);
}

/** A summary row group, such as a total. */
function TableFooter({
	className,
	sticky = false,
	...props
}: ComponentProps<"tfoot"> & { sticky?: boolean }) {
	return (
		<tfoot
			data-slot="table-footer"
			className={cn(
				"border-t bg-muted/50 font-medium @max-2xl/table:block [&>tr]:last:border-b-0",
				sticky && "sticky bottom-0 z-10 border-t-2 bg-muted",
				className,
			)}
			{...props}
		/>
	);
}

/** A static row suppresses hover emphasis. A highlighted row marks the current record. */
function TableRow({
	className,
	variant = "default",
	divider = "after",
	...props
}: ComponentProps<"tr"> & {
	/** Choose static for noninteractive data and highlighted for the current row. */
	variant?: "default" | "static" | "highlighted";
	/** Which row edges separate adjacent records. */
	divider?: "after" | "before" | "both" | "none";
}) {
	return (
		<tr
			data-slot="table-row"
			data-variant={variant}
			data-divider={divider}
			className={cn(
				"data-[variant=default]:hover:bg-muted/50 motion-safe:transition-colors motion-safe:duration-100",
				"data-[divider=after]:border-b data-[divider=before]:border-t data-[divider=both]:border-y",
				"data-[variant=highlighted]:bg-highlight-wash",
				"@max-2xl/table:stacked-row",
				className,
			)}
			{...props}
		/>
	);
}

// A cell that scrolls under a pinned one must not show through it.
// A stacked row is a block per cell, so the fixed height holds only for a row of cells.
const TWO_LINES =
	"in-data-[row-height=two-lines]:h-13 in-data-[row-height=two-lines]:py-1 @max-2xl/table:h-auto!";

const PINNED =
	"sticky start-0 z-1 bg-card after:absolute after:inset-y-0 after:end-0 after:w-px after:bg-border";

interface CellLayout {
	/** Keeps the first column in view while the others scroll. Set it on the heading and its cells. */
	pinned?: boolean;
	/** End-aligned tabular figures. Set it on the heading and its cells, so the label ends where the digits do. */
	numeric?: boolean;
}

const directions = {
	asc: { ariaSort: "ascending", Icon: ArrowUpIcon },
	desc: { ariaSort: "descending", Icon: ArrowDownIcon },
	none: { ariaSort: "none", Icon: ChevronsUpDownIcon },
} as const;

/** Use column or row scope to associate the heading with its cells. */
function TableHead({
	className,
	numeric,
	pinned,
	variant = "default",
	children,
	sort,
	...props
}: ComponentProps<"th"> &
	CellLayout & {
		variant?: "default" | "body";
		/** Omit for a static heading. Set direction to false for an inactive sort button. */
		sort?: { direction: "asc" | "desc" | false; onToggle: () => void };
	}) {
	const { ariaSort, Icon } = directions[sort && sort.direction !== false ? sort.direction : "none"];
	return (
		<th
			data-slot="table-head"
			aria-sort={sort ? ariaSort : undefined}
			className={cn(
				"h-10 px-(--cell-inset) text-start align-middle font-medium whitespace-nowrap text-muted-foreground [&:has([role=checkbox])]:pe-0",
				numeric === true && "text-end tabular-nums",
				variant === "body" && "h-auto py-2.5 align-top whitespace-normal text-foreground",
				variant === "body" && [TWO_LINES, "in-data-[row-height=two-lines]:align-middle"],
				pinned === true && PINNED,
				"@max-2xl/table:stacked-heading @max-2xl/table:stacked-cell @max-2xl/table:text-start",
				className,
			)}
			{...props}
		>
			{sort ? (
				<Button
					size="sm"
					variant="ghost"
					onClick={sort.onToggle}
					className={cn(
						"-mx-1 px-1",
						numeric === true && "flex-row-reverse",
						sort.direction !== false && "text-foreground",
					)}
				>
					{children}
					<Icon
						aria-hidden
						className={
							sort.direction === false
								? "opacity-50 group-hover/button:opacity-80"
								: "text-highlight"
						}
					/>
				</Button>
			) : (
				children
			)}
		</th>
	);
}

/** One data value. Use numeric for aligned digits in a column. */
function TableCell({
	className,
	numeric,
	pinned,
	label,
	actions = false,
	...props
}: ComponentProps<"td"> &
	CellLayout & {
		/** The column's heading, which a stacked row shows before the value. Omit it when the value explains itself. */
		label?: string;
		/** The cell with the row's buttons. A stacked row keeps them beside its heading. */
		actions?: boolean;
	}) {
	return (
		<td
			data-label={label}
			data-slot="table-cell"
			className={cn(
				"px-(--cell-inset) py-2.5 align-middle whitespace-nowrap [&:has([role=checkbox])]:pe-0",
				TWO_LINES,
				numeric === true && "text-end tabular-nums",
				pinned === true && PINNED,
				actions && "text-end",
				"@max-2xl/table:stacked-cell @max-2xl/table:wrap-anywhere @max-2xl/table:whitespace-normal",
				actions
					? "@max-2xl/table:col-start-2 @max-2xl/table:row-start-1"
					: "@max-2xl/table:col-span-full @max-2xl/table:text-start",
				"@max-2xl/table:data-label:stacked-cell-label",
				className,
			)}
			{...props}
		/>
	);
}

/** A short visible name for the table and, when needed, its scrolling group. */
function TableCaption({ className, ...props }: ComponentProps<"caption">) {
	return (
		<caption
			data-slot="table-caption"
			className={cn(
				"px-(--cell-inset) py-2.5 text-start text-xs text-muted-foreground @max-2xl/table:block",
				className,
			)}
			{...props}
		/>
	);
}

export {
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableFooter,
	TableHead,
	TableHeader,
	TableRow,
	TableSkeleton,
};
