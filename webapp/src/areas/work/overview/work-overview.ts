import type { ReactElement } from "react";

import type { ProviderReference, TimeBucketSize, UserInfo, WorkItem } from "@/api/types.gen";
import type { CalendarDay } from "@/components/patterns/metrics/ActivityCalendar";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import type { WaitingLane } from "@/components/patterns/metrics/WaitingLanes";

import type { OverviewBlock } from "./overview-order";

/**
 * Where the marks of an overview lead. The page passes the links, so a picture never knows a
 * route, a drawer or a tool's address. A link that is left out leaves its mark as plain text.
 */
export interface OverviewLinks {
	/** The rows behind a number or a mark, by the query that made it: `state=open&place=…`, `from=2026-12-21&to=2026-12-28`. */
	listLink?: (query: string) => ReactElement | undefined;
	placeLink?: (key: string) => ReactElement | undefined;
	personLink?: (key: string) => ReactElement | undefined;
	/**
	 * A piece of work, the part of it a mark points to (a line, a message, a passage), and its type
	 * as the tools name it, where the mark has its reference.
	 */
	itemLink?: (id: string, at?: string, type?: string) => ReactElement | undefined;
	/** All repositories, or channels, or another kind of one tool, by the query of the places read: `tool=github&kind=scm.repository`. */
	placesLink?: (query: string) => ReactElement | undefined;
	/** The detail of one chart, from its heading, or of one tool's part of it, from the card of the tool. */
	chartLink?: (chart: OverviewBlock, provider?: string) => ReactElement | undefined;
}

export interface Noun {
	one: string;
	many: string;
}

/** One piece of work. Its tool draws it from `work`; a kind without such a row is named by its reference. */
export interface OverviewItem {
	id: string;
	reference: ProviderReference;
	work?: WorkItem;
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
	/** The kind of thing, for its icon: `scm.pull_request`. */
	kind: string;
	/** The steps that the server measures, each from the opening of the request. The merge is the last. */
	steps: readonly OverviewFlowStep[];
}

/** One measure of one tool over the period, in that tool's own words. Never a sum across tools. */
export interface OverviewMeasure {
	key: string;
	provider: string;
	/** "Issues closed", "Messages", "Documents revised". */
	label: string;
	kind: string;
	total: number;
	/** The same count in the previous period. */
	previous?: number;
	bucket: TimeBucketSize;
	/** Oldest first, by start in milliseconds. `null` is a bucket the server withholds. */
	buckets: readonly { start: number; count: number | null }[];
	/** The work that the count counts. Left out where no list takes the count as a filter. */
	query?: string;
}

/** One repository, project, channel, team or collection. */
export interface OverviewPlace {
	key: string;
	reference: ProviderReference;
	/** The organization, group or workspace it belongs to, by its own name. */
	parent?: string;
	/** Activity per week, oldest first. The last week is the running one. */
	weeks: readonly number[];
	/** Open work. Left out where the kind has no open state, such as a channel. */
	open?: number;
	/** Open work whose review is requested. Left out where the kind has no reviews. */
	reviewRequested?: number;
	/** How many people were active there in the period. Left out where no read counts them. */
	peopleCount?: number;
	/** The latest few of them, where the read names them. */
	people?: readonly UserInfo[];
	lastActivityAt?: Date;
}

/** The repositories, or the channels, or another kind of one tool: one table, named as the tool names the kind. */
export interface OverviewPlaceTable {
	key: string;
	/** The kind in the plural, as its tool says it: "Repositories", "Projects", "Channels". */
	title: string;
	/** The kind in running text: `{ one: "repository", many: "repositories" }`. */
	noun: Noun;
	provider: string;
	/** What stands open there, as the column says it: "Open pull requests". Left out for a kind without open work. */
	openLabel?: string;
	/** Latest activity first. The table shows the first few. */
	rows: readonly OverviewPlace[];
	/** All of this kind, also those with no activity for a long time. */
	total: number;
	/** All of them, as the places read takes it: `tool=github&kind=scm.repository`. */
	query: string;
}

/** The code reviews of one tool as a fact about the team. It names no reviewer. */
export interface OverviewReviewing {
	key: string;
	provider: string;
	noun: Noun;
	/** Merged requests of the period, and how many of them a person other than the author reviewed. */
	merged: { count: number; query: string; byPeople: { count: number; query: string } };
	/** How many people reviewed, and how few of them did at least half of it. Never a name. */
	distribution?: { reviewers: number; halfBy: number };
}

export interface OverviewNewcomer {
	person: UserInfo;
	/** The first recorded contribution. Left out where the read names only its day. */
	first?: OverviewItem;
	at: Date;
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

/** How much of the scope's history the numbers rest on. A complete and current history has none. */
export interface OverviewCoverage {
	/** The repositories, projects or channels whose history is not complete yet, of how many. */
	incomplete?: { count: number; of: number; noun: Noun; query?: string };
	/** From when the history counts, when that is later than the period's start. */
	since?: Date;
	/** When the tools were last read, when that is too long ago to call the numbers current. */
	staleSince?: Date;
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
	/** What the numbers rest on, when that is not everything or not current. */
	coverage?: OverviewCoverage;
	/** Open now by status: the open pull requests and merge requests, one entry per type of one tool. */
	openWork?: readonly OverviewOpenWork[];
	/** Time to merge, one entry per kind of one tool. */
	flows?: readonly OverviewFlow[];
	/** What else was counted in the period and is not in a flow: issues closed, messages, documents. */
	measures?: readonly OverviewMeasure[];
	/** Code reviews, one entry per tool. Two tools never add up. */
	reviewing?: readonly OverviewReviewing[];
	newcomers?: { rows: readonly OverviewNewcomer[]; total?: { count: number; period: string } };
	/** The last year, one calendar per type of one tool. */
	years?: readonly OverviewYear[];
	/** Repositories, projects, channels, collections, teams: one table per kind that the scope holds. */
	places?: readonly OverviewPlaceTable[];
}
