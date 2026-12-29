import {
	columnFilteringFeature,
	columnVisibilityFeature,
	createFilteredRowModel,
	createPaginatedRowModel,
	createSortedRowModel,
	globalFilteringFeature,
	metaHelper,
	rowPaginationFeature,
	rowSortingFeature,
	sortFn_alphanumeric,
	sortFn_datetime,
	sortFn_text,
	tableFeatures,
} from "@tanstack/react-table";

export interface DataTableColumnMeta {
	/**
	 * End-aligned tabular figures, as `TableCell numeric`, in a column that fits its content. The
	 * header's sort icon goes before the label, so the label ends where the figures do.
	 */
	numeric?: boolean;
	/** The column that names its row, such as a person. */
	rowHeading?: boolean;
	/** The name that a stacked row shows before the value. */
	label?: string;
	/** The column with the row's buttons. */
	actions?: boolean;
	/** Classes for the column's head and cells, such as `w-px` or `hidden lg:table-cell`. */
	className?: string;
}

/**
 * The feature set the admin tables are built from. Beyond the always-present core row, column and
 * header APIs everything is opt-in, so this list is what a table here can do. `columnFilteringFeature`
 * is registered although no column filters: the types require it for `globalFilteringFeature` and
 * `filteredRowModel`.
 *
 * `sortFns` is the closed set `column.getAutoSortFn()` can name, not a guess at what a column might
 * want. Leave one out and that column degrades to a case-sensitive `>` comparison, saying so only in
 * a development warning.
 */
export const dataTableFeatures = tableFeatures({
	columnFilteringFeature,
	globalFilteringFeature,
	rowSortingFeature,
	rowPaginationFeature,
	columnVisibilityFeature,
	filteredRowModel: createFilteredRowModel(),
	sortedRowModel: createSortedRowModel(),
	paginatedRowModel: createPaginatedRowModel(),
	sortFns: {
		alphanumeric: sortFn_alphanumeric,
		datetime: sortFn_datetime,
		text: sortFn_text,
	},
	columnMeta: metaHelper<DataTableColumnMeta>(),
});

export type DataTableFeatures = typeof dataTableFeatures;
