import type { CheckState, ReviewerState } from "@/api/types.gen";

import { isActive } from "./world-people";
import type { WorldPlaces } from "./world-places";
import type { Random } from "./world-random";
import {
	LABELS,
	issueTitle,
	mergeRequestTitle,
	pullRequestTitle,
	studentIssueTitle,
} from "./world-text";
import {
	DAY,
	HOUR,
	LAST_WEEK,
	need,
	type Tool,
	WEEK,
	type WorldEvent,
	type WorldItem,
	type WorldItemKind,
	type WorldPerson,
	type WorldPlace,
} from "./world-types";

/** The world while it is built. */
export interface Draft {
	seed: number;
	now: number;
	from: number;
	weekStarts: Date[];
	scale: number;
	places: WorldPlaces;
	people: WorldPerson[];
	items: WorldItem[];
	events: WorldEvent[];
	numbers: Map<string, number>;
	root: Random;
	bots: { dependency: WorldPerson; review: WorldPerson; ci?: WorldPerson; release?: WorldPerson };
}

const DAY_LOAD = [1, 0.97, 0.92, 0.88, 0.75, 0.22, 0.18];
const HOUR_LOAD = [
	0.2, 0.12, 0.08, 0.05, 0.05, 0.08, 0.2, 0.5, 0.9, 1.1, 1.2, 1.1, 0.9, 1.2, 1.3, 1.3, 1.1, 0.9,
	0.8, 0.8, 0.8, 0.7, 0.5, 0.3,
];
const DAYS = DAY_LOAD.map((_, index) => index);
const HOURS = HOUR_LOAD.map((_, index) => index);

export const weekStart = (draft: Draft, week: number): number =>
	need(draft.weekStarts[week], `week ${week}`).getTime();
export const weekOf = (draft: Draft, at: number): number =>
	Math.max(0, Math.min(LAST_WEEK, Math.floor((at - draft.from) / WEEK)));
const placeOf = (draft: Draft, id: string): WorldPlace =>
	need(draft.places.byId.get(id), `place ${id}`);
export const placesOf = (draft: Draft, tool: Tool, kind: string): WorldPlace[] =>
	draft.places.places.filter(
		(place) => place.tool === tool && place.kind === kind && place.weight > 0,
	);

/** How many of something a week gets: the rate with its fraction decided by chance. */
export function countFor(random: Random, rate: number): number {
	const whole = Math.floor(rate);
	return whole + (random.chance(rate - whole) ? 1 : 0);
}

/** A moment in a week: people work by day and little at the weekend, a bot runs at night. */
export function momentIn(draft: Draft, random: Random, week: number, bot = false): number {
	const day = bot
		? random.pick([0, 0, 0, 1, 3])
		: random.weighted(DAYS, (value) => DAY_LOAD[value] ?? 0);
	const hour = bot
		? random.pick([3, 4, 5])
		: random.weighted(HOURS, (value) => HOUR_LOAD[value] ?? 0);
	const start = weekStart(draft, week);
	const at = start + day * DAY + hour * HOUR + random.int(0, 3599) * 1000;
	// The last week is not over: what would lie ahead happened earlier in this week instead.
	return at <= draft.now ? at : start + Math.floor(random.next() * (draft.now - start));
}

export function emit(
	draft: Draft,
	item: WorldItem,
	kind: string,
	at: number,
	actorId?: number,
	text?: string,
): void {
	if (at > draft.now) {
		return;
	}
	draft.events.push({ itemId: item.id, actorId, kind, at: new Date(at), text });
	if (at > item.updatedAt.getTime()) {
		item.updatedAt = new Date(at);
	}
	if (actorId !== undefined && !item.participantIds.includes(actorId)) {
		item.participantIds.push(actorId);
	}
}

interface NewItem {
	tool: Tool;
	kind: WorldItemKind;
	placeId: string;
	title: string;
	at: number;
	authorId?: number;
	state?: string;
	hasBody?: boolean;
}

