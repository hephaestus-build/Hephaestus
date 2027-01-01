import { FlexRender, type Cell, type RowData, type Table } from "@tanstack/react-table";

import { cn } from "cn";
import type {
	DataTableColumnMeta,
	DataTableFeatures,
} from "@/components/patterns/results/data-table";
import { TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";

/** A figure column fits its content, so the text columns share the rest of the row. */
function columnClassName(meta: DataTableColumnMeta | undefined) {
	return cn(meta?.numeric === true && "w-px", meta?.className);
}

/**
 * The header rows of a TanStack table, drawn with the `Table` primitive. `DataTableHeader.stories.tsx`
 * says when to use it, because a story cannot name a generic component as its own.
 */
export function DataTableHeader<TData extends RowData>({
	table,
}: {
	table: Table<DataTableFeatures, TData>;
}) {
	return (
		<TableHeader>
			{table.getHeaderGroups().map((headerGroup) => (
				<TableRow key={headerGroup.id} variant="static">
					{headerGroup.headers
						.filter((header) => header.rowSpan > 0)
						.map((header) => {
							const { column } = header;
							const isLeaf = column.columns.length === 0;
							const { meta } = column.columnDef;
							const direction = column.getIsSorted();
							const sort =
								isLeaf && column.getCanSort()
									? {
											direction,
											onToggle: () =>
												column.toggleSorting(
													direction === false
														? column.getFirstSortDir() === "desc"
														: direction === "asc",
												),
										}
									: undefined;

							return (
								<TableHead
									key={header.id}
									scope="col"
									colSpan={header.colSpan > 1 ? header.colSpan : undefined}
									rowSpan={header.rowSpan > 1 ? header.rowSpan : undefined}
									sort={sort}
									numeric={meta?.numeric}
									className={cn(!isLeaf && "text-center", columnClassName(meta))}
								>
									<FlexRender header={header} />
								</TableHead>
							);
						})}
				</TableRow>
			))}
		</TableHeader>
	);
}

/** Render the visible cells of one row with the same alignment and visibility as its headers. */
export function DataTableCells<TData extends RowData>({
	cells,
}: {
	cells: Cell<DataTableFeatures, TData>[];
}) {
	return cells.map((cell) => {
		const { meta } = cell.column.columnDef;
		return meta?.rowHeading === true ? (
			<TableHead
				key={cell.id}
				scope="row"
				variant="body"
				className={cn("align-middle", columnClassName(meta))}
			>
				<FlexRender cell={cell} />
			</TableHead>
		) : (
			<TableCell
				key={cell.id}
				numeric={meta?.numeric}
				label={meta?.label}
				actions={meta?.actions}
				className={columnClassName(meta)}
			>
				<FlexRender cell={cell} />
			</TableCell>
		);
	});
}
