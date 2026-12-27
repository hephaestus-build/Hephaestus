import { type ComponentProps, useId, useLayoutEffect, useRef, useState } from "react";

import { cn } from "cn";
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
 * gets a keyboard stop while it overflows. Interactive cells keep their own stops.
 * For sorting, use TanStack Table with `dataTableFeatures` and `DataTableHeader`.
 * Keep the same table markup for static data.
 *
 * [WAI tables](https://www.w3.org/WAI/tutorials/tables/)
 */
function Table({
	"aria-label": label,
	"aria-labelledby": labelledBy,
	className,
	containerClassName,
	bordered = false,
	id,
	...props
}: ComponentProps<"table"> & {
	/** Classes for the scrolling wrapper around the native table. */
	containerClassName?: string;
	/** Draws the rounded edge a data table standing on its own gets; off for a table inside a card. */
	bordered?: boolean;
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
				"relative w-full min-w-0 overflow-x-auto focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
				bordered &&
					"rounded-lg border bg-card text-card-foreground [&>table>thead:not(.sticky)]:bg-muted/50",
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
				// The cells read their side padding from here, so one class on a cell replaces it at every width.
				className={cn(
					"w-full caption-bottom text-sm [--cell-inset:--spacing(2)] sm:[--cell-inset:--spacing(3)]",
					className,
				)}
				{...props}
			/>
		</div>
	);
}

/** Contains the rows that identify each column. */
function TableHeader({
	className,
	sticky = false,
	...props
}: ComponentProps<"thead"> & { sticky?: boolean }) {
	return (
		<thead
			data-slot="table-header"
			className={cn("[&_tr]:border-b", sticky && "sticky top-0 z-10 bg-card", className)}
			{...props}
		/>
	);
}

/** A row group. Use a separate body for each named section. */
function TableBody({ className, ...props }: ComponentProps<"tbody">) {
	return (
		<tbody
			data-slot="table-body"
			className={cn("[&_tr:last-child]:border-0", className)}
			{...props}
		/>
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
				"border-t bg-muted/50 font-medium [&>tr]:last:border-b-0",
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
				"data-[state=selected]:bg-muted data-[variant=default]:hover:bg-muted/50 motion-safe:transition-colors motion-safe:duration-100",
				"data-[divider=after]:border-b data-[divider=before]:border-t data-[divider=both]:border-y",
				"data-[variant=highlighted]:bg-highlight-wash",
				className,
			)}
			{...props}
		/>
	);
}

/** Tabular figures, so a column lines up and a changing value does not shift its neighbours; alignment stays the caller's layout. */
interface NumericCell {
	/** Align digits without changing the horizontal placement of the cell. */
	numeric?: boolean;
}

/** Use column or row scope to associate the heading with its cells. */
function TableHead({
	className,
	numeric,
	variant = "default",
	...props
}: ComponentProps<"th"> & NumericCell & { variant?: "default" | "body" }) {
	return (
		<th
			data-slot="table-head"
			className={cn(
				"h-10 px-(--cell-inset) text-start align-middle font-medium whitespace-nowrap text-muted-foreground [&:has([role=checkbox])]:pe-0",
				numeric === true && "tabular-nums",
				variant === "body" && "h-auto py-2.5 align-top whitespace-normal text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** One data value. Use numeric for aligned digits in a column. */
function TableCell({ className, numeric, ...props }: ComponentProps<"td"> & NumericCell) {
	return (
		<td
			data-slot="table-cell"
			className={cn(
				"px-(--cell-inset) py-2.5 align-middle whitespace-nowrap [&:has([role=checkbox])]:pe-0",
				numeric === true && "tabular-nums",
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
			className={cn("px-(--cell-inset) py-2.5 text-start text-xs text-muted-foreground", className)}
			{...props}
		/>
	);
}

export { Table, TableBody, TableCaption, TableCell, TableFooter, TableHead, TableHeader, TableRow };