export function newItem(draft: Draft, start: NewItem): WorldItem {
	const sequence = draft.items.length + 1;
	const item: WorldItem = {
		// A decimal string, as the API identifies work.
		id: String(sequence),
		sequence,
		tool: start.tool,
		kind: start.kind,
		placeId: start.placeId,
		title: start.title,
		state: start.state ?? "OPEN",
		isDraft: false,
		authorId: start.authorId,
		createdAt: new Date(start.at),
		updatedAt: new Date(start.at),
		labels: [],
		assigneeIds: [],
		reviewers: [],
		requestedTeamIds: [],
		checkRunCount: 0,
		additions: 0,
		deletions: 0,
		changedFiles: 0,
		commits: 0,
		commentCount: 0,
		reviewCount: 0,
		participantIds: start.authorId === undefined ? [] : [start.authorId],
		hasBody: start.hasBody ?? true,
		readable: placeOf(draft, start.placeId).readable,
		links: [],
	};
	draft.items.push(item);
	return item;
}

/** The next number in a repository. Each repository starts at its own number, as an older one does. */
function nextNumber(draft: Draft, placeId: string): number {
	const last =
		draft.numbers.get(placeId) ??
		Math.floor(draft.root.fork(`numbers:${placeId}`).logNormal(300, 1.2));
	draft.numbers.set(placeId, last + 1);
	return last + 1;
}

/** Nearly half of the work has no label; the rest has two or three, a few have many. */
function labelsFor(random: Random): string[] {
	if (random.chance(0.46)) {
		return [];
	}
	const count = Math.min(LABELS.length, Math.max(1, Math.round(random.logNormal(2, 0.6))));
	const chosen = new Set<string>();
	while (chosen.size < count) {
		chosen.add(random.pick(LABELS).name);
	}
	return [...chosen];
}

/** Who opens work in a week. A newcomer starts with little and does more each week. */
export function authorFor(
	random: Random,
	week: number,
	pool: readonly WorldPerson[],
): WorldPerson | undefined {
	const active = pool.filter((person) => isActive(person, week));
	if (active.length === 0) {
		return undefined;
	}
	return random.weighted(
		active,
		(person) =>
			person.weight *
			(person.role === "newcomer" ? Math.min(2, 0.3 + (week - person.activeFrom) * 0.15) : 1),
	);
}

type Fate = "merged" | "closed" | "open";

interface ChangeOptions {
	tool: "GITHUB" | "GITLAB";
	placeId: string;
	author?: WorldPerson;
	at: number;
	title: string;
	reviewerPool: readonly WorldPerson[];
	student?: boolean;
	/** Fixed values for the pieces of work that a story asks for. */
	fate?: Fate;
	hoursOpen?: number;
	rounds?: number;
	reviewers?: number;
	lines?: number;
}

interface Course {
	fate: Fate;
	end: number;
	finished: boolean;
	/** The end of the work, or now while it is open. */
	until: number;
	bot: boolean;
	student: boolean;
}

const slugOf = (text: string, length: number) =>
	text
		.toLowerCase()
		.replaceAll(/[^a-z0-9]+/gu, "-")
		.slice(0, length);

function branchOf(random: Random, options: ChangeOptions, bot: boolean): string {
	if (bot) {
		return `depbot/${slugOf(options.title, 60)}`;
	}
	const prefix = random.pick([
		"feature",
		"fix",
		"chore",
		options.author?.handles[options.tool] ?? "patch",
	]);
	return `${prefix}/${slugOf(options.title, random.int(12, 48))}`;
}

function medianHoursOpen(course: { bot: boolean; student: boolean }): number {
	if (course.bot) {
		return 30;
	}
	return course.student ? 9 : 14;
}

