import type { ReactElement } from "react";

import type { ProviderReference, TimeBucketSize, UserInfo } from "@/api/types.gen";
import type { CalendarDay, CalendarMark } from "@/components/patterns/metrics/ActivityCalendar";
import type { FlowStage, FlowStep } from "@/components/patterns/metrics/FlowStages";
import type { Milestone } from "@/components/patterns/metrics/MilestoneTimeline";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import type { WaitingLane } from "@/components/patterns/metrics/WaitingLanes";

/**
 * Where the marks of an overview lead. The page passes links into its own stack, so a picture
 * never knows a route. A link that is left out leaves its mark as plain text.
 */
export interface OverviewLinks {
	/** The items behind a number or a mark, by the query that made it: `stage=review`, `week=2026-W52`. */
	listLink?: (query: string) => ReactElement | undefined;
	placeLink?: (key: string) => ReactElement | undefined;
	personLink?: (key: string) => ReactElement | undefined;
	itemLink?: (id: string) => ReactElement | undefined;
}

export interface Noun {
	one: string;
	many: string;
}

/** One piece of work, as the tool names it. */
export interface OverviewItem {
	id: string;
	reference: ProviderReference;
}

/** One counted fact of the time the reader was away: "34 merged". */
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
	/** A fact that asks something of the reader stands first and takes the accent. */
	forReader?: boolean;
}

export interface OverviewSince {
	/** From when the facts count: "Since Friday, 19 December" or "In the last 7 days". */
	label: string;
	facts: readonly OverviewFact[];
}

/** One person and the piece of work they last touched. */
export interface OverviewNowRow {
	person: UserInfo;
	/** What they did there, in the tool's word: "reviewed", "opened", "replied in". */
	verb: string;
	item: OverviewItem;
	at: Date;
}

export interface OverviewLane extends WaitingLane {
	query: string;
}

/** How one kind of work of one tool moves. Two tools are two flows, never one sum. */
export interface OverviewFlow {
	key: string;
	/** What moves, as its tool names it: "Pull requests", "Merge requests". */
	title: string;
	noun: Noun;
	provider: string;
	/** The kind of thing, for its icon: `scm.pull_request`. */
	kind: string;
	stages: readonly (FlowStage & { query?: string })[];
	steps: readonly (FlowStep & { query?: string; waitingQuery?: string })[];
	/** The last stage per week, oldest first, for the shape of twelve weeks beside its number. */
	trend?: { label: string; weeks: readonly number[] };
}

/** One measure of one tool over the period, in that tool's own words. Never a sum across tools. */
export interface OverviewMeasure {
	key: string;
	provider: string;
	/** "Pull requests merged", "Threads", "Documents revised". */
	label: string;
	kind: string;
	total: number;
	/** The same count in the period before. */
	previous?: number;
	bucket: TimeBucketSize;
	/** Oldest first, by start in milliseconds. `null` is a bucket the server withholds. */
	buckets: readonly { start: number; count: number | null }[];
	query: string;
}

/** One place of a tool: a repository, a project, a channel, a collection. */
export interface OverviewPlace {
	key: string;
	reference: ProviderReference;
	/** How deep it sits in the tool's own nesting, 0 for an organization, a group or a workspace. */
	depth: number;
	/** Events per week, oldest first. Empty for a place that only groups others. */
	weeks: readonly number[];
	/** Open pieces of work. Left out for a place whose items have no open state, such as a channel. */
	open?: number;
	waiting: number;
	/** How many people were active there in the period, and the latest few. */
	peopleCount: number;
	people: readonly UserInfo[];
	lastEventAt?: Date;
	/** What we see of it, when that is not everything: "History since March". */
	coverage?: string;
}

export interface OverviewPlaces {
	rows: readonly OverviewPlace[];
	/** Places without an event for longer than the quiet time, which the table folds away. */
	quiet: { count: number; days: number; query: string };
}

/** Reviewing as a fact about the team. It names no reviewer. */
export interface OverviewReviewing {
	noun: Noun;
	merged: { byPeople: number; byAutomationOnly: number; unreviewed: number };
	reviews: number;
	reviewers: number;
	/** How few people gave half of the reviews. */
	halfBy: number;
	verdicts: { approved: number; changesRequested: number; commented: number };
}

export interface OverviewNewcomer {
	person: UserInfo;
	first: OverviewItem;
	at: Date;
}

export interface OverviewYear {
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

/**
 * Everything an overview shows for one scope: a workspace, or one place in it. A part that the
 * scope does not have is left out, and its section with it: a channel has no flow of reviews.
 */
export interface WorkOverviewData {
	period: {
		/** "the last 30 days" */
		label: string;
		/** "the 30 days before" */
		previous: string;
		span: DateSpan;
	};
	since?: OverviewSince;
	now?: readonly OverviewNowRow[];
	waiting?: { lanes: readonly OverviewLane[]; axis: string };
	flows?: readonly OverviewFlow[];
	pace?: readonly OverviewMeasure[];
	places?: OverviewPlaces;
	reviewing?: OverviewReviewing;
	newcomers?: { rows: readonly OverviewNewcomer[]; thisYear: number };
	year?: OverviewYear;
	releases?: OverviewReleases;
}
