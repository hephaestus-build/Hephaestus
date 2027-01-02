import { expect, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewOverview } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	practiceReviewOverview,
	quietPracticeReviewOverview,
	readyReviewOverview,
	withheldReviewOverview,
} from "@/mocks/fixtures/review-overview";
import { checkCounts, feedbackCounts, workspacePractices } from "@/mocks/fixtures/review-records";
import { PracticeCountsTable } from "./PracticeCountsTable";

/**
 * Each practice the reviews checked in the range, its counts plain, never a share or a bar. Each
 * column's (i) says how its count is reached. The practices that need a look lead by default, each
 * with one marker; the rest follow busiest first. The whole row opens the practice's
 * sheet; it has no Track or Trace. It is drawn as the Reviews table, without the days: the same
 * head, row height and padding, counts aligned on the right.
 */
const meta = preview.meta({
	component: PracticeCountsTable,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		state: readyReviewOverview(),
		workspaceSlug: "demo",
		practices: workspacePractices,
	},
	argTypes: { state: { control: false }, practices: { control: false } },
});

const TABLE = { name: "Practices by priority" } as const;

/** The x of an element's middle, so a centred head and its figures can be compared. */
function middle(rect: DOMRect | undefined) {
	return rect ? rect.left + rect.width / 2 : 0;
}

function cellsOf(row: HTMLElement) {
	return within(row)
		.getAllByRole("cell")
		.slice(1)
		.map((cell) => cell.textContent);
}

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", TABLE);
		await expect(table).not.toHaveAttribute("aria-busy");
		await expect(
			within(table)
				.getAllByRole("columnheader")
				.map((header) => header.textContent.trim()),
		).toEqual([
			"Practice",
			"Checks",
			"Not met",
			"Does not apply",
			"Could not determine",
			"Disputed",
			"Feedback delivered",
			"Open",
		]);
		// Each head takes at most two lines, centred like its figures, and all heads share one
		// height, so the row of heads stays level.
		const heads = within(table).getAllByRole("columnheader").slice(1, 7);
		for (const header of heads) {
			await expect(getComputedStyle(header).textAlign).toBe("center");
		}
		const headHeights = new Set(
			heads.map((head) => Math.round(head.getBoundingClientRect().height)),
		);
		await expect(headHeights.size).toBe(1);
		const notMetHead = within(table).getByRole("columnheader", { name: "Not met" });
		const notMetCell = within(canvas.getByRole("row", { name: /Thin controllers/u })).getAllByRole(
			"cell",
		)[2];
		await expect(
			Math.abs(
				middle(notMetHead.getBoundingClientRect()) - middle(notMetCell?.getBoundingClientRect()),
			),
		).toBeLessThan(1);
		// Every row keeps one height, whatever its figures.
		const rowHeights = new Set(
			within(table)
				.getAllByRole("row")
				.slice(1)
				.map((row) => Math.round(row.getBoundingClientRect().height)),
		);
		await expect(rowHeights.size).toBe(1);
		// Each count's head explains it in an (i) that opens on keyboard focus: only what
		// somebody disputes is counted, and the column must not read as if the rest were confirmed correct.
		await expect(canvas.queryByText(/^Disputed:/u)).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "How Disputed is counted" }));
		await expect(
			await screen.findByRole("dialog", { name: "How Disputed is counted" }),
		).toHaveTextContent("A check without a dispute is not confirmed correct.");
		await userEvent.keyboard("{Escape}");
		const busiest = canvas.getByRole("row", { name: /Thin controllers/u });
		// The row opens the practice in Learning; the overview table has no Track.
		await expect(
			within(busiest).getByRole("link", { name: "Open practice Thin controllers" }),
		).toHaveAttribute("href", "/w/demo/learning/resources/thin-controllers");
		await expect(
			within(busiest).queryByRole("button", { name: /^Track/u }),
		).not.toBeInTheDocument();
		await expect(within(busiest).queryByRole("link", { name: /^Trace/u })).not.toBeInTheDocument();
		await expect(cellsOf(busiest).slice(0, 6)).toEqual([
			"33",
			"9 of 33",
			"4 of 33",
			"2 of 33",
			"1 of 33",
			"7 of 10",
		]);
		await userEvent.click(canvas.getByRole("button", { name: "How Checks is counted" }));
		await expect(
			await screen.findByRole("dialog", { name: "How Checks is counted" }),
		).not.toHaveTextContent("percentage");
		await userEvent.keyboard("{Escape}");
		// A practice that fired twice and led to no feedback still reads as a row, its feedback a
		// plain 0, with nothing composed to be out of.
		await expect(
			cellsOf(canvas.getByRole("row", { name: /Product language/u })).slice(0, 6),
		).toEqual(["2", "1 of 2", "1 of 2", "0 of 2", "0 of 2", "0"]);
		// The last row holds the figures of the tiles above. Feedback delivered counts each piece
		// once, so where a piece about two practices counts in both rows, the line under the table
		// says so.
		await expect(cellsOf(canvas.getByRole("row", { name: /^All practices/u })).slice(0, 6)).toEqual(
			["78", "27 of 78", "10 of 78", "6 of 78", "3 of 78", "14 of 21"],
		);
		await expect(
			canvas.getByText(/^Feedback delivered adds up to 16 across the practices, but 14 pieces/u),
		).toBeVisible();
		await expect(
			within(table)
				.getAllByRole("row")
				.slice(1, 6)
				.map((row) => row.querySelector("td .font-semibold")?.textContent),
		).toEqual([
			"Errors carry their context",
			"Thin controllers",
			"The change explains itself",
			"Tests name the behaviour",
			"Product language",
		]);
		await expect(canvas.queryByText("Often could not determine")).not.toBeInTheDocument();
		// A practice that recorded nothing is not a row, and no line under the table counts it.
		await expect(canvas.queryByText(/recorded nothing/u)).not.toBeInTheDocument();
		await expect(
			canvas.queryByRole("link", { name: "Open learning resources" }),
		).not.toBeInTheDocument();
	},
});