/** Most changes merge within a day, one in ten takes a week, a few never end. */
function courseOf(draft: Draft, random: Random, options: ChangeOptions): Course {
	const bot = options.author !== undefined && options.author.kind !== "PERSON";
	const student = options.student === true;
	const fate =
		options.fate ??
		random.byRoll<Fate>(
			[
				[bot ? 0.6 : 0.78, "merged"],
				[0.95, "closed"],
			],
			"open",
		);
	const hours =
		options.hoursOpen ??
		random.logNormal(medianHoursOpen({ bot, student }), 1.7) * (fate === "closed" ? 2.5 : 1);
	const end = options.at + hours * HOUR;
	const finished = fate !== "open" && end <= draft.now;
	return { fate, end, finished, until: finished ? end : draft.now, bot, student };
}

/** Half of the size is in a tenth of the changes: a median of some 180 lines, a tail of thousands. */
function openChange(
	draft: Draft,
	random: Random,
	options: ChangeOptions,
	course: Course,
): WorldItem {
	const { author } = options;
	const item = newItem(draft, {
		tool: options.tool,
		kind: options.tool === "GITLAB" ? "gitlab.merge_request" : "github.pull_request",
		placeId: options.placeId,
		title: options.title,
		at: options.at,
		authorId: author?.id,
	});
	item.number = nextNumber(draft, options.placeId);
	if (course.bot) {
		item.labels = ["dependencies"];
	} else if (course.student) {
		item.labels = random.chance(0.8) ? [] : ["bug"];
	} else {
		item.labels = labelsFor(random);
	}
	item.hasBody = random.chance(course.student ? 0.45 : 0.96);
	const lines =
		options.lines ??
		Math.max(1, Math.round(random.logNormal(course.bot ? 12 : 180, course.bot ? 0.9 : 1.6)));
	item.additions = Math.round(lines * (0.45 + random.next() * 0.5));
	item.deletions = lines - item.additions;
	item.changedFiles = Math.max(1, Math.round(random.logNormal(Math.max(1, lines / 36), 0.9)));
	item.commits = Math.max(1, Math.round(random.logNormal(course.student ? 6 : 2, 0.9)));
	item.branch = branchOf(random, options, course.bot);
	if (author !== undefined && random.chance(course.student ? 0.5 : 0.61)) {
		item.assigneeIds = [author.id];
	}
	emit(draft, item, "PULL_REQUEST_OPENED", options.at, author?.id);
	return item;
}

/** The review bot answers within minutes, on about half of the changes of people. */
function assistantReview(draft: Draft, random: Random, item: WorldItem, course: Course): void {
	if (course.student || !random.chance(course.bot ? 0.2 : 0.55)) {
		return;
	}
	const at = item.createdAt.getTime() + random.int(2, 14) * 60_000;
	if (at >= course.until) {
		return;
	}
	const reviewer = draft.bots.review;
	emit(draft, item, "REVIEW_COMMENTED", at, reviewer.id);
	const notes = Math.round(random.logNormal(1.5, 1));
	for (let index = 0; index < notes; index += 1) {
		emit(draft, item, "CODE_COMMENTED", at + index * 1000, reviewer.id);
	}
	item.reviewCount += 1;
	item.commentCount += notes;
	item.reviewers.push({ personId: reviewer.id, state: "COMMENTED", requestedAt: item.createdAt });
}

function reviewerCount(
	random: Random,
	options: ChangeOptions,
	available: number,
	bot: boolean,
): number {
	if (options.reviewers !== undefined) {
		return Math.min(available, options.reviewers);
	}
	// Three in ten changes of people get no review of a person.
	if (available === 0 || random.chance(bot ? 0.6 : 0.3)) {
		return 0;
	}
	return Math.min(available, 6, 1 + Math.floor(random.logNormal(0.6, 0.9)));
}

