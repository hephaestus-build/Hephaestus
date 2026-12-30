import { humansOn } from "./world-people";
import type { Random } from "./world-random";
import { BOARD_TITLES, DOCUMENT_TITLES, threadOpener } from "./world-text";
import { DAY, HOUR, type WorldItem, type WorldPerson } from "./world-types";
import {
	authorFor,
	countFor,
	type Draft,
	emit,
	momentIn,
	newItem,
	placesOf,
	weekOf,
} from "./world-work";

const BROKEN_CHECKS = [
	"unit tests",
	"e2e / chromium",
	"docs build",
	"integration tests (postgres 17)",
];

function replyCount(random: Random, byBuild: boolean): number {
	if (byBuild) {
		return random.chance(0.8) ? 0 : random.int(1, 3);
	}
	// Three threads in ten get no answer, most get one to three, a few get twenty.
	return random.chance(0.3) ? 0 : Math.max(1, Math.round(random.logNormal(2.2, 1)));
}

function addThread(draft: Draft, random: Random, week: number): void {
	const channel = random.weighted(placesOf(draft, "SLACK", "chat.channel"), (entry) =>
		entry.id === "sl:course-ws26" && week < 9 ? 0 : entry.weight,
	);
	const byBuild = channel.id === "sl:ci-alerts";
	const inCourse = channel.id === "sl:course-ws26";
	const pool = humansOn(draft.people, "SLACK").filter(
		(person) => (person.role === "student" || person.role === "tutor") === inCourse,
	);
	const author = byBuild ? draft.bots.ci : authorFor(random, week, pool);
	const at = momentIn(draft, random, week, byBuild);
	const title = byBuild
		? `Build failed on main: ${random.pick(BROKEN_CHECKS)}`
		: threadOpener(random);
	const thread = newItem(draft, {
		tool: "SLACK",
		kind: "chat.thread",
		placeId: channel.id,
		title,
		at,
		authorId: author?.id,
		state: "ACTIVE",
		hasBody: false,
	});
	emit(draft, thread, "MESSAGE_POSTED", at, author?.id);
	thread.commentCount = replyCount(random, byBuild);
	let cursor = at;
	for (let reply = 0; reply < thread.commentCount; reply += 1) {
		cursor += random.logNormal(0.4, 1.6) * HOUR;
		emit(draft, thread, "REPLY_POSTED", cursor, authorFor(random, weekOf(draft, cursor), pool)?.id);
	}
}

function documentTitle(random: Random, at: number): string {
	const title = random.pick(DOCUMENT_TITLES);
	return title === "Meeting notes" || title === "Team handbook"
		? `${title} ${new Date(at).toISOString().slice(0, 10)}`
		: title;
}

/** A document: written once, then edited for weeks by a few people. One in five stays a draft. */
function addDocument(draft: Draft, random: Random, week: number): void {
	const collection = random.weighted(placesOf(draft, "OUTLINE", "docs.collection"), (entry) =>
		entry.id.startsWith("ol:course") && week < 8 ? 0 : entry.weight,
	);
	const inCourse = collection.id.startsWith("ol:course");
	const pool = humansOn(draft.people, "OUTLINE").filter((person) =>
		inCourse
			? person.role === "tutor" || person.role === "maintainer"
			: person.role !== "tutor" && person.role !== "occasional",
	);
	const author = authorFor(random, week, pool);
	const at = momentIn(draft, random, week);
	const published = random.chance(0.78);
	const document = newItem(draft, {
		tool: "OUTLINE",
		kind: "docs.document",
		placeId: collection.id,
		title: documentTitle(random, at),
		at,
		authorId: author?.id,
		state: published ? "PUBLISHED" : "DRAFT",
	});
	emit(draft, document, "DOCUMENT_CREATED", at, author?.id);
	document.commits = Math.round(random.logNormal(3, 1.1));
	let cursor = at;
	for (let revision = 0; revision < document.commits; revision += 1) {
		cursor += random.logNormal(30, 1.6) * HOUR;
		emit(
			draft,
			document,
			"DOCUMENT_EDITED",
			cursor,
			random.chance(0.6) ? author?.id : authorFor(random, weekOf(draft, cursor), pool)?.id,
		);
	}
	if (published) {
		emit(draft, document, "DOCUMENT_PUBLISHED", at + random.logNormal(2, 1) * HOUR, author?.id);
	}
	document.commentCount = random.chance(0.6) ? 0 : Math.round(random.logNormal(2, 0.9));
	for (let comment = 0; comment < document.commentCount; comment += 1) {
		emit(
			draft,
			document,
			"DOCUMENT_COMMENTED",
			at + random.next() * (draft.now - at),
			authorFor(random, week, pool)?.id,
		);
	}
}

/** A board of a workshop: most notes land within one hour, then it rests. */
export function addBoard(draft: Draft, random: Random, week: number, title?: string): WorldItem {
	const project = random.weighted(placesOf(draft, "FIGMA", "design.project"), (entry) =>
		entry.id === "fg:course" && week < 9 ? 0 : entry.weight,
	);
	const pool: WorldPerson[] = humansOn(draft.people, "FIGMA").filter(
		(person) => person.role !== "occasional",
	);
	const author = authorFor(random, week, pool);
	const at = momentIn(draft, random, week);
	const board = newItem(draft, {
		tool: "FIGMA",
		kind: "design.board",
		placeId: project.id,
		title: title ?? random.pick(BOARD_TITLES),
		at,
		authorId: author?.id,
		state: "ACTIVE",
		hasBody: false,
	});
	emit(draft, board, "BOARD_CREATED", at, author?.id);
	board.commentCount = Math.round(random.logNormal(18, 0.9));
	for (let sticky = 0; sticky < board.commentCount; sticky += 1) {
		emit(
			draft,
			board,
			"STICKY_ADDED",
			at + random.next() * (random.chance(0.8) ? HOUR : 5 * DAY),
			authorFor(random, week, pool)?.id,
		);
	}
	return board;
}

/** One week of talk, writing and drawing beside the code. */
export function toolsWeek(draft: Draft, random: Random, week: number, load: number): void {
	for (let index = countFor(random, 6.5 * load * random.logNormal(1, 0.3)); index > 0; index -= 1) {
		addThread(draft, random, week);
	}
	for (let index = countFor(random, 1.4 * Math.sqrt(load)); index > 0; index -= 1) {
		addDocument(draft, random, week);
	}
	if (random.chance(0.5 * Math.sqrt(load))) {
		addBoard(draft, random, week);
	}
}
