import { createColumnHelper, useTable } from "@tanstack/react-table";
import { BookMarkedIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { dataTableFeatures, type DataTableFeatures } from "@/components/common/data-table";
import { DataTableHeader } from "@/components/common/DataTableHeader";
import {
	Table,
	TableBody,
	TableRow,
	TableHead,
	TableCell,
	TableFooter,
} from "@/components/ui/table";

const repositories = [
	{ name: "atlas", reviews: 27, merged: 9 },
	{ name: "api", reviews: 18, merged: 12 },
	{ name: "mobile", reviews: 11, merged: 4 },
	{ name: "docs", reviews: 6, merged: 5 },
];
const column = createColumnHelper<DataTableFeatures, (typeof repositories)[number]>();
const columns = column.columns([
	column.accessor("name", { header: "Project" }),
	column.accessor("reviews", { header: "Reviews", meta: { numeric: true }, sortDescFirst: true }),
	column.accessor("merged", { header: "Merged", meta: { numeric: true }, sortDescFirst: true }),
]);

export function RepositoryTable(props: ComponentProps<typeof Table>) {
	const table = useTable({
		features: dataTableFeatures,
		columns,
		data: repositories,
		initialState: { sorting: [{ id: "reviews", desc: true }] },
	});
	return (
		<Table {...props}>
			<DataTableHeader table={table} />
			<TableBody>
				{table.getSortedRowModel().rows.map(({ id, original }) => (
					<TableRow key={id} variant="static">
						<TableHead scope="row" variant="body">
							<span className="flex items-center gap-2">
								<BookMarkedIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
								{original.name}
							</span>
						</TableHead>
						<TableCell numeric className="text-right">
							{original.reviews}
						</TableCell>
						<TableCell numeric className="text-right">
							{original.merged}
						</TableCell>
					</TableRow>
				))}
			</TableBody>
			<TableFooter>
				<TableRow variant="static" divider="none">
					<TableHead scope="row" variant="body">
						Total
					</TableHead>
					<TableCell numeric className="text-right">
						{repositories.reduce((sum, row) => sum + row.reviews, 0)}
					</TableCell>
					<TableCell numeric className="text-right">
						{repositories.reduce((sum, row) => sum + row.merged, 0)}
					</TableCell>
				</TableRow>
			</TableFooter>
		</Table>
	);
}
