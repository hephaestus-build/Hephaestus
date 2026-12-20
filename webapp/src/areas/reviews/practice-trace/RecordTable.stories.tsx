import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { TableCell, TableRow } from "@/components/ui/table";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

import { RecordTable } from "./RecordTable";

const record = { practice: "Describe what changed and why", reviews: 12 };

const meta = preview.meta({
	component: RecordTable<typeof record>,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		"aria-label": "Reviews by practice",
		columns: [{ label: "Practice" }, { label: "Reviews", numeric: true }],
		rows: [record],
		rowKey: (row) => row.practice,
		renderRow: (row) => (
			<TableRow variant="static">
				<TableCell className="whitespace-normal">{row.practice}</TableCell>
				<TableCell numeric data-label="Reviews" className="text-right">
					{row.reviews}
				</TableCell>
			</TableRow>
		),
		empty: "No reviews yet.",
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "Reviews by practice" }));
		const practice = table.getByRole("cell", { name: record.practice });
		const reviews = table.getByText("12");
		await expectNoPageOverflow();
		await expectWithinViewport(practice);
		await expectWithinViewport(reviews);
		await expect(reviews).toHaveAttribute("data-label", "Reviews");
	},
});
