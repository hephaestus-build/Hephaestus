import { CircleDashedIcon } from "lucide-react";

import type {
	PracticesAcrossWorkspaceTiles,
	WorkspaceSplit,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { FilterOption } from "@/components/common/FilterToggle";
import { definitionFor, statusValues } from "@/components/common/status-def";
import {
	REVIEW_TIMEFRAME_DEFS,
	type ReviewTimeframe,
} from "@/components/practice-profile/practice-profile-search";
import { count } from "@/components/practice-vocabulary/feedback-text";
import {
	UNKNOWN_STANDING_DEF,
	isSettledStanding,
	PRACTICE_GROUP_STANDING_DEFS,
	type PracticeGroupStandingValue,
	type StandingScope,
} from "@/components/practice-vocabulary/practice-group-standing-defs";
import { NEUTRAL_GREY } from "@/components/practice-vocabulary/standing-counts";
import { FEWER_THAN_SMALLEST, SHOWN_FROM_SMALLEST } from "@/lib/small-counts";

import type { InfoLine } from "@/components/common/InfoTip";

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

/** The page's short name: its sidebar entry and the first crumb of its levels. */
export const ACROSS_THE_WORKSPACE = "Across the workspace";

/** One action from the group's header and from each practice row, so one label. */
export const OPEN_IN_YOUR_PROFILE = "Open in your Practice profile";

/** The page's one visible line under its title; {@link PAGE_INTRO} says the rest behind an (i). */
export const PAGE_INTRO_SHORT = "Where the developers in this workspace stand. Not a grade.";

/** The answer the page's (i) leads with; {@link PAGE_INTRO} adds the rest. */
export const PAGE_INTRO_LEAD =
	"Where the developers in this workspace stand in each practice group.";

/** Behind the (i) beside {@link PAGE_INTRO_SHORT}, after {@link PAGE_INTRO_LEAD}. */
export const PAGE_INTRO: readonly InfoLine[] = [
	{
		term: "Not a grade:",
		text: "each standing comes from AI review of their work and can be wrong.",
	},
	{ term: "Your next step:", text: "it is in your Practice profile." },
];

/** The overview failed: the bars and the practice groups' levels have nothing to show. */
export const GROUPS_LOAD_ERROR = "We could not load the practice groups";

/** The window's figures failed; the bars, which read no window, stay. */
export const FIGURES_LOAD_ERROR = "We could not load your figures";

/** What a count of one to four developers reads as: the server sends none, so a small team stays unnamed. */
const FEWER_THAN_SMALLEST_DEVELOPERS = `${FEWER_THAN_SMALLEST} developers`;

/** Digits always: a count of developers sits beside other figures, never in running prose. */
const developers = (n: number | null) =>
	n === null ? FEWER_THAN_SMALLEST_DEVELOPERS : count(n, "developer", "developers", true);

export const tileCohortText = (tiles: PracticesAcrossWorkspaceTiles) =>
	`${developers(tiles.peopleWithAStandingInWindow)} with a standing`;

/**
 * Under a tile with no typical range. The server withholds a range for more than one reason (ADR
 * 0112): naming the reason would tell members about the developers it protects.
 */
export const NO_TYPICAL_RANGE = "No typical range is shown here.";

/** The answer the figures' (i) leads with; {@link FIGURES_PLAIN} adds how to read a tile. */
export const FIGURES_LEAD =
	"The gray band is the typical range, the middle half of developers, and blue is you.";

/** Behind the (i) beside the figures' line, after {@link FIGURES_LEAD}: four short lines at most. */
export const FIGURES_PLAIN: readonly InfoLine[] = [
	{ term: "Left:", text: "lower than most.", second: { term: "Right:", text: "higher." } },
	{ term: "Better:", text: "fewer needing attention, more going well." },
	{ term: "Open feedback:", text: "open now, not in the period." },
	{ term: "No band:", text: "no typical range is shown." },
];

/**
 * The part of a split for developers with a standing elsewhere on the page but no verdict here. Its
 * label is the Practice profile's "No standing yet"; the text alternative keeps the shorter "none
 * yet" inside its list of counts.
 */
export const NONE_YET_SEGMENT = {
	label: "No standing yet",
	inSentence: "none yet",
	icon: CircleDashedIcon,
	colorClass: NEUTRAL_GREY,
} as const;

/** Under the empty track of a split that counts fewer than 5: the server sends no count of them. */
export const TOO_FEW_TO_SPLIT = `${FEWER_THAN_SMALLEST_DEVELOPERS} have a standing here, so the split stays hidden`;

/**
 * Under a split the server sends as a total only: a part of 1 to 4, or everyone in one part, would
 * tell members where someone stands. Which of the two it is stays unsaid, since saying it would tell.
 */
export const SPREAD_HIDDEN = "Their split stays hidden to protect small counts";

/** Whether the server sent this split as its total only. */
export const spreadHidden = (split: WorkspaceSplit): boolean =>
	split.people !== null && split.people > 0 && split.noneYet === null;

/** The answer the legend's (i) leads with, in the words of `docs/user/practices-across-the-workspace.mdx` § The bars. */
export function barsLead(scope: StandingScope): string {
	return `Each bar counts developers by current standing in the ${scope}, each once.`;
}

/** The legend's (i) after {@link barsLead}: each color once, the You bracket, and small counts. */
export const BARS_LINES: readonly InfoLine[] = [
	{ term: "Red:", text: "needs attention.", second: { term: "Orange:", text: "mixed." } },
	{
		term: "Green:",
		text: "going well.",
		second: { term: "Gray:", text: "no standing, not okay." },
	},
	{ term: "You:", text: "somewhere in your part." },
	{ term: "Dotted:", text: `split hidden. ${SHOWN_FROM_SMALLEST}.` },
];

/** Under the empty track of a split that counts nobody: no developer has a standing yet. */
export const NOBODY_YET = "No developer has a standing yet";

/** "24 developers", as the bar prints a split's total. */
export const splitTotalText = (split: WorkspaceSplit): string => developers(split.people);

/**
 * The bar's text alternative: the reference group, every count in the registry's words and the
 * server's order, and the part the You bracket spans, so the bar's text says what its legend says.
 */
export function splitDescription(
	split: WorkspaceSplit,
	yourStanding: PracticeGroupStandingValue | undefined,
): string {
	if (split.people === 0) {
		return `${NOBODY_YET}.`;
	}
	if (split.people === null) {
		return `${TOO_FEW_TO_SPLIT}.`;
	}
	if (spreadHidden(split)) {
		return `${splitTotalText(split)} in this workspace. ${SPREAD_HIDDEN}.`;
	}
	const whole = `${splitTotalText(split)} in this workspace`;
	const parts = split.parts.map(
		(part) =>
			`${part.people ?? 0} ${definitionFor(PRACTICE_GROUP_STANDING_DEFS, part.standing, UNKNOWN_STANDING_DEF).label}`,
	);
	const noneYet = `${split.noneYet ?? 0} ${NONE_YET_SEGMENT.inSentence}`;
	const counts = `${whole}: ${[...parts, noneYet].join(", ")}.`;
	if (yourStanding === undefined) {
		return counts;
	}
	const yourPart = isSettledStanding(yourStanding)
		? `the ${definitionFor(PRACTICE_GROUP_STANDING_DEFS, yourStanding, UNKNOWN_STANDING_DEF).label} part`
		: "the part with no standing yet";
	return `${counts} You are in ${yourPart}.`;
}
