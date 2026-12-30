import type { CheckState, IssueState, ReviewDecision, ReviewerState } from "@/api/types.gen";

export type Tool = "GITHUB" | "GITLAB" | "SLACK" | "OUTLINE" | "FIGMA";
export const TOOLS = [
	"GITHUB",
	"GITLAB",
	"SLACK",
	"OUTLINE",
	"FIGMA",
] as const satisfies readonly Tool[];
export type WorldSize = "small" | "normal" | "large";

export type Role =
	| "maintainer"
	| "core"
	| "regular"
	| "occasional"
	| "newcomer"
	| "tutor"
	| "student"
	| "bot"
	| "automation";

export const WORLD_SEED = 20_260_815;
/** A Wednesday morning in the 26th week. A story that needs "today" passes its own clock. */
/** A Monday morning. */
export const WORLD_NOW = new Date("2027-02-08T08:10:00Z");
export const WORLD_WEEKS = 26;
export const LAST_WEEK = WORLD_WEEKS - 1;

export const HOUR = 3_600_000;
export const DAY = 24 * HOUR;
export const WEEK = 7 * DAY;

export interface WorldPlace {
	id: string;
	tool: Tool;
	kind: string;
	noun: { one: string; many: string };
	parentId?: string;
	name: string;
	/** The full path in the tool, such as `tidewater-project/tidewater`. */
	path: string;
	description?: string;
	isPrivate: boolean;
	isArchived: boolean;
	/** False: the reader may not open it in the tool. It exists, and its content stays closed. */
	readable: boolean;
	/** The share of its tool's work that lands here. 0: nothing in these 26 weeks. */
	weight: number;
	memberIds: number[];
	/** The repositories that a team reaches. */
	repositoryIds: string[];
}

export interface WorldPerson {
	id: number;
	name?: string;
	role: Role;
	kind: "PERSON" | "BOT" | "AUTOMATION";
	/** The handle in each tool where this person has an account. */
	handles: Partial<Record<Tool, string>>;
	hasAvatar: boolean;
	/** The first and last week (0 to 25) with work. */
	activeFrom: number;
	activeTo: number;
	/** Weeks away, both included. Requests to this person wait. */
	away?: readonly [number, number];
	weight: number;
	/** Whether the person chose to be shown to visitors. Most were never asked. */
	shown: "YES" | "NO" | "NOT_ASKED";
	/** Not a member of the organization: a contributor from outside. */
	outside: boolean;
	/** The course team, for a student. */
	teamPlaceId?: string;
}

export type WorldItemKind =
	| "scm.pull_request"
	| "scm.issue"
	| "chat.thread"
	| "docs.document"
	| "design.board";

export type WorldLinkKind = "CLOSES" | "MENTIONS" | "DISCUSSED_IN" | "DESCRIBED_IN" | "PLANNED_ON";

/** The exact place of a mention in a piece of work. `id` is the id of that part in the detail of the work. */
export interface WorldSpot {
	part: "DESCRIPTION" | "COMMENT" | "MESSAGE" | "PASSAGE";
	id: string;
	text: string;
	at: Date;
	authorId?: number;
}
export interface WorldLinkTo {
	kind: WorldLinkKind;
	itemId: string;
	/** Where this work names the other one. */
	from?: WorldSpot;
	/** Where the other work names this one. */
	to?: WorldSpot;
}
/** Who reads the world. A visitor is nobody: no person, no account. */
export type WorldViewer = { kind: "MEMBER" | "ADMIN"; personId: number } | { kind: "VISITOR" };

export interface WorldReviewer {
	personId: number;
	state: ReviewerState;
	/** When the review was asked for. A request that still waits is counted from here. */
	requestedAt: Date;
	requestedById?: number;
}

export interface WorldItem {
	id: string;
	/** A number that is unique in the world, for the reads that identify work by a number. */
	sequence: number;
	tool: Tool;
	kind: WorldItemKind;
	placeId: string;
	/** The number in its repository or project. */
	number?: number;
	title: string;
	/** The state in the words of the tool: OPEN, MERGED, CLOSED, PUBLISHED, DRAFT, ACTIVE. */
	state: string;
	scmState?: IssueState;
	isDraft: boolean;
	authorId?: number;
	createdAt: Date;
	updatedAt: Date;
	closedAt?: Date;
	labels: string[];
	assigneeIds: number[];
	reviewers: WorldReviewer[];
	milestone?: string;
	requestedTeamIds: string[];
	reviewDecision?: ReviewDecision;
	checks?: CheckState;
	checkRunCount: number;
	additions: number;
	deletions: number;
	changedFiles: number;
	/** Commits of a change, revisions of a document. */
	commits: number;
	branch?: string;
	/** Comments, replies or sticky notes, whatever the tool counts. */
	commentCount: number;
	reviewCount: number;
	participantIds: number[];
	hasBody: boolean;
	/** False: the reader may not open it in the tool. */
	readable: boolean;
	links: WorldLinkTo[];
}

