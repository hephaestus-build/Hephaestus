import { MONDAY_PUSHES, sizeOf } from "./world-code";
import { addSharedDocument, link, type Scene } from "./world-story";
import { DAY, HOUR, need, type WorldItem, type WorldPerson, type WorldSpot } from "./world-types";
import { addChange, addIssue, emit, newItem, placesOf } from "./world-work";

const MINUTE = 60_000;

/** How long before now the reader opened Hephaestus: the last five times, the last on Friday at 17:40. */
export const VISITS_AGO = [
	9 * DAY + 16 * HOUR,
	6 * DAY + 23 * HOUR + 20 * MINUTE,
	4 * DAY + 18 * HOUR + 50 * MINUTE,
	3 * DAY + 23 * HOUR + 5 * MINUTE,
	2 * DAY + 14 * HOUR + 30 * MINUTE,
];

/** Monday morning: two requests wait for the reader, and one of them leads across three tools. */
export interface Monday {
	mondayPullRequest: string;
	mondaySecondPullRequest: string;
	mondayIssue: string;
	mondayThread: string;
	mondayPassage: string;
}

const slackId = (at: number) => (at / 1000).toFixed(6);

function request(
	scene: Scene,
	reader: WorldPerson,
	author: WorldPerson,
	title: string,
	ago: number,
) {
	const { draft, random } = scene;
	const item = addChange(draft, random, {
		tool: "GITHUB",
		placeId: scene.core,
		author,
		at: draft.now - ago,
		title,
		reviewerPool: [],
		fate: "open",
		lines: 96,
	});
	item.isDraft = false;
	item.reviewDecision = "REVIEW_REQUIRED";
	item.reviewers.push({
		personId: reader.id,
		state: "REQUESTED",
		requestedAt: new Date(draft.now - ago + 50 * MINUTE),
		requestedById: author.id,
	});
	return item;
}

const spot = (
	part: WorldSpot["part"],
	id: string,
	text: string,
	at: number,
	person: WorldPerson,
): WorldSpot => ({ part, id, text, at: new Date(at), authorId: person.id });

/** Who speaks in the thread: the person who noticed it, who fixes it, the maintainer, and one more of the core. */
type Voice = "asker" | "author" | "maintainer" | "other";

/** The thread as it was written, in minutes after its first message. Two more messages name the issue and the document. */
const THREAD: readonly (readonly [number, Voice, string])[] = [
	[
		4,
		"author",
		"Twice in the table or twice in the chart? The chart had a rounding bug last week.",
	],
	[
		9,
		"asker",
		"In the table. Same gauge, same time, same value, two rows. Pier 3 and Pier 5, both since 02:14.",
	],
	[
		15,
		"other",
		"02:14 is when the gateway restarted. My guess is the retry in the gateway: it sends again when the ack is slow.",
	],
	[
		31,
		"author",
		"I read the gateway log. No retry. The gauges sent their last batch again after the reconnect, with a new sequence number.",
	],
	[
		38,
		"other",
		"Ok, so not the gateway. Then the unique index does not help either, it includes the sequence.",
	],
	[52, "maintainer", "How many rows are we talking about?"],
	[
		61,
		"asker",
		"412 doubled readings on the two piers. Nothing on the inland stations, they did not reconnect.",
	],
	[
		70,
		"author",
		"We could filter in the query with DISTINCT ON (gauge_id, measured_at). Cheap to ship.",
	],
	[
		84,
		"maintainer",
		"Then every reader has to remember it: export, alerts, the API. I would rather not store the second row at all.",
	],
	[
		97,
		"other",
		"Agreed. And the alert for Pier 3 fired twice last night, so it is not only a display problem.",
	],
	[
		112,
		"maintainer",
		"Decision then: gauge and time identify a reading, and the batch writer drops the second one. The query stays as it is.",
	],
	[163, "author", "I take it. Pull request by Friday."],
	[171, "asker", "Thanks. I will delete the 412 rows by hand once it is merged."],
	[
		1210,
		"author",
		"Read it. One question for the pull request: do we also drop across two batches, or only inside one?",
	],
	[
		1228,
		"maintainer",
		"Only inside one batch for now. Across batches needs the index, and that is its own change.",
	],
];
const ISSUE_NAMED = 150;
const WRITTEN_DOWN = 1195;

/** The thread where the team decided it. */
function addThread(scene: Scene, speakers: Record<Voice, WorldPerson>, at: number): WorldItem {
	const { draft } = scene;
	const channel = draft.places.byId.has("sl:dev-core")
		? "sl:dev-core"
		: need(placesOf(draft, "SLACK", "chat.channel")[0], "channel").id;
	const thread = newItem(draft, {
		tool: "SLACK",
		kind: "chat.thread",
		placeId: channel,
		title:
			"The pier gauges show every reading twice since the reconnect last night. Is that us or the gateway?",
		at,
		authorId: speakers.asker.id,
		state: "ACTIVE",
		hasBody: false,
	});
	emit(draft, thread, "CREATED", at, speakers.asker.id);
	for (const [minutes, voice, text] of THREAD) {
		emit(draft, thread, "REPLIED", at + minutes * MINUTE, speakers[voice].id, text);
	}
	thread.commentCount = THREAD.length + 2;
	return thread;
}

/** The id of a comment in the detail of an issue or a pull request. */
export const commentId = (item: WorldItem, at: number) => `${item.id}-n${at}`;

