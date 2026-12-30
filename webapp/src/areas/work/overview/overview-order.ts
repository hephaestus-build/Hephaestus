/**
 * The order of the sections of the Work overview, from top to bottom, for each view, and of the
 * parts of "Activity". This file is the one place that decides it: to move a section, move its
 * key. A section with no data and a slot that the page leaves empty take no room, whatever their
 * place here.
 */
export type OverviewBlock =
	/** The period of every number, and how complete the history is. */
	| "period"
	/** "Needs your attention": what waits for the reader and for their teams, by each tool's review sections. */
	| "attention"
	/** "Since Friday, 17:40": what happened since the reader's last visit. */
	| "since"
	/** Slot: the short list of people, with its link to all of them. It gets the heading "People". */
	| "people"
	/** Slot: "Your work", the reader's items by type. It brings its own heading. */
	| "openWork"
	/** "All work": the types with states as lanes, then the slot with the blocks of the other types. */
	| "allWork"
	/** Repositories, teams, projects, channels and collections. */
	| "places"
	/** "Activity": the parts of {@link ACTIVITY_ORDER}. */
	| "activity";

export type OverviewView = "workspace" | "yours" | "level";

export const OVERVIEW_ORDER: Readonly<Record<OverviewView, readonly OverviewBlock[]>> = {
	yours: ["period", "attention", "since", "openWork", "activity"],
	workspace: ["period", "since", "people", "allWork", "places", "activity"],
	// The first block of a repository, a team or a channel in the drawer stack.
	level: ["allWork", "openWork", "places", "activity"],
};

export type ActivityPart =
	/** "Period totals": the counts of each tool in the period and in the one before. */
	| "measures"
	/** "Code reviews" */
	| "reviewing"
	/** "New contributors" */
	| "newcomers"
	/** "Time to merge" */
	| "flows"
	| "releases"
	/** The calendar of the last year of each tool. */
	| "years"
	/** Slot: the trends of the page. */
	| "trends";

export const ACTIVITY_ORDER: readonly ActivityPart[] = [
	"measures",
	"reviewing",
	"newcomers",
	"flows",
	"releases",
	"years",
	"trends",
];

/**
 * The layout rule: these parts are narrow, so on a wide surface up to three that follow each
 * other in the list share a row. Every other part takes the full width.
 */
export const SHARES_A_ROW: ReadonlySet<ActivityPart> = new Set([
	"measures",
	"reviewing",
	"newcomers",
]);

/** The parts that are there, in rows: a part alone, or the narrow ones that follow each other. */
export function activityRows(parts: readonly ActivityPart[]): ActivityPart[][] {
	const rows: ActivityPart[][] = [];
	let shared: ActivityPart[] | undefined;
	for (const part of parts) {
		if (SHARES_A_ROW.has(part) && shared !== undefined && shared.length < 3) {
			shared.push(part);
			continue;
		}
		shared = SHARES_A_ROW.has(part) ? [part] : undefined;
		rows.push(shared ?? [part]);
	}
	return rows;
}
