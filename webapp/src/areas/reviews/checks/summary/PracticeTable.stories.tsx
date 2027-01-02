import { ClipboardCheckIcon } from "lucide-react";
import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { PracticeStanding } from "@/api/types.gen";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { Skeleton } from "@/components/ui/skeleton";
import { TableCell } from "@/components/ui/table";
import { expectSettledVisible, settledPopup } from "@/stories/overlay";
import { practicesByGroup } from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import {
	DEFAULT_PRACTICE_GROUP_SORT,
	type SortDirection,
	sortByStanding,
} from "@/areas/reviews/vocabulary/practice-group-list-order";
import { PracticeTableRow, SubjectCell } from "@/components/patterns/results/RecordRow";
import { PracticePill } from "@/domain/learning/PracticePill";
import { PracticeTable, StandingCell } from "./PracticeTable";

const rows = practicesByGroup["review-ready-work"] ?? [];

/** What a row opens; the route pushes the practice's level. */
const onOpen = fn<(slug: string) => void>();

const loadingRow = (
	<>
		<TableCell>
			<Skeleton className="h-5 w-32 rounded-full" />
		</TableCell>
		<TableCell>
			<Skeleton className="h-5 w-56 rounded-full" />
		</TableCell>
		<TableCell />
	</>
);

/**
 * The frame every practice table on the profile shares: the sortable Standing column, the subject
 * and its sentence, the row's own "Open …" link. The caller renders its rows from the cells
 * exported beside it and orders them under the sort the header shows.
 */
const meta = preview.meta({
	component: PracticeTable<PracticeStanding>,
	parameters: { layout: "padded" },
	args: {
		"aria-label": "Practices",
		sort: DEFAULT_PRACTICE_GROUP_SORT,
		onSortChange: fn(),
		subjectHead: "Practice",
		rows,
		rowKey: (practice: PracticeStanding) => practice.slug,
		renderRow: (practice: PracticeStanding) => (
			<PracticeTableRow
				link={{
					text: "Open practice",
					name: practice.name,
					onOpen: () => onOpen(practice.slug),
				}}
			>
				<StandingCell standing={practice.standing} scope="practice" />
				<SubjectCell badge={<PracticePill name={practice.name} />} />
			</PracticeTableRow>
		),
		empty: {
			icon: <ClipboardCheckIcon />,
			title: "No practices yet",
			description: "Practices appear here once a workspace admin adds them to this group.",
		},
		loadingRow,
	},
	render: (args) => (
		<Stateful initial={args.sort}>
			{(sort: SortDirection, setSort) => (
				<PracticeTable
					{...args}
					rows={sortByStanding(
						args.rows,
						sort,
						(practice) => practice.standing,
						(left, right) => left.name.localeCompare(right.name),
					)}
					sort={sort}
					onSortChange={(next) => {
						args.onSortChange(next);
						setSort(next);
					}}
				/>
			)}
		</Stateful>
	),
});

/** What needs attention first; a press on Standing turns the order around. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const links = () => canvas.getAllByRole("button", { name: /^Open practice /u });
		// Each name starts with the link's visible words, so a reader who speaks them reaches it
		// (WCAG 2.2 SC 2.5.3); the practice after them tells the rows apart.
		for (const link of links()) {
			await expect(link).toHaveTextContent(/^Open practice$/u);
		}
		const names = () => links().map((link) => link.getAttribute("aria-label"));
		await expect(names()).toStrictEqual([
			"Open practice Keep the diff reviewable in one sitting",
			"Open practice Scope the change to one concern",
			"Open practice Describe what changed and why",
			"Open practice Mark the change ready and link its issue",
			"Open practice Write commit subjects a reviewer can follow",
		]);
		await userEvent.click(canvas.getByRole("button", { name: "Standing" }));
		await expect(names()[0]).toBe("Open practice Mark the change ready and link its issue");
	},
});

/**
 * `subjectInfo`, an (i) beside the subject's heading for a page that says nowhere else what the
 * subject is. The heading's words keep the foreground; the (i) opens its sentence.
 */
