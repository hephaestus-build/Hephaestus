import type { ReactElement } from "react";

import type { ProviderReference, TimeBucketSize, UserInfo, WorkItem } from "@/api/types.gen";
import type { CalendarDay, CalendarMark } from "@/components/patterns/metrics/ActivityCalendar";
import type { Milestone } from "@/components/patterns/metrics/MilestoneTimeline";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import type { WaitingItem, WaitingLane } from "@/components/patterns/metrics/WaitingLanes";

/**
 * Where the marks of an overview lead. The page passes the links, so a picture never knows a
 * route, a drawer or a tool's address. A link that is left out leaves its mark as plain text.
 */
export interface OverviewLinks {
	/** The rows behind a number or a mark, by the query that made it: `state=open&place=…`, `from=2026-12-21&to=2026-12-28`. */
	listLink?: (query: string) => ReactElement | undefined;
	placeLink?: (key: string) => ReactElement | undefined;
	personLink?: (key: string) => ReactElement | undefined;
	/** A piece of work, and the part of it a mark points to: a line, a message, a passage. */
	itemLink?: (id: string, at?: string) => ReactElement | undefined;
	/** The problems behind a number of the review results, by the query of the problems read: `practice=…&place=…&state=open`. */
	problemsLink?: (query: string) => ReactElement | undefined;
	/** All repositories, or channels, or another kind of one tool, by the query of the places read: `tool=github&kind=scm.repository`. */
	placesLink?: (query: string) => ReactElement | undefined;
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

/** One counted fact in a tool's own words: "9 pull requests merged". */
export interface OverviewFact {
	key: string;
	count: number;
	/** What was counted, after the number: `{ one: "pull request merged", many: "pull requests merged" }`. */
	noun: Noun;
	/** The tool whose word this is. */
	provider?: string;
	/** The kind of thing, for its icon: `scm.pull_request`. */
	kind?: string;
	query?: string;
}

/** The titles of a tool's review sections, as its declaration gives them (`reviewSections`). */
export interface ReviewSectionTitles {
	/** "Review requests" */
	requests: string;
	/** "Changes requested" */
	changes: string;
	/** "Failing checks", "Failed pipelines" */
	failed: string;
}

/** Something that waits for the reader, under the title of its section in the tool. */
export interface OverviewAttention {
	key: string;
	/** The title of the section, from the tool's declaration: "Review requests", "Failing checks". */
	label: string;
	count: number;
	/** The read gave only its first page, so there are more than `count`. */
	more?: boolean;
	/** When the oldest of them was opened. */
	oldest?: Date;
	provider?: string;
	kind?: string;
	query: string;
}

export interface OverviewSince {
	/** From when the facts count: "Since Friday, 17:40". */
	label: string;
	facts: readonly OverviewFact[];
}

/** One open piece of work in a lane, with what its tool needs to draw it. */
export interface OverviewLaneItem extends WaitingItem {
	reference: ProviderReference;
	work?: WorkItem;
}

export interface OverviewLane extends Omit<WaitingLane, "items"> {
	items: readonly OverviewLaneItem[];
	query: string;
	/** The tool of the lane, for its mark, where the lane has no icon of its own. */
	provider?: string;
}

/** The open work of one kind of one tool, by its state there and by how long it is open. */
export interface OverviewOpenWork {
	key: string;
	/** "Open pull requests", "Open merge requests". */
	title: string;
	provider: string;
	/**
	 * One lane per state, in the tool's words: Review requested, No review requested, Changes
	 * requested, Approved, Checks failing (GitLab: Pipeline failed), Draft. Every open request is
	 * in exactly one lane, so the lanes add up to what is open.
	 */
	lanes: readonly OverviewLane[];
	/** What the axis measures: "Open for". */
	axis: string;
	/** The filter of the list of all of them, behind "Show all". */
	query?: string;
}

/**
 * The open requests that wait for a review, by how long. It is about the requests, never about a
 * person: no lane, no row and no number names a reviewer.
 */
export interface OverviewWaitingForReview {
	/** One lane per tool, under the tool's own word for its requests: "Pull requests", "Merge requests". */
	lanes: readonly OverviewLane[];
	/** What the axis measures: "Open for". */
	axis: string;
	/** The filter of the list of all of them, behind "Show all". */
	query: string;
}

/** One step on the way to the merge, by its standard name: "Time to first review". */
export interface OverviewFlowStep {
	key: string;
	label: string;
	/** How many took this step in the period. */
	count: number;
	/** The median in milliseconds with the middle 50% around it, and the median of the previous period. Left out when too few took the step. */
	typical?: { q1: number; median: number; q3: number; before?: number };
	/** The work of the period that took this step, longest first. */
	query?: string;
}

/** How long one kind of work of one tool takes to merge. Two tools are two flows, never one sum. */
export interface OverviewFlow {
	key: string;
	/** What merges, as its tool names it: "Pull requests", "Merge requests". */
	title: string;
	noun: Noun;
	provider: string;
	/** The kind of thing, for its icon: `scm.pull_request`. */
	kind: string;
	/** How many merged in the period and in the previous one. */
	merged: { count: number; before?: number; query: string };
	/** The median time from opened to merged with the middle 50%, and the median of the previous period. Left out when too few merged. */
	total?: { q1: number; median: number; q3: number; before?: number };
	steps: readonly OverviewFlowStep[];
	/** Merged per week, oldest first. The last week is the running one. */
	weeks?: readonly number[];
	/** How many were opened, were in review and merged in the period and in the previous one: "Opened", "In review", "Merged". */
	stages?: readonly { key: string; label: string; count: number; before?: number; query: string }[];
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
	query: string;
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

/** Open problems of one practice, by the repository or project they stand in. */
export interface OverviewPracticeRow {
	key: string;
	name: string;
	/** Open problems now, by the key of an entry in {@link OverviewPractices.places}. */
	open: Readonly<Record<string, number>>;
	/** Open problems now everywhere else. */
	elsewhere: number;
	/** Problems fixed in the period and in the previous one. Left out where no read knows a fix. */
	fixed?: number;
	fixedBefore?: number;
}

/**
 * What the reviews of Hephaestus found, as a picture of the team's work: which practices the
 * open problems are about and where they gather. It names works and never people.
 */
export interface OverviewPractices {
	/** The few repositories or projects where open problems gather, as columns, in the tools' own order. */
	places: readonly { key: string; reference: ProviderReference }[];
	/** The heading of the column for every other place, in the tool's own word: "Other repositories". */
	other: string;
	rows: readonly OverviewPracticeRow[];
	/** The newest open problems, each with the part of the work it points to. */
	newest: readonly {
		key: string;
		practice: string;
		item: OverviewItem;
		/** The part as its tool names it, "SaveFlow.kt:44", and its anchor for the link. */
		part?: { label: string; at: string };
		foundAt: Date;
	}[];
	/** How much of the work of the period was reviewed. Work without a review is still work. */
	reviewed?: { count: number; of: number; noun: Noun };
}

export interface OverviewNewcomer {
	person: UserInfo;
	/** The first recorded contribution. Left out where the read names only its day. */
	first?: OverviewItem;
	at: Date;
}

/** The contributions of one tool by day. Two tools are two calendars: a contribution is counted within one tool. */
export interface OverviewYear {
	key: string;
	provider: string;
	span: DateSpan;
	noun: Noun;
	days: readonly CalendarDay[];
	marks: readonly CalendarMark[];
}

export interface OverviewReleases {
	span: DateSpan;
	milestones: readonly Milestone[];
	/** What is merged and not yet released. */
	next?: { count: number; noun: Noun; since: string; query: string };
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
		span: DateSpan;
	};
	/** What the numbers rest on, when that is not everything or not current. */
	coverage?: OverviewCoverage;
	/** What waits for the reader. */
	attention?: readonly OverviewAttention[];
	since?: OverviewSince;
	/** Waiting for review: the open requests of every tool that wait for a review. */
	waitingForReview?: OverviewWaitingForReview;
	/** Open pull requests, open merge requests: one entry per kind of one tool. */
	openWork?: readonly OverviewOpenWork[];
	/** Review results: what the reviews of Hephaestus found. */
	practices?: OverviewPractices;
	/** Time to merge, one entry per kind of one tool. */
	flows?: readonly OverviewFlow[];
	/** What else was counted in the period and is not in a flow: issues closed, messages, documents. */
	measures?: readonly OverviewMeasure[];
	/** Code reviews, one entry per tool. Two tools never add up. */
	reviewing?: readonly OverviewReviewing[];
	newcomers?: { rows: readonly OverviewNewcomer[]; total?: { count: number; period: string } };
	releases?: OverviewReleases;
	/** "Contributions in the last year", or for a shorter history its true length, and one calendar per tool. */
	years?: { tools: readonly OverviewYear[] };
	/** Repositories, projects, channels, collections, teams: one table per kind that the scope holds. */
	places?: readonly OverviewPlaceTable[];
}
