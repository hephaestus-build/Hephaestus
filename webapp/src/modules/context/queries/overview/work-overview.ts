import type { ReactElement } from "react";

import type { TimeBucketSize, WorkOverviewCount } from "@/api/types.gen";
import type { CalendarDay } from "@/components/patterns/metrics/ActivityCalendar";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import type { WaitingLane } from "@/components/patterns/metrics/WaitingLanes";

import type { OverviewBlock } from "./overview-order";

/**
 * Where the marks of an overview lead. The page passes the links, so a picture never knows a
 * route, a drawer or a tool's address. A link that is left out leaves its mark as plain text.
 */
export interface OverviewLinks {
	/** The rows behind a number or a mark, by the query that made it: `status=review&type=…`, `from=2026-12-21&to=2026-12-28`. */
	listLink?: (query: string) => ReactElement | undefined;
	/** The detail of one chart, from its heading, or of one tool's part of it, from the card of the tool. */
	chartLink?: (chart: OverviewBlock, provider?: string) => ReactElement | undefined;
}

export interface Noun {
	one: string;
	many: string;
}

export interface OverviewLane extends WaitingLane {
	/** The filter of the list of the lane, as the server gives it. */
	query: string;
}

/** The open work of one type of one tool, by its status there, with the oldest of each status. */
export interface OverviewOpenWork {
	key: string;
	/** The type as its tool names it: "Pull requests", "Merge requests". */
	title: string;
	/** The same type in a sentence, for one and for many. */
	noun: Noun;
	provider: string;
	/**
	 * One lane per status that has open work: Review requested, No review requested, Changes
	 * requested, Approved, Checks failing, Draft. The server puts every open request in exactly one.
	 */
	lanes: readonly OverviewLane[];
	/** What the axis measures: "Open for". */
	axis: string;
	/** How many are open, as the server counts them. The page never adds the lanes up. */
	total: number;
	/** The filter of the list of all of them, behind "Show all". */
	query?: string;
}

/** One step of a request that merged, by its standard name: "Time to first review", "Time to merge". */
export interface OverviewFlowStep {
	key: string;
	label: string;
	/** How many requests have this step, as the server counts them. */
	count: number;
	/** The median in milliseconds, and the middle 50% around it. Left out when no request has the step. */
	typical?: { median: number; middle?: { q1: number; q3: number } };
	/** The requests that have this step, as the server lists them. */
	query: string;
}

/** How long one type of request of one tool takes to merge. Two tools are two flows, never one sum. */
export interface OverviewFlow {
	key: string;
	/** What merges, as its tool names it: "Pull requests", "Merge requests". */
	title: string;
	provider: string;
	/** The kind of thing, for its icon: `github.pull_request`. */
	kind: string;
	/** The steps that the server measures, each from the opening of the request. The merge is the last. */
	steps: readonly OverviewFlowStep[];
}

/** One count of one tool over the period, in that tool's own words. Never a sum across tools. */
export interface OverviewMeasure {
	key: string;
	provider: string;
	/** What it counts, for one and for many: "merged pull request", "merged pull requests". */
	noun: Noun;
	/** The same as a heading: "Merged pull requests". */
	label: string;
	kind: string;
	total: number;
	/** The same count in the previous period. */
	previous?: number;
	bucket: TimeBucketSize;
	/** Oldest first, by start in milliseconds. A piece of work counts in each bucket in which it was active, so they do not add up. */
	buckets: readonly { start: number; count: number }[];
	/** The work that the count counts, as the server lists it. */
	query: string;
}

/** Why some counts of one tool have no number. Each reason has its own words, and none is a zero. */
export interface OverviewGap {
	provider: string;
	reason: NonNullable<WorkOverviewCount["missing"]>;
	/** The types without a number, as the tool names many of them: "pull requests". */
	types: readonly string[];
}

/** The code reviews of one type of request as a fact about the team. It names no reviewer. */
export interface OverviewReviewing {
	key: string;
	provider: string;
	noun: Noun;
	/** The requests that merged in the period. */
	merged: { count: number; query: string };
	/** Those of them that a person other than the author reviewed. */
	reviewed: { count: number; query: string };
}

/** The last year of one type of work by day. Two types are two calendars: no number adds two types. */
export interface OverviewYear {
	/** The key of the type, as the tools name it: `github.pull_request`. */
	key: string;
	/** The type as its tool names it: "Pull requests", "Threads". */
	title: string;
	provider: string;
	span: DateSpan;
	noun: Noun;
	/** The pieces of work that were active on each day. */
	days: readonly CalendarDay[];
	/** The pieces of work of each week, from a Monday. Not the sum of its days. */
	weeks: readonly number[];
}

/**
 * Everything an overview shows for one scope: a workspace, a repository, a team, a channel. A
 * part that the scope does not have, or that no read gives, is left out, and its block with it: a
 * channel has no pull requests.
 */
export interface WorkOverviewData {
	period: {
		/** "Last 30 days" */
		label: string;
		/** "Previous 30 days" */
		previous: string;
		/** The days that the server counted. Left out until a read of the period says them. */
		span?: DateSpan;
	};
	/** Open now by status: the open pull requests and merge requests, one entry per type of one tool. */
	openWork?: readonly OverviewOpenWork[];
	/** Time to merge, one entry per kind of one tool. */
	flows?: readonly OverviewFlow[];
	/** What each tool counted in the period. */
	measures?: readonly OverviewMeasure[];
	/** What a tool could not count, and why. */
	gaps?: readonly OverviewGap[];
	/** The tools with an incomplete history: their counts can be low. */
	incompleteHistory?: readonly string[];
	/** Code reviews, one entry per type of request. Two types never add up. */
	reviewing?: readonly OverviewReviewing[];
	/** The last year, one calendar per type of one tool. */
	years?: readonly OverviewYear[];
}
