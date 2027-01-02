import { ClipboardCheckIcon } from "lucide-react";
import { expect, fn, userEvent, within } from "storybook/test";

import preview from "#.storybook/preview";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { TableCell, TableHead } from "@/components/ui/table";

import {
	OPEN_ROW_BAR,
	PracticeTableFrame,
	PracticeTableRow,
	STACKED,
	SubjectCell,
} from "./RecordRow";

interface Row {
	id: string;
	name: string;
	sentences: readonly string[];
}

const rows: readonly Row[] = [
	{ id: "describe", name: "Describe what changed and why", sentences: ["Needs work in 2 places"] },
	{ id: "scope", name: "Scope the change to one concern", sentences: [] },
];

const onOpen = fn<(id: string) => void>();
const onCheckAgain = fn<(id: string) => void>();

/**
 * The frame and the row of every table in Reviews. The whole row opens the record for a pointer,
 * and the link at its end opens it for a keyboard.
 */
const meta = preview.meta({
	component: PracticeTableFrame<Row>,
	parameters: { layout: "padded" },
	args: {
		"aria-label": "Practices",
		columns: 2,
		tableClassName: STACKED,
		head: (
			<>
				<TableHead>Practice</TableHead>
				<TableHead>
					<span className="sr-only">Open</span>
				</TableHead>
			</>
		),
		rows,
		rowKey: (row: Row) => row.id,
		renderRow: (row: Row) => (
			<PracticeTableRow
				link={{ text: "Open practice", name: row.name, onOpen: () => onOpen(row.id) }}
			>
				<SubjectCell className={OPEN_ROW_BAR} badge={row.name} sentences={row.sentences} />
			</PracticeTableRow>
		),
		empty: {
			icon: <ClipboardCheckIcon />,
			title: "No practices yet",
			description: "Practices appear here after the first review.",
		},
		loadingRow: (
			<>
				<TableCell>
					<Skeleton className="h-5 w-56 rounded-full" />
				</TableCell>
				<TableCell />
			</>
		),
	},
	beforeEach: () => {
		onOpen.mockClear();
		onCheckAgain.mockClear();
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByText("Needs work in 2 places"));
		await expect(onOpen).toHaveBeenLastCalledWith("describe");

		canvas.getByRole("button", { name: "Open practice Scope the change to one concern" }).focus();
		await userEvent.keyboard("{Enter}");
		await expect(onOpen).toHaveBeenLastCalledWith("scope");
		await expect(onOpen).toHaveBeenCalledTimes(2);
	},
});

/** A press in the column of the row's own controls never opens the record. */
export const WithAction = meta.story({
	args: {
		columns: 3,
		head: (
			<>
				<TableHead>Practice</TableHead>
				<TableHead>
					<span className="sr-only">Actions</span>
				</TableHead>
				<TableHead>
					<span className="sr-only">Open</span>
				</TableHead>
			</>
		),
		renderRow: (row: Row) => (
			<PracticeTableRow
				link={{ text: "Open practice", name: row.name, onOpen: () => onOpen(row.id) }}
				action={
					<Button
						variant="outline"
						size="sm"
						aria-label={`Check again ${row.name}`}
						onClick={() => onCheckAgain(row.id)}
					>
						Check again
					</Button>
				}
			>
				<SubjectCell className={OPEN_ROW_BAR} badge={row.name} sentences={row.sentences} />
			</PracticeTableRow>
		),
	},
	play: async ({ canvas }) => {
		const action = canvas.getByRole("button", {
			name: "Check again Describe what changed and why",
		});
		await userEvent.click(action);
		await expect(onCheckAgain).toHaveBeenCalledWith("describe");
		const cell = action.closest("td");
		if (!cell) {
			throw new Error("Expected the cell around the control.");
		}
		await userEvent.click(cell);
		await expect(onOpen).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Practices" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Empty = meta.story({
	args: { rows: [] },
	play: async ({ canvas }) => {
		const cell = canvas.getByRole("cell");
		await expect(cell).toHaveAttribute("colspan", "2");
		await expect(within(cell).getByText("No practices yet")).toBeVisible();
	},
});
