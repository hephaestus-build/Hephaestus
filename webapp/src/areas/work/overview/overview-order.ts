/**
 * The order of the blocks of the Overview of the Work page, from top to bottom. This file is the
 * one place that decides it: to move a block, move its key. A block with no data and a slot that
 * the page leaves empty take no room, whatever their position here.
 */
export type OverviewBlock =
	/** "Open work": the open work of each type by what it waits for. Needs a tool that supplies states. */
	| "openRequests"
	/** "Activity": the counts of each type in the period and in the one before. Every tool supplies it. */
	| "measures"
	/** "Time to merge": how long each step took. Needs a tool that supplies steps. */
	| "flows"
	/** The calendar of the last year of each tool. */
	| "years"
	/** "Code reviews" */
	| "reviewing"
	/** Slot: the trends of the page. */
	| "trends";

export const OVERVIEW_ORDER: readonly OverviewBlock[] = [
	"openRequests",
	"measures",
	"flows",
	"years",
	"reviewing",
	"trends",
];

/** How many of the blocks that have data stand open, side by side. Every other block is behind "Show all charts". */
export const FIRST_ROW = 2;

const TITLES: Partial<Record<OverviewBlock, string>> = {
	openRequests: "Open work",
	measures: "Activity",
	flows: "Time to merge",
	years: "Year",
	reviewing: "Code reviews",
};

/**
 * The name of a chart: its heading on the page and the title of its detail. The slot of the page
 * brings its own heading and has no name here.
 */
export function chartTitle(block: OverviewBlock): string | undefined {
	return TITLES[block];
}
