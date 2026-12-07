import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Table, TableHeader, TableRow } from "@/components/ui/table";
import { withStandardPage } from "@/stories/decorators";

import { utcDayOf } from "@/components/admin/practice-reviews/fixtures";
import {
	UTC_DAY_TITLE,
	WITHHELD_CONTENT,
} from "@/components/practice-vocabulary/review-content-state";
import { formatUtcShortDay } from "@/lib/dates";

import {
	CANCELLED_SCAN,
	COMPLETE_SCAN,
	PARTIAL_SCAN,
	QUEUED_SCAN,
	RUNNING_SCAN,
	teamScan,
} from "./fixtures";
import { ScanColumnHeads, ScanRows } from "./ScanRows";

const meta = preview.meta({
	component: ScanRows,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "aet",
		scans: [QUEUED_SCAN, RUNNING_SCAN, COMPLETE_SCAN, PARTIAL_SCAN, CANCELLED_SCAN],
	},
	argTypes: { scans: { control: false } },
	render: (args) => (
		<Table bordered aria-label="Scans">
			<TableHeader>
				<TableRow>
					<ScanColumnHeads />
				</TableRow>
			</TableHeader>
			<ScanRows {...args} />
		</Table>
	),
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("row").slice(1);
		await expect(rows).toHaveLength(5);
		const [queued, running, complete, , cancelled] = rows;
		if (!queued || !running || !complete || !cancelled) {
			return;
		}
		await expect(within(queued).getByText("Queued")).toBeVisible();
		await expect(within(complete).getByText("main")).toBeVisible();
		const version = within(complete).getByText("4f2a9c1");
		await expect(version).toBeVisible();
		await expect(version.closest("td")).toHaveTextContent("main · 4f2a9c1");
		await expect(within(running).getByText("Ada Lovelace")).toBeVisible();
		// A scan that stopped before it counted anything shows no zeros that would read as clean.
		await expect(within(cancelled).getAllByText("Not counted")).toHaveLength(3);
		await expect(within(cancelled).queryByText("0")).not.toBeInTheDocument();
		// Each figure lines up under its right-aligned heading.
		const headAlign = getComputedStyle(
			canvas.getByRole("columnheader", { name: "Problems" }),
		).textAlign;
		const problems = within(complete).getAllByRole("cell")[6];
		await expect(problems && getComputedStyle(problems).textAlign).toBe(headAlign);
	},
});

/** A team scan shows its status and leaves its version and counts private. */
export const TeamScan = meta.story({
	args: { scans: [teamScan(COMPLETE_SCAN), COMPLETE_SCAN] },
	play: async ({ canvas }) => {
		const [team, shown] = canvas.getAllByRole("row").slice(1);
		if (!team || !shown) {
			throw new Error("Expected two scan rows");
		}
		await expect(within(team).getByRole("link", { name: "Team work" })).toBeVisible();
		await expect(within(team).getByText(WITHHELD_CONTENT.HIDDEN)).toBeVisible();
		await expect(within(team).getAllByRole("cell")[1]).toBeEmptyDOMElement();
		await expect(within(team).getAllByText("Not counted")).toHaveLength(3);
		// Its time is its UTC day (ADR 0125 decision 14): the date, not how long ago.
		const day = utcDayOf(COMPLETE_SCAN.startedAt ?? COMPLETE_SCAN.createdAt);
		await expect(within(team).getByTitle(UTC_DAY_TITLE)).toHaveTextContent(formatUtcShortDay(day));
		await expect(within(shown).getAllByRole("cell")[1]).toHaveTextContent("main · 4f2a9c1");
		await expect(within(shown).queryByText("Not counted")).not.toBeInTheDocument();
	},
});
