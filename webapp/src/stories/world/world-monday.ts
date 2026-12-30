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

/** The thread where the team decided it, with the two messages that name the issue and the document. */
function addThread(scene: Scene, asker: WorldPerson, at: number): WorldItem {
	const { draft, voices } = scene;
	const channel = draft.places.byId.has("sl:dev-core")
		? "sl:dev-core"
		: need(placesOf(draft, "SLACK", "chat.channel")[0], "channel").id;
	const thread = newItem(draft, {
		tool: "SLACK",
		kind: "chat.thread",
		placeId: channel,
		title:
			"The pier gauges show every reading twice since the reconnect last night. Do we drop the second one in the writer or in the query?",
		at,
		authorId: asker.id,
		state: "ACTIVE",
		hasBody: false,
	});
	emit(draft, thread, "CREATED", at, asker.id);
	thread.commentCount = 13;
	for (let reply = 1; reply <= 11; reply += 1) {
		emit(
			draft,
			thread,
			"REPLIED",
			at + reply * 11 * MINUTE,
			need(voices[reply % voices.length], "voice").id,
		);
	}
	return thread;
}

export function addMonday(scene: Scene, reader: WorldPerson): Monday {
	const { draft, random, cast, maintainer, voices } = scene;
	const others = cast.authors.filter(
		(person) => person.id !== reader.id && !person.outside && person.kind === "PERSON",
	);
	const author = others.find((person) => person.role === "core") ?? maintainer;
	const second = others.find((person) => person.id !== author.id) ?? maintainer;
	const asker = voices.find((person) => person.id !== author.id) ?? maintainer;

	const threadAt = draft.now - 4 * DAY - 18 * HOUR;
	const issueNamedAt = threadAt + 150 * MINUTE;
	const writtenDownAt = threadAt + 19 * HOUR + 55 * MINUTE;
	const thread = addThread(scene, asker, threadAt);
	emit(draft, thread, "REPLIED", issueNamedAt, asker.id);
	emit(draft, thread, "REPLIED", writtenDownAt, maintainer.id);

	const issue = addIssue(draft, random, {
		tool: "GITHUB",
		placeId: scene.core,
		title: "Ingest stores a reading twice after a gauge reconnects",
		at: threadAt + 140 * MINUTE,
		author: asker,
		pool: cast.reviewers,
		staysOpen: true,
	});
	issue.hasBody = true;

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
	change.commits = 3;
	const openedAt = change.createdAt.getTime();
	emit(draft, change, "CODE_COMMENTED", openedAt + 100 * MINUTE, maintainer.id);
	emit(draft, change, "CODE_COMMENTED", openedAt + 125 * MINUTE, author.id);
	emit(draft, issue, "COMMENTED", openedAt + 2 * MINUTE, author.id);
	const other = request(
		scene,
		reader,
		second,
		"Show the time of the last reading in the station list",
		10 * HOUR + 20 * MINUTE,
	);

	const issueNumber = String(issue.number);
	const changeNumber = String(change.number);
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
			`${issue.id}-mention`,
			`Fix in #${changeNumber}: the writer drops the second reading. The query stays as it is.`,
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
		to: spot(
			"MESSAGE",
			slackId(issueNamedAt),
			`Then the writer it is. I opened tidewater#${issueNumber} for it.`,
			issueNamedAt,
			asker,
		),
	});
	link(thread, "DESCRIBED_IN", document, {
		from: spot(
			"MESSAGE",
			slackId(writtenDownAt),
			"Written down in “Ingest: how batches are written”, section Duplicates.",
			writtenDownAt,
			maintainer,
		),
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
		mondaySecondPullRequest: other.id,
		mondayIssue: issue.id,
		mondayThread: thread.id,
		mondayPassage: document.id,
	};
}