function chooseReviewers(
	draft: Draft,
	random: Random,
	options: ChangeOptions,
	bot: boolean,
): WorldPerson[] {
	const week = weekOf(draft, options.at);
	const candidates = options.reviewerPool.filter(
		(person) =>
			person.id !== options.author?.id && person.activeFrom <= week && person.activeTo >= week,
	);
	const count = reviewerCount(random, options, candidates.length, bot);
	const chosen: WorldPerson[] = [];
	while (chosen.length < count) {
		const candidate = random.weighted(candidates, (person) =>
			chosen.includes(person) ? 0 : person.weight,
		);
		if (chosen.includes(candidate)) {
			break;
		}
		chosen.push(candidate);
	}
	return chosen;
}

const REVIEW_STATE: Record<string, ReviewerState> = {
	REVIEW_APPROVED: "APPROVED",
	REVIEW_CHANGES_REQUESTED: "CHANGES_REQUESTED",
	REVIEW_COMMENTED: "COMMENTED",
};

function roundKind(random: Random, last: boolean, merged: boolean): string {
	if (last && merged && random.chance(0.85)) {
		return "REVIEW_APPROVED";
	}
	return random.byRoll(
		[
			[0.3, "REVIEW_CHANGES_REQUESTED"],
			[0.65, "REVIEW_COMMENTED"],
		],
		"REVIEW_APPROVED",
	);
}

/** The notes of one review in the code, and the answers of the author to half of them. */
function codeNotes(
	draft: Draft,
	random: Random,
	item: WorldItem,
	at: number,
	reviewerId: number,
	until: number,
): void {
	const notes = Math.max(1, Math.round(random.logNormal(2, 1)));
	for (let index = 0; index < notes; index += 1) {
		emit(draft, item, "CODE_COMMENTED", at + index * 1000, reviewerId);
		if (item.authorId !== undefined && random.chance(0.5)) {
			emit(
				draft,
				item,
				"CODE_COMMENTED",
				Math.min(until, at + random.logNormal(2, 1) * HOUR),
				item.authorId,
			);
			item.commentCount += 1;
		}
	}
	item.commentCount += notes;
}

/**
 * One reviewer's rounds. The first answer comes after a median of three hours, one in ten after
 * more than a day. A reviewer who is away does not answer: the request waits.
 */
function reviewBy(
	draft: Draft,
	random: Random,
	item: WorldItem,
	reviewer: WorldPerson,
	course: Course,
	rounds: number,
): ReviewerState {
	let cursor = item.createdAt.getTime() + random.logNormal(3, 1.8) * HOUR;
	let state: ReviewerState = "REQUESTED";
	for (let round = 0; round < rounds; round += 1) {
		if (cursor >= course.until || !isActive(reviewer, weekOf(draft, cursor))) {
			break;
		}
		const kind = roundKind(random, round === rounds - 1, course.fate === "merged");
		emit(draft, item, kind, cursor, reviewer.id);
		item.reviewCount += 1;
		state = REVIEW_STATE[kind] ?? "COMMENTED";
		if (state !== "APPROVED") {
			codeNotes(draft, random, item, cursor, reviewer.id, course.until);
		}
		cursor += random.logNormal(6, 1.4) * HOUR;
	}
	item.reviewers.push({
		personId: reviewer.id,
		state,
		requestedAt: new Date(
			Math.min(draft.now, item.createdAt.getTime() + random.int(1, 40) * 60_000),
		),
		requestedById: item.authorId,
	});
	return state;
}

/** Comments under the change. On GitHub nearly half of them come from the build. */
function talk(
	draft: Draft,
	random: Random,
	item: WorldItem,
	options: ChangeOptions,
	course: Course,
	firstReviewer?: WorldPerson,
): void {
	const count = Math.floor(random.logNormal(course.bot ? 0.4 : 1.2, 1.1));
	const start = item.createdAt.getTime();
	for (let index = 0; index < count; index += 1) {
		const build = options.tool === "GITHUB" && random.chance(0.45) ? draft.bots.ci : undefined;
		const person = random.chance(0.5) ? options.author : (firstReviewer ?? options.author);
		emit(
			draft,
			item,
			"COMMENTED",
			start + random.next() * (course.until - start),
			(build ?? person)?.id,
		);
	}
	item.commentCount += count;
}