export function addMonday(scene: Scene, reader: WorldPerson): Monday {
	const { draft, random, cast, maintainer, voices } = scene;
	const others = cast.authors.filter(
		(person) => person.id !== reader.id && !person.outside && person.kind === "PERSON",
	);
	const author = others.find((person) => person.role === "core") ?? maintainer;
	const second = others.find((person) => person.id !== author.id) ?? maintainer;
	const asker =
		voices.find((person) => person.id !== author.id && person.id !== maintainer.id) ?? maintainer;
	const other =
		voices.find((person) => ![author.id, maintainer.id, asker.id].includes(person.id)) ?? asker;

	const threadAt = draft.now - 4 * DAY - 18 * HOUR;
	const issueNamedAt = threadAt + ISSUE_NAMED * MINUTE;
	const writtenDownAt = threadAt + WRITTEN_DOWN * MINUTE;
	const thread = addThread(scene, { asker, author, maintainer, other }, threadAt);

	const issue = addIssue(draft, random, {
		tool: "GITHUB",
		placeId: scene.core,
		title: "Ingest stores a reading twice after a gauge reconnects",
		at: threadAt + 140 * MINUTE,
		author: asker,
		pool: [],
		staysOpen: true,
	});
	issue.hasBody = true;
	issue.labels = ["bug", "ingest"];
	issue.assigneeIds = [author.id];
	const issueAt = issue.createdAt.getTime();
	emit(
		draft,
		issue,
		"COMMENTED",
		issueAt + 20 * MINUTE,
		maintainer.id,
		"For the record: the unique index on readings includes the sequence of the gateway, so the database takes both rows. Changing the index is a migration on a large table. Not in this fix.",
	);
	emit(
		draft,
		issue,
		"COMMENTED",
		issueAt + 21 * HOUR,
		other.id,
		"The alert for Pier 3 fired twice in the night of the reconnect. I will check whether the alert log needs cleaning too.",
	);
	issue.commentCount = 3;

	const document = addSharedDocument(
		scene,
		"ol:engineering/architecture",
		"Ingest: how batches are written",
		draft.now - 60 * DAY,
		{ revisions: 9, comments: 3 },
	);
	emit(draft, document, "REVISED", writtenDownAt - 15 * MINUTE, maintainer.id);

	const change = request(
		scene,
		reader,
		author,
		"fix(ingest): drop a reading that the batch already holds",
		2 * DAY + 17 * HOUR + 10 * MINUTE,
	);
	Object.assign(change, sizeOf("monday"));
	change.commits = MONDAY_PUSHES.length;
	change.labels = ["bug", "ingest"];
	change.assigneeIds = [author.id];
	change.milestone = "3.1";
	change.checks = "SUCCESS";
	change.checkRunCount = 6;
	const openedAt = change.createdAt.getTime();
	emit(
		draft,
		change,
		"CODE_COMMENTED",
		openedAt + 100 * MINUTE,
		maintainer.id,
		"What happens when the same reading comes twice in one batch? That is the case from the pier, and I see no test for it.",
	);
	emit(
		draft,
		change,
		"CODE_COMMENTED",
		openedAt + 125 * MINUTE,
		author.id,
		"The new test sends the batch again as a second batch. You are right, that is not the same thing. I will add one for a single batch.",
	);
	// The tools have no event for a push: the last commit is the newest thing on the change.
	change.updatedAt = new Date(openedAt + (MONDAY_PUSHES.at(-1) ?? 0) * MINUTE);
	const second2 = request(
		scene,
		reader,
		second,
		"Show the time of the last reading in the station list",
		10 * HOUR + 20 * MINUTE,
	);
	Object.assign(second2, sizeOf("second"));
	second2.labels = ["enhancement", "ui"];
	second2.checks = "PENDING";
	second2.checkRunCount = 6;

	const issueNumber = String(issue.number);
	const changeNumber = String(change.number);
	const fixIn = `Fix in #${changeNumber}: the writer drops the second reading. The query stays as it is.`;
	const opened = `Then the writer it is. I opened tidewater#${issueNumber} for it.`;
	const written = "Written down in “Ingest: how batches are written”, section Duplicates.";
	emit(draft, issue, "COMMENTED", openedAt + 2 * MINUTE, author.id, fixIn);
	emit(draft, thread, "REPLIED", issueNamedAt, asker.id, opened);
	emit(draft, thread, "REPLIED", writtenDownAt, maintainer.id, written);
	link(change, "CLOSES", issue, {
		from: spot(
			"DESCRIPTION",
			"description",
			`Closes #${issueNumber}. The batch writer keeps the key of each reading and drops a reading that the batch already holds.`,
			openedAt,
			author,
		),
		to: spot(
			"COMMENT",
			commentId(issue, openedAt + 2 * MINUTE),
			fixIn,
			openedAt + 2 * MINUTE,
			author,
		),
	});
	link(issue, "DISCUSSED_IN", thread, {
		from: spot(
			"DESCRIPTION",
			"description",
			"After a reconnect a gauge sends its last batch again, and both copies are stored. Decided in #dev-core: gauge and time identify a reading, and the batch writer drops the second one.",
			issue.createdAt.getTime(),
			asker,
		),
		to: spot("MESSAGE", slackId(issueNamedAt), opened, issueNamedAt, asker),
	});
	link(thread, "DESCRIBED_IN", document, {
		from: spot("MESSAGE", slackId(writtenDownAt), written, writtenDownAt, maintainer),
		to: spot(
			"PASSAGE",
			"duplicates",
			"## Duplicates\n\nGauge and time identify a reading. After a reconnect a gauge sends its last batch again. The batch writer drops a reading that the batch already holds, and the query does not filter.",
			writtenDownAt - 15 * MINUTE,
			maintainer,
		),
	});
	return {
		mondayPullRequest: change.id,
		mondaySecondPullRequest: second2.id,
		mondayIssue: issue.id,
		mondayThread: thread.id,
		mondayPassage: document.id,
	};
}