export const SubjectInfo = meta.story({
	args: {
		subjectInfo: (
			<InfoTip label="About practices">A practice is a way of working that reviews check.</InfoTip>
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const info = canvas.getByRole("button", { name: "About practices" });
		await expect(info.closest("th")).toHaveTextContent(/Practice/u);
		await userEvent.click(info);
		await expectSettledVisible(
			await within(document.body).findByText("A practice is a way of working that reviews check."),
		);
	},
});

export const MobileSort = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement }) => {
		const button = canvas.getByRole("button", { name: "Standing" });
		const bounds = button.getBoundingClientRect();
		const table = canvas.getByRole("table");
		const frame = table.getBoundingClientRect();
		await expectNoPageOverflow();
		await expectTablesScrollInPlace(canvasElement);
		await expect(bounds.width).toBeGreaterThan(20);
		await expect(bounds.left).toBeGreaterThanOrEqual(frame.left);
		await expect(bounds.right).toBeLessThanOrEqual(frame.right);
		button.focus();
		await expect(button).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(button.closest("th")).toHaveAttribute("aria-sort", "descending");
		await expect(
			canvas.getAllByRole("button", { name: /^Open practice /u })[0],
		).toHaveAccessibleName("Open practice Mark the change ready and link its issue");
	},
});

/**
 * The standing badge and the trend chip are buttons only so their sentences are in reach; they
 * answer nothing of their own, so a mouse press on either is the row's. A tap or a keyboard's
 * Enter on one is not: that reader came for the sentence, and the row's own link is theirs.
 */
export const OpensFromTheStandingCell = meta.story({
	play: async ({ canvas }) => {
		onOpen.mockClear();
		const row = canvas
			.getByRole("button", { name: "Open practice Describe what changed and why" })
			.closest("tr");
		if (!row) {
			throw new Error("Expected the row around its link.");
		}
		const badge = within(row).getByRole("button", { name: "Mixed feedback" });
		await userEvent.click(badge);
		await expect(onOpen).toHaveBeenLastCalledWith("describe-what-and-why");
		// The chip's sentence says the direction in plain words, then what a trend compares.
		const trend = within(row).getByRole("button", { name: "Not enough to compare" });
		await expect(trend).toHaveAccessibleDescription(
			expect.stringContaining("A trend needs more reviewed work. So far there is too little."),
		);
		await userEvent.click(trend);
		await expect(onOpen).toHaveBeenCalledTimes(2);

		onOpen.mockClear();
		badge.focus();
		await userEvent.keyboard("{Enter}");
		await expect(onOpen).not.toHaveBeenCalled();
		// A tap opens the sentence, not the row.
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => {
			await expect(document.querySelector("[data-slot='tooltip-content'][data-open]")).toBeNull();
		});
		await userEvent.pointer({ keys: "[TouchA]", target: badge });
		await expect(onOpen).not.toHaveBeenCalled();
		await settledPopup();
		// The row's own link is the keyboard path, and Enter on it still opens the row.
		within(row)
			.getByRole("button", { name: "Open practice Describe what changed and why" })
			.focus();
		await userEvent.keyboard("{Enter}");
		await expect(onOpen).toHaveBeenCalledWith("describe-what-and-why");
	},
});

/** The first load: a few skeleton rows in the caller's own shape, and the table says it is busy. */
export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Practices" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("button", { name: /^Open /u })).toBeNull();
	},
});

/**
 * No rows: the empty block every practice surface shows, under the same header, so the columns
 * keep their place.
 */
export const Empty = meta.story({
	args: { rows: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Standing" })).toBeVisible();
		// One cell across the three columns a row has without `heads`.
		await expect(canvas.getByRole("cell")).toHaveAttribute("colspan", "3");
	},
});

/** The empty block spans the columns the extra heads add as well, however many each covers. */
export const EmptyUnderHeads = meta.story({
	args: { rows: [], heads: [{ label: "Trend", span: 2 }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Trend" })).toHaveAttribute(
			"colspan",
			"2",
		);
		await expect(canvas.getByRole("cell")).toHaveAttribute("colspan", "5");
	},
});