function checksOf(random: Random, course: Course): CheckState | undefined {
	const roll = random.next();
	if (roll < 0.17) {
		return undefined;
	}
	if (roll < 0.85 || course.fate === "merged") {
		return "SUCCESS";
	}
	return course.finished || roll < 0.98 ? "FAILURE" : "PENDING";
}

function checkRunsOf(random: Random, item: WorldItem): number {
	if (item.checks === undefined) {
		return 0;
	}
	return item.tool === "GITLAB" ? random.int(2, 5) : random.int(3, 18);
}

function decisionOf(random: Random, states: readonly ReviewerState[]): WorldItem["reviewDecision"] {
	if (states.includes("CHANGES_REQUESTED")) {
		return "CHANGES_REQUESTED";
	}
	if (states.includes("APPROVED")) {
		return "APPROVED";
	}
	return random.chance(0.6) ? "REVIEW_REQUIRED" : undefined;
}

function finish(
	draft: Draft,
	random: Random,
	item: WorldItem,
	course: Course,
	firstReviewer?: WorldPerson,
): void {
	const merged = course.fate === "merged";
	item.state = merged ? "MERGED" : "CLOSED";
	item.scmState = merged ? "MERGED" : "CLOSED";
	item.closedAt = new Date(course.end);
	const byReviewer = merged && firstReviewer !== undefined && random.chance(0.4);
	emit(
		draft,
		item,
		merged ? "PULL_REQUEST_MERGED" : "PULL_REQUEST_CLOSED",
		course.end,
		byReviewer ? firstReviewer.id : item.authorId,
	);
}

function keepOpen(draft: Draft, random: Random, item: WorldItem, course: Course): void {
	item.scmState = "OPEN";
	item.isDraft = random.chance(course.student ? 0.3 : 0.08);
	if (item.isDraft && item.tool === "GITLAB" && !item.title.startsWith("Draft:")) {
		item.title = `Draft: ${item.title}`;
	}
	if (item.tool === "GITHUB" && random.chance(0.15)) {
		item.requestedTeamIds = [random.pick(["gh:a@maintainers", "gh:a@ingest", "gh:a@ui"])].filter(
			(id) => draft.places.byId.has(id),
		);
	}
}

/** A pull request or merge request with its reviews, comments, checks and end. */
export function addChange(draft: Draft, random: Random, options: ChangeOptions): WorldItem {
	const course = courseOf(draft, random, options);
	const item = openChange(draft, random, options, course);
	assistantReview(draft, random, item, course);
	const chosen = chooseReviewers(draft, random, options, course.bot);
	const rounds = options.rounds ?? 1 + Math.floor(random.logNormal(0.5, 1));
	const states = chosen.map((reviewer) => reviewBy(draft, random, item, reviewer, course, rounds));
	talk(draft, random, item, options, course, chosen[0]);
	item.reviewDecision = decisionOf(random, states);
	item.checks = checksOf(random, course);
	item.checkRunCount = checkRunsOf(random, item);
	if (course.finished) {
		finish(draft, random, item, course, chosen[0]);
	} else {
		keepOpen(draft, random, item, course);
	}
	return item;
}

interface IssueOptions {
	tool: "GITHUB" | "GITLAB";
	placeId: string;
	title: string;
	at: number;
	author?: WorldPerson;
	/** Who answers, takes and closes it. */
	pool: readonly WorldPerson[];
	staysOpen?: boolean;
}

