/**
 * The order of the blocks of the Overview of the Work page, from top to bottom. This file is the
 * one place that decides it: to move a block, move its key. A block with no data and a slot that
 * the page leaves empty take no room, whatever their place here.
 */
export type OverviewBlock =
	/** "Open work": the open work of each type by what it waits for. Needs a tool that supplies states. */
	| "openRequests"
	/** "Activity": the counts of each type in the period and in the one before. Every tool supplies it. */
	| "measures"
	/** Repositories, teams, projects, channels and collections. Needs a tool that supplies places. */
	| "places"
	/** "Time to merge": how long each step took. Needs a tool that supplies steps. */
	| "flows"
	/** The calendar of the last year of each tool. */
	| "years"
	/** "Code reviews" */
	| "reviewing"
	/** "New contributors" */
	| "newcomers"
	/** Slot: the trends of the page. */
	| "trends";

export const OVERVIEW_ORDER: readonly OverviewBlock[] = [
	"openRequests",
	"measures",
	"places",
	"flows",
	"years",
	"reviewing",
	"newcomers",
	"trends",
];

/** How many of the blocks that have data stand open, side by side. Every other block is behind "Show all charts". */
export const FIRST_ROW = 2;

/**
 * The layout rule behind "Show all charts": these blocks are narrow, so on a wide surface those
 * that follow each other in the list share a row. Every other block takes the full width.
 */
export const SHARES_A_ROW: ReadonlySet<OverviewBlock> = new Set(["reviewing", "newcomers"]);

/** The blocks that are there, in rows: a block alone, or the narrow ones that follow each other. */
export function overviewRows(blocks: readonly OverviewBlock[]): OverviewBlock[][] {
	const rows: OverviewBlock[][] = [];
	let shared: OverviewBlock[] | undefined;
	for (const block of blocks) {
		if (SHARES_A_ROW.has(block) && shared !== undefined && shared.length < 3) {
			shared.push(block);
			continue;
		}
		shared = SHARES_A_ROW.has(block) ? [block] : undefined;
		rows.push(shared ?? [block]);
	}
	return rows;
}

const TITLES: Partial<Record<OverviewBlock, string>> = {
	openRequests: "Open work",
	measures: "Activity",
	places: "Places",
	flows: "Time to merge",
	years: "Year",
	reviewing: "Code reviews",
	newcomers: "New contributors",
};

/**
 * The name of a chart: its heading on the page and the title of its detail. The slot of the page
 * brings its own heading and has no name here.
 */
export function chartTitle(block: OverviewBlock): string | undefined {
	return TITLES[block];
}