/** The busiest first, then two practices that a course would want to look at. */
const MARKED_PRACTICES: ReviewOverview = {
	...practiceReviewOverview,
	practices: [
		...practiceReviewOverview.practices,
		{
			feedback: feedbackCounts([]),
			practiceSlug: "wiki-docs",
			practiceName: "Wiki pages are kept up to date",
			checks: { ...checkCounts([]), doesNotApply: 29, couldNotDetermine: 1 },
			disputedAnswers: 0,
		},
		{
			feedback: feedbackCounts([]),
			practiceSlug: "resolve-open-threads",
			practiceName: "Open threads are resolved",
			checks: { ...checkCounts([]), met: 8, notMet: 4, doesNotApply: 1, couldNotDetermine: 9 },
			disputedAnswers: 0,
		},
	],
};

export const NeedsALookFirst = meta.story({
	args: {
		state: readyReviewOverview(MARKED_PRACTICES),
		// Both run in the workspace, so neither is hidden as archived.
		practices: workspacePractices.flatMap((practice, index) =>
			index === 0
				? [
						practice,
						{ ...practice, key: "wiki-docs" },
						{ ...practice, key: "resolve-open-threads" },
					]
				: [practice],
		),
	},
	play: async ({ canvas, userEvent }) => {
		const names = () =>
			canvas
				.getAllByRole("row")
				.slice(1, 4)
				.map((row) => row.querySelector("td .font-semibold")?.textContent);
		await expect(names()).toEqual([
			"Wiki pages are kept up to date",
			"Open threads are resolved",
			"Errors carry their context",
		]);
		const wiki = canvas.getByRole("row", { name: /Wiki pages/u });
		await expect(
			within(wiki).getByText("Mostly does not apply").closest("[data-marker]"),
		).toHaveAttribute(
			"title",
			"Does not apply in 29 of 30 checks. Consider taking it out of your workflows.",
		);
		const threads = canvas.getByRole("row", { name: /Open threads/u });
		await expect(
			within(threads).getByText("Often could not determine").closest("[data-marker]"),
		).toHaveAttribute(
			"title",
			"Could not determine in 9 of 22 checks. The review may lack the evidence to decide.",
		);

		const sort = canvas.getByRole("combobox", { name: "Sort" });
		await userEvent.click(sort);
		// The list opens below the select and ends where it ends, so it neither covers the select nor
		// runs past the page's edge.
		const list = await screen.findByRole("listbox", { name: "Sort" });
		const trigger = sort.getBoundingClientRect();
		// Measured once its opening animation, which scales it from 95%, has finished.
		await waitFor(async () => {
			const popup = list.getBoundingClientRect();
			await expect(popup.top).toBeGreaterThanOrEqual(trigger.bottom);
			await expect(Math.abs(popup.right - trigger.right)).toBeLessThan(1);
		});
		await userEvent.click(await screen.findByRole("option", { name: "Busiest first" }));
		await canvas.findByRole("table", { name: "Practices, busiest first" });
		await expect(sort).toHaveTextContent("Busiest first");
		await expect(names()).toEqual([
			"Thin controllers",
			"Errors carry their context",
			"Tests name the behaviour",
		]);

		// The keyboard reaches the same choice: open, move up, take it. Each key waits for what the
		// one before it shows. The list exists a moment before it highlights the current choice,
		// and an arrow pressed in that moment moves from nothing.
		sort.focus();
		await userEvent.keyboard("{ArrowDown}");
		const keyboardList = await screen.findByRole("listbox", { name: "Sort" });
		await waitFor(async () => {
			await expect(
				within(keyboardList).getByRole("option", { name: "Busiest first" }),
			).toHaveAttribute("data-highlighted");
		});
		await userEvent.keyboard("{ArrowUp}");
		await waitFor(async () => {
			await expect(
				within(keyboardList).getByRole("option", { name: "Needs attention first" }),
			).toHaveAttribute("data-highlighted");
		});
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => {
			await expect(screen.queryByRole("listbox", { name: "Sort" })).toBeNull();
		});
		await expect(await canvas.findByRole("table", TABLE)).toBeVisible();
		await expect(sort).toHaveTextContent("Needs attention first");
		await expect(names()).toEqual([
			"Wiki pages are kept up to date",
			"Open threads are resolved",
			"Errors carry their context",
		]);
	},
});