/** An issue. Most have no assignee, nearly half get no answer, and a quarter stay open. */
export function addIssue(draft: Draft, random: Random, options: IssueOptions): WorldItem {
	const { pool, author, at } = options;
	const item = newItem(draft, {
		tool: options.tool,
		kind: options.tool === "GITLAB" ? "gitlab.work_item" : "github.issue",
		placeId: options.placeId,
		title: options.title,
		at,
		authorId: author?.id,
	});
	const somebody = () =>
		pool.length > 0 ? random.weighted(pool, (person) => person.weight).id : author?.id;
	item.number = nextNumber(draft, options.placeId);
	item.labels = labelsFor(random);
	item.hasBody = random.chance(0.96);
	if (pool.length > 0 && random.chance(0.17)) {
		item.assigneeIds = [random.weighted(pool, (person) => person.weight).id];
	}
	emit(draft, item, "ISSUE_OPENED", at, author?.id);
	const answers =
		pool.length === 0 || random.chance(0.45)
			? 0
			: Math.max(1, Math.round(random.logNormal(2, 1.1)));
	const end = at + random.logNormal(9 * 24, 1.8) * HOUR;
	const closed = options.staysOpen !== true && random.chance(0.72) && end <= draft.now;
	const until = closed ? end : draft.now;
	for (let index = 0; index < answers; index += 1) {
		emit(
			draft,
			item,
			"COMMENTED",
			at + random.next() ** 2 * (until - at),
			random.chance(0.35) ? author?.id : somebody(),
		);
	}
	item.commentCount = answers;
	item.scmState = closed ? "CLOSED" : "OPEN";
	if (closed) {
		item.state = "CLOSED";
		item.closedAt = new Date(end);
		emit(draft, item, "ISSUE_CLOSED", end, somebody());
	}
	return item;
}

export interface GitHubCast {
	repositories: WorldPlace[];
	authors: WorldPerson[];
	reviewers: WorldPerson[];
	maintainers: WorldPerson[];
}

export function gitHubCast(draft: Draft): GitHubCast {
	const people = draft.people.filter(
		(person) =>
			person.kind === "PERSON" && person.handles.GITHUB !== undefined && person.role !== "student",
	);
	const reviewers = people.filter(
		(person) => person.role === "maintainer" || person.role === "core" || person.role === "regular",
	);
	return {
		repositories: placesOf(draft, "GITHUB", "github.repository"),
		authors: people.filter((person) => person.role !== "tutor"),
		reviewers,
		maintainers: reviewers.filter((person) => person.role === "maintainer"),
	};
}

/** Work that was open long before these 26 weeks began, and still is. Half of the open work is this old. */
export function addOldWork(draft: Draft, cast: GitHubCast): void {
	const random = draft.root.fork("old");
	const archived = draft.places.byId.get("gh:b/legacy-importer");
	for (let index = Math.round(34 * Math.sqrt(draft.scale)); index > 0; index -= 1) {
		const inArchive = archived !== undefined && random.chance(0.2);
		const repository = inArchive
			? archived
			: random.weighted(cast.repositories, (entry) => entry.weight);
		const at = draft.from - random.logNormal(30, 1) * WEEK;
		const author = random.chance(0.25) ? undefined : random.pick(cast.authors);
		if (random.chance(0.3)) {
			addChange(draft, random, {
				tool: "GITHUB",
				placeId: repository.id,
				author,
				at,
				title: pullRequestTitle(random, false),
				reviewerPool: [],
				fate: "open",
			});
		} else {
			addIssue(draft, random, {
				tool: "GITHUB",
				placeId: repository.id,
				title: issueTitle(random),
				at,
				author,
				pool: [],
				staysOpen: true,
			});
		}
	}
}

