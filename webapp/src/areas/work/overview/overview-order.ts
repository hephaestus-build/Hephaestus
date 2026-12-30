/**
 * The order of the blocks of the Work overview, from top to bottom, for each view. This file is
 * the one place that decides it: to move a block, move its key. A block with no data and a slot
 * that the page leaves empty take no room, whatever their place here.
 */
export type OverviewBlock =
	/** The period of every number, and how complete the history is. */
	| "period"
	/** What waits for the reader, and what happened since the last visit. */
	| "attention"
	/** Slot: the short list of people, with its link to all of them. */
	| "people"
	/** Slot: the complete table of people. */
	| "allPeople"
	/** Slot: the page's own list of open work. */
	| "openWork"
	/** Slot: the trends of the page. */
	| "trends"
	/** "Waiting for review": the open requests of every tool that wait for a review, by how long. */
	| "waitingForReview"
	/** The open requests of each tool by their status there and by how long they are open. */
	| "openRequests"
	/** What the reviews of Hephaestus found, by practice and place. */
	| "practices"
	/** The time to merge of each tool. */
	| "flows"
	| "reviewing"
	| "newcomers"
	/** The counts of each tool: "Activity". */
	| "measures"
	| "releases"
	/** The calendar of the last year of each tool. */
	| "years"
	/** Repositories, teams, projects, channels and collections. */
	| "places";

export type OverviewView = "workspace" | "yours" | "level";

export const OVERVIEW_ORDER: Readonly<Record<OverviewView, readonly OverviewBlock[]>> = {
	workspace: [
		"period",
		"people",
		"waitingForReview",
		"attention",
		"openWork",
		"practices",
		"openRequests",
		"flows",
		"reviewing",
		"newcomers",
		"measures",
		"releases",
		"years",
		"trends",
		"allPeople",
		"places",
	],
	yours: ["period", "attention", "openWork", "years", "trends"],
	// The first block of a repository, a team or a channel in the drawer stack.
	level: ["waitingForReview", "openRequests", "flows", "openWork", "places"],
};

/**
 * The layout rule: these blocks are narrow, so on a wide surface up to three that follow each
 * other in a list share a row. Every other block takes the full width.
 */
export const SHARES_A_ROW: ReadonlySet<OverviewBlock> = new Set([
	"reviewing",
	"newcomers",
	"measures",
]);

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