/**
 * A long name and a marker do not make a row taller: every row keeps one line, the name truncates
 * with the whole of it on hover, and the marker stays beside it.
 */
export const LongNamesAndMarkers = meta.story({
	args: {
		state: readyReviewOverview({
			...MARKED_PRACTICES,
			practices: MARKED_PRACTICES.practices.map((practice) =>
				practice.practiceSlug === "wiki-docs"
					? {
							...practice,
							practiceName:
								"Wiki pages and the architecture decision records are kept up to date with every change to the code",
						}
					: practice,
			),
		}),
		practices: NeedsALookFirst.input.args.practices,
	},
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("row").slice(1);
		const heights = new Set(rows.map((row) => Math.round(row.getBoundingClientRect().height)));
		await expect(heights.size).toBe(1);
		const name = canvas.getByText(/^Wiki pages and the architecture/u);
		await expect(name).toHaveAttribute("title", expect.stringContaining("with every change"));
		await expect(name.scrollWidth).toBeGreaterThan(name.clientWidth);
		// The marker sits on the name's line, not under it.
		const marker = canvas.getByText("Mostly does not apply").closest("[data-marker]");
		await expect(marker?.parentElement).toBe(name.parentElement);
	},
});

export const ArchivedPracticeHidden = meta.story({
	args: {
		practices: workspacePractices.map((practice) =>
			practice.key === "thin-controllers" ? { ...practice, state: "ARCHIVED" as const } : practice,
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("row", { name: /Thin controllers/u })).toBeNull();
		const show = canvas.getByRole("switch", { name: /^Show archived practices/u });
		await expect(show).toHaveAccessibleName("Show archived practices (1 hidden)");
		await expect(show).not.toBeChecked();
		await userEvent.click(show);
		canvas.getByRole("row", { name: /Thin controllers/u });
		await expect(show).toHaveAccessibleName("Show archived practices");
	},
});

/** A practice that is no longer in the workspace is hidden the same way. */
export const RemovedPracticeHidden = meta.story({
	args: {
		practices: workspacePractices.filter((practice) => practice.key !== "product-language"),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("row", { name: /Product language/u })).toBeNull();
		canvas.getByRole("switch", { name: "Show archived practices (1 hidden)" });
	},
});

/** While the practices load, the table hides nothing: it cannot know what is archived yet. */
export const PracticesStillLoading = meta.story({
	args: { practices: undefined },
	play: async ({ canvas }) => {
		canvas.getByRole("row", { name: /Product language/u });
		canvas.getByRole("switch", { name: "Show archived practices" });
	},
});

/** On a phone the table keeps every column and scrolls sideways in its frame; the page does not. */
export const Narrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		canvas.getByRole("columnheader", { name: "Not met" });
		const table = canvas.getByRole("table", TABLE);
		await expect(table.parentElement).toHaveAttribute("data-slot", "table-container");
		await expectNoPageOverflow();
	},
});

/** The counts and the head keep their contrast on dark. */
export const Dark = meta.story({
	globals: { theme: "dark" },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		canvas.getByRole("table", TABLE);
	},
});

/** The previous range's rows stand in, drained of colour and marked busy, while the next loads. */
export const Stale = meta.story({
	args: { state: { status: "ready", overview: practiceReviewOverview, stale: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table")).toHaveAttribute("aria-busy", "true");
		canvas.getByRole("link", { name: "Open practice Thin controllers" });
	},
});

/**
 * The previous range recorded nothing: that proves nothing about the range just chosen, so the rows
 * wait in their shape rather than claiming this range is empty.
 */
export const StaleNothingChecked = meta.story({
	args: { state: { status: "ready", overview: quietPracticeReviewOverview, stale: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table")).toHaveAttribute("aria-busy", "true");
		await expect(canvas.queryByText("No practice figures in this range")).not.toBeInTheDocument();
	},
});

export const NoPracticeChecked = meta.story({
	args: { state: readyReviewOverview(quietPracticeReviewOverview) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No practice figures in this range")).toBeVisible();
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
	},
});

/** The header stands and the rows are drawn in their shape, so nothing jumps when they arrive. */
export const Loading = meta.story({
	args: { state: { status: "loading" }, practices: undefined },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table");
		await expect(table).toHaveAttribute("aria-busy", "true");
		canvas.getByRole("columnheader", { name: /^Disputed/u });
		await expect(within(table).queryByRole("link")).not.toBeInTheDocument();
	},
});

/**
 * A withheld row says so once, after the shown rows; a withheld count of a shown row says so in its
 * cell, and nothing is marked over it.
 */
export const Withheld = meta.story({
	args: { state: readyReviewOverview(withheldReviewOverview) },
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("row");
		const withheld = rows.at(-2);
		await expect(withheld?.querySelector("td[colspan='6']")).toHaveTextContent("Not shown");
		await expect(rows[1]).toHaveTextContent("Not shown");
	},
});
