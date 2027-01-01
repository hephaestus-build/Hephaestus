import { createColumnHelper, useTable } from "@tanstack/react-table";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	type DataTableFeatures,
	dataTableFeatures,
} from "@/components/patterns/results/data-table";
import { Table, TableBody, TableCaption, TableRow } from "@/components/ui/table";

import { DataTableHeader, DataTableCells } from "./DataTableHeader";

interface Spend {
	name: string;
	shared: number;
	sharedAverage: number;
	runs: number;
}

const columnHelper = createColumnHelper<DataTableFeatures, Spend>();

const columns = columnHelper.columns([
	columnHelper.accessor("name", { header: "Practice" }),
	columnHelper.group({
		id: "shared-models",
		header: "Shared models",
		columns: columnHelper.columns([
			columnHelper.accessor("shared", {
				header: "Spend",
				sortDescFirst: true,
				meta: { numeric: true },
			}),
			columnHelper.accessor("sharedAverage", {
				header: "Avg per review",
				sortDescFirst: true,
				meta: { numeric: true },
			}),
		]),
	}),
	columnHelper.accessor("runs", {
		header: "Reviews",
		sortDescFirst: true,
		meta: { numeric: true },
	}),
]);

const data: Spend[] = [
	{ name: "Comments explain why", shared: 0.36, sharedAverage: 0.02, runs: 18 },
	{ name: "Names say what they hold", shared: 0.12, sharedAverage: 0.01, runs: 12 },
	{ name: "Small pull requests", shared: 0.6, sharedAverage: 0.2, runs: 3 },
];

function GroupedTable() {
	const table = useTable({
		features: dataTableFeatures,
		data,
		columns,
		initialState: { sorting: [{ id: "shared", desc: true }] },
	});
	return (
		<Table bordered>
			<TableCaption className="sr-only">Spend by practice</TableCaption>
			<DataTableHeader table={table} />
			<TableBody>
				{table.getSortedRowModel().rows.map((row) => (
					<TableRow key={row.id}>
						<DataTableCells cells={row.getVisibleCells()} />
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}

const meta = preview.meta({
	subcomponents: { DataTableHeader, DataTableCells },
	parameters: {
		docs: {
			description: {
				component: [
					"The header rows of a TanStack table, drawn with the `Table` primitive: column groups, sort buttons and alignment.",
					"**Use it** with `DataTableCells` for a table whose columns a person can sort, hide or group.\n**Not for** a table with fixed columns and no sorting: compose `Table` directly.",
					"Only a leaf column sorts. A group heading spans its columns and does not sort. A figure column fits its content, so the text columns share the rest of the row.",
				].join("\n\n"),
			},
		},
		layout: "padded",
	},
	render: () => <GroupedTable />,
});

export const GroupedColumns = meta.story({
	play: async ({ canvas, userEvent }) => {
		const table = within(await canvas.findByRole("table", { name: "Spend by practice" }));
		const group = table.getByRole("columnheader", { name: "Shared models" });
		await expect(group).toHaveAttribute("colspan", "2");
		await expect(group).toHaveAttribute("scope", "col");
		await expect(group).not.toHaveAttribute("aria-sort");

		const practice = table.getByRole("columnheader", { name: "Practice" });
		await expect(practice).toHaveAttribute("rowspan", "2");
		await expect(practice).toHaveAttribute("aria-sort", "none");
		await expect(
			table
				.getAllByRole("row")
				.slice(0, 2)
				.map((row) => within(row).getAllByRole("columnheader").length),
		).toStrictEqual([3, 2]);

		const spend = table.getByRole("columnheader", { name: "Spend" });
		await expect(spend).toHaveAttribute("aria-sort", "descending");
		// The figures keep to their content, so the group is no wider than its labels need.
		const groupWidth = group.getBoundingClientRect().width;
		await expect(groupWidth).toBeLessThan(practice.getBoundingClientRect().width);
		await expect(getComputedStyle(spend).textAlign).toBe("end");
		await expect(getComputedStyle(table.getByRole("cell", { name: "0.36" })).textAlign).toBe("end");

		const reviews = table.getByRole("columnheader", { name: "Reviews" });
		await userEvent.click(within(reviews).getByRole("button", { name: "Reviews" }));
		await expect(reviews).toHaveAttribute("aria-sort", "descending");
		await expect(spend).toHaveAttribute("aria-sort", "none");
		await expect(table.getAllByRole("row")[2]).toHaveTextContent(/^Comments explain why/u);
		await userEvent.click(within(reviews).getByRole("button", { name: "Reviews" }));
		await expect(reviews).toHaveAttribute("aria-sort", "ascending");

		await userEvent.click(within(practice).getByRole("button", { name: "Practice" }));
		await expect(practice).toHaveAttribute("aria-sort", "ascending");
	},
});
