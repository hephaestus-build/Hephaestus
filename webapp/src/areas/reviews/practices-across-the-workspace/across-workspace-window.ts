import type { PracticesAcrossWorkspaceTiles } from "@/api/types.gen";
import {
	REVIEW_TIMEFRAME_DEFS,
	type ReviewTimeframe,
} from "@/areas/reviews/practice-profile/practice-profile-search";
import type { FilterOption } from "@/components/patterns/results/FilterToggle";
import { statusValues } from "@/components/patterns/status/status-def";

export type AcrossWorkspaceWindow = PracticesAcrossWorkspaceTiles["window"];

interface WindowDef {
	label: string;
	/** The window as the tail of a sentence: "with a standing so far". */
	phrase: string;
}

/** A window that reaches back some days from now, named as the reviews list's timeframe names it. */
function lastDays(timeframe: ReviewTimeframe): WindowDef {
	const { days, label } = REVIEW_TIMEFRAME_DEFS[timeframe];
	return { label, phrase: `in the last ${days} days` };
}

/**
 * Shortest first, as the timeframe of Reviews of your work orders and words them ("Last 7 days |
 * Last 30 days | Last 90 days | All time"). A total `Record`, so a window the server adds fails to
 * compile instead of rendering blank.
 */
const WINDOW_DEFS: Record<AcrossWorkspaceWindow, WindowDef> = {
	DAYS_7: lastDays("7d"),
	DAYS_30: lastDays("30d"),
	DAYS_90: lastDays("90d"),
	ALL_TIME: { label: "All time", phrase: "so far" },
};

export const WINDOW_VALUES = statusValues(WINDOW_DEFS);

export const WINDOW_OPTIONS: readonly FilterOption<AcrossWorkspaceWindow>[] = WINDOW_VALUES.map(
	(value) => ({ value, label: WINDOW_DEFS[value].label }),
);

export const DEFAULT_WINDOW: AcrossWorkspaceWindow = "DAYS_30";

export const windowPhrase = (window: AcrossWorkspaceWindow): string => WINDOW_DEFS[window].phrase;

export const windowHeading = (window: AcrossWorkspaceWindow): string => WINDOW_DEFS[window].label;