export interface WorldEvent {
	itemId: string;
	actorId?: number;
	kind: string;
	at: Date;
	/** What was written, where a journey reads it. Every other text comes from the detail of the work. */
	text?: string;
}

export interface WorldMoment {
	kind: "newcomers" | "course-start" | "deadline" | "release" | "holiday" | "incident" | "away";
	label: string;
	fromWeek: number;
	toWeek: number;
}

/** People that a story asks for by what they are. */
export interface WorldCast {
	maintainer: number;
	newcomer: number;
	away: number;
	left: number;
	dependencyBot: number;
	reviewBot: number;
	oneToolOnly: number;
	longName: number;
	noName: number;
	student: number;
	/** The signed-in developer on Monday morning: two requests wait, and their own pull request has one open point. */
	mondayReader: number;
	/** The lead of `picks.weeklyTeam`, and a member with three open things in it. */
	weeklyLead: number;
	weeklyMember: number;
	/** A reviewer with ten requests that wait. */
	busyReviewer: number;
	/** A contributor from outside the organization. */
	outsider: number;
}

/** Work that a story asks for by what it is. */
export interface WorldPicks {
	hugePullRequest: string;
	oldestOpenPullRequest: string;
	waitingForAwayReviewer: string;
	incidentThread: string;
	postmortem: string;
	releaseChecklist: string;
	retroBoard: string;
	closedToReader: string;
	longestTitle: string;
	/** The developer's own open pull request, with one open point of practice feedback. */
	feedbackPullRequest: string;
	/** A question in Slack that became an issue, a pull request and a recorded decision. */
	decisionThread: string;
	decisionDocument: string;
	/** A pull request of somebody from outside that nobody answered. */
	firstAnswerWaiting: string;
	/** The place of the course team that merged nothing for two weeks. */
	quietTeam: string;
	/** The place of the team that a lead looks at before the weekly meeting. */
	weeklyTeam: string;
	/** The request to the reader that starts a chain: it closes an issue, decided in a thread, written down in a passage. */
	mondayPullRequest: string;
	/** The other request to the reader. Hephaestus said nothing about it. */
	mondaySecondPullRequest: string;
	mondayIssue: string;
	mondayThread: string;
	/** The document with the passage. */
	mondayPassage: string;
}

export interface WorldRelease {
	tag: string;
	placeId: string;
	publishedAt: Date;
	authorId?: number;
	isPrerelease: boolean;
	/** The merged pull requests that went in since the release before. */
	itemIds: string[];
}

export interface WorldMilestone {
	title: string;
	placeId: string;
	state: "OPEN" | "CLOSED";
	dueOn?: Date;
	openCount: number;
	closedCount: number;
}

export interface World {
	seed: number;
	size: WorldSize;
	now: Date;
	from: Date;
	/** The Monday, 00:00 UTC, of each of the 26 weeks. The last week is not over. */
	weekStarts: Date[];
	workspace: { slug: string; displayName: string };
	calendar: WorldMoment[];
	places: WorldPlace[];
	people: WorldPerson[];
	/** Most recently updated first. */
	items: WorldItem[];
	/** Oldest first. */
	events: WorldEvent[];
	/** Newest first. */
	releases: WorldRelease[];
	milestones: WorldMilestone[];
	/** When the reader opened Hephaestus, the oldest first: the last five times. */
	visits: Date[];
	/** Whose world this is. `seenBy` gives the world of another viewer. */
	viewer: WorldViewer;
	cast: WorldCast;
	picks: WorldPicks;
}

export interface WorldOptions {
	seed?: number;
	now?: Date;
	size?: WorldSize;
}

export function need<T>(value: T | undefined, what: string): T {
	if (value === undefined) {
		throw new Error(`The story world has no ${what}.`);
	}
	return value;
}