/** One week of people on GitHub. A few items have no author any more. */
export function gitHubWeek(
	draft: Draft,
	random: Random,
	week: number,
	load: number,
	cast: GitHubCast,
): void {
	for (
		let index = countFor(random, 11.5 * load * random.logNormal(1, 0.25));
		index > 0;
		index -= 1
	) {
		const repository = random.weighted(cast.repositories, (entry) => entry.weight);
		const author = random.chance(0.03) ? undefined : authorFor(random, week, cast.authors);
		addChange(draft, random, {
			tool: "GITHUB",
			placeId: repository.id,
			author,
			at: momentIn(draft, random, week),
			title: pullRequestTitle(random, false),
			reviewerPool: cast.reviewers,
		});
	}
	for (let index = countFor(random, 4.6 * load * random.logNormal(1, 0.3)); index > 0; index -= 1) {
		const repository = random.weighted(cast.repositories, (entry) => entry.weight);
		const author = random.chance(0.08) ? undefined : authorFor(random, week, cast.authors);
		addIssue(draft, random, {
			tool: "GITHUB",
			placeId: repository.id,
			title: issueTitle(random),
			at: momentIn(draft, random, week),
			author,
			pool: cast.reviewers,
		});
	}
}

/** The dependency bot opens a batch at night, every second week. It does not rest in the winter break. */
export function dependencyBatch(
	draft: Draft,
	random: Random,
	week: number,
	cast: GitHubCast,
): void {
	if (week % 2 !== 0 && !random.chance(0.3)) {
		return;
	}
	const at = momentIn(draft, random, week, true);
	for (let index = countFor(random, random.int(3, 9) * draft.scale); index > 0; index -= 1) {
		const repository = random.weighted(cast.repositories, (entry) => Math.sqrt(entry.weight));
		addChange(draft, random, {
			tool: "GITHUB",
			placeId: repository.id,
			author: draft.bots.dependency,
			at: at + index * 4000,
			title: pullRequestTitle(random, true),
			reviewerPool: cast.maintainers,
		});
	}
}

function courseLoad(draft: Draft, week: number): number {
	const part = week === LAST_WEEK ? 0.4 : 1;
	if (week === 19 || week === 20) {
		return 0.03 * draft.scale * part;
	}
	// A sprint review every second week.
	return ((week - 9) % 2 === 1 ? 1.9 : 0.6) * draft.scale * part;
}

/** Students merge on the evening before the sprint review. */
function courseMoment(draft: Draft, random: Random, week: number): number {
	if ((week - 9) % 2 === 1 && random.chance(0.6)) {
		return Math.min(
			draft.now,
			weekStart(draft, week) + 3 * DAY + random.int(17, 23) * HOUR + random.int(0, 3599) * 1000,
		);
	}
	return momentIn(draft, random, week);
}

/** The course team that fell silent, or the only one there is. */
export const quietTeamOf = (draft: Draft): string | undefined =>
	draft.places.teamPlaceIds[4] ?? draft.places.teamPlaceIds[0];

/** One week of the course on GitLab: 12 teams, each in its own project. */
export function courseWeek(draft: Draft, random: Random, week: number): void {
	if (week < 9) {
		return;
	}
	const load = courseLoad(draft, week);
	const tutors = draft.people.filter(
		(person) => person.role === "tutor" && person.handles.GITLAB !== undefined,
	);
	for (const teamPlaceId of draft.places.teamPlaceIds) {
		// One team stopped: nothing new in its project in the last three weeks.
		if (week >= 23 && teamPlaceId === quietTeamOf(draft)) {
			continue;
		}
		const team = placeOf(draft, teamPlaceId);
		const members = draft.people.filter((person) => person.teamPlaceId === teamPlaceId);
		for (let index = countFor(random, 0.75 * team.weight * load); index > 0; index -= 1) {
			addChange(draft, random, {
				tool: "GITLAB",
				placeId: teamPlaceId,
				author: authorFor(random, week, members),
				at: courseMoment(draft, random, week),
				title: mergeRequestTitle(random),
				reviewerPool: [...members, ...tutors],
				student: true,
			});
		}
		for (let index = countFor(random, 0.4 * team.weight * load); index > 0; index -= 1) {
			addIssue(draft, random, {
				tool: "GITLAB",
				placeId: teamPlaceId,
				title: studentIssueTitle(random),
				at: momentIn(draft, random, week),
				author: authorFor(random, week, [...members, ...tutors]),
				pool: members,
			});
		}
	}
}
