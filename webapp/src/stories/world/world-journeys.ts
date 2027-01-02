import { addMonday, type Monday } from "./world-monday";
import type { Scene } from "./world-story";
import { DAY, HOUR, need, type WorldItem, type WorldPerson } from "./world-types";
import { addChange, addIssue, quietTeamOf } from "./world-work";

/** What the stories of the work pages need, beyond what a normal week brings. */
interface Journeys extends Monday {
	mondayReader: WorldPerson;
	outsider: WorldPerson;
	quietTeam: string;
	weeklyTeam: string;
}

const QUEUE_TITLES = [
	"Add pagination to the gauge registry",
	"fix(alerts): no duplicate mail when two rules match",
	"Speed up the station page for stations with many readings",
	"refactor(export): one writer for CSV and Parquet",
	"`RetentionJob` no longer fails when a station has no readings",
	"docs: how to run the scheduler locally",
	"feat(api): per-station time zones",
	"Fix a wrong time zone in export when daylight saving time ends",
	"test(ingest): cover batches that arrive out of order",
	"Remove the deprecated webhooks settings",
	"Show an empty state on the map view",
	"chore(helm): readiness probe for the scheduler",
];
const QUEUE_DAYS = [0.1, 0.4, 1, 1.5, 2, 3, 4, 6, 8, 11];

/** An open change that asks one person, a given number of days ago. Nobody answered yet. */
function addRequest(
	scene: Scene,
	reviewer: WorldPerson,
	daysAgo: number,
	index: number,
	author?: WorldPerson,
): WorldItem {
	const { draft, random, cast } = scene;
	const others = cast.authors.filter((person) => person.id !== reviewer.id);
	const from = author ?? random.pick(others);
	const repository = random.weighted(cast.repositories, (entry) => entry.weight);
	const at = draft.now - daysAgo * DAY - random.int(1, 5) * HOUR;
	const item = addChange(draft, random, {
		tool: "GITHUB",
		placeId: repository.id,
		author: from,
		at,
		title: need(QUEUE_TITLES[index % QUEUE_TITLES.length], "title"),
		reviewerPool: [],
		fate: "open",
	});
	item.isDraft = false;
	item.reviewDecision = "REVIEW_REQUIRED";
	item.reviewers.push({
		personId: reviewer.id,
		state: "REQUESTED",
		requestedAt: new Date(draft.now - daysAgo * DAY),
		requestedById: from.id,
	});
	return item;
}

/** A member of the core with ten requests, from an hour to eleven days old. */
function addQueues(scene: Scene): Pick<Journeys, "mondayReader" | "weeklyTeam"> {
	const { draft, random, cast } = scene;
	const busyReviewer = cast.reviewers.find((person) => person.role === "core") ?? scene.maintainer;
	for (const [index, days] of QUEUE_DAYS.entries()) {
		addRequest(scene, busyReviewer, days, index);
	}
	const developer = cast.reviewers.find((person) => person.role === "regular") ?? scene.maintainer;
	// The developer's own change.
	const own = addChange(draft, random, {
		tool: "GITHUB",
		placeId: scene.core,
		author: developer,
		at: draft.now - 2 * DAY - 3 * HOUR,
		title: "Show station groups on the map view",
		reviewerPool: cast.maintainers,
		fate: "open",
		rounds: 1,
		reviewers: 1,
		lines: 240,
	});
	own.isDraft = false;
	return { mondayReader: developer, weeklyTeam: addWeekly(scene, busyReviewer) };
}

/** The team that a lead looks at before the weekly meeting: one member has three open things, one waits since eight days. */
function addWeekly(scene: Scene, reviewer: WorldPerson): string {
	const { draft, random, cast } = scene;
	const weeklyTeam = draft.places.byId.has("gh:a@ingest") ? "gh:a@ingest" : "gh:a@maintainers";
	const team = need(draft.places.byId.get(weeklyTeam), "team");
	const members = draft.people.filter(
		(person) => team.memberIds.includes(person.id) && person.id !== reviewer.id,
	);
	const weeklyLead =
		members.find((person) => person.role === "maintainer") ?? members[0] ?? scene.maintainer;
	const weeklyMember = members.find((person) => person.id !== weeklyLead.id) ?? scene.maintainer;
	const placeId = team.repositoryIds[0] ?? scene.core;
	addRequest(scene, reviewer, 8, 5, weeklyMember);
	const draftChange = addChange(draft, random, {
		tool: "GITHUB",
		placeId,
		author: weeklyMember,
		at: draft.now - 2 * DAY - 5 * HOUR,
		title: "Write a batch in one transaction",
		reviewerPool: [],
		fate: "open",
	});
	draftChange.isDraft = true;
	const issue = addIssue(draft, random, {
		tool: "GITHUB",
		placeId,
		title: "Ingest is slow when a batch has more than 10,000 readings",
		at: draft.now - 6 * DAY,
		author: weeklyMember,
		pool: cast.reviewers,
		staysOpen: true,
	});
	issue.assigneeIds = [weeklyMember.id];
	return weeklyTeam;
}

/** Pull requests and issues of people from outside the organization that no person answered. */
function addOutsideWork(scene: Scene): WorldPerson {
	const { draft, random, cast } = scene;
	const outside = cast.authors.filter((person) => person.outside);
	const outsider = outside[0] ?? scene.maintainer;
	const changes = [2, 5, 12].map((days, index) =>
		addChange(draft, random, {
			tool: "GITHUB",
			placeId: scene.core,
			author: outside[index % Math.max(1, outside.length)] ?? outsider,
			at: draft.now - days * DAY,
			title: need(
				[
					"Fix a broken link in the importer guide",
					"Add a Dockerfile for arm64",
					"fix(cli): `tw export --since` accepts a date without a time",
				][index],
				"title",
			),
			reviewerPool: [],
			fate: "open",
		}),
	);
	for (const [index, days] of [1, 4, 9, 20].entries()) {
		addIssue(draft, random, {
			tool: "GITHUB",
			placeId: scene.core,
			title: need(
				[
					"How do I run the importer behind a proxy?",
					"export: duplicate rows when two imports run at once",
					"Feature request: bulk import for station groups",
					"The setup guide fails at step 4 on Windows",
				][index],
				"title",
			),
			at: draft.now - days * DAY,
			author: outside[(index + 1) % Math.max(1, outside.length)] ?? outsider,
			pool: [],
			staysOpen: true,
		});
	}
	for (const change of changes) {
		change.isDraft = false;
	}
	return outsider;
}

/** The team that fell silent: three merge requests ask the tutor since more than two weeks. */
function addQuietTeam(scene: Scene): string {
	const { draft, random } = scene;
	const teamPlaceId = need(quietTeamOf(draft), "course team");
	const members = draft.people.filter((person) => person.teamPlaceId === teamPlaceId);
	const tutor = draft.people.find(
		(person) => person.role === "tutor" && person.handles.GITLAB !== undefined,
	);
	for (const [index, days] of [19, 18, 17].entries()) {
		const author = members[index % Math.max(1, members.length)];
		const item = addChange(draft, random, {
			tool: "GITLAB",
			placeId: teamPlaceId,
			author,
			at: draft.now - days * DAY,
			title: need(
				['Resolve "Add station list"', "Sprint 4: alert form", "feature/csv-upload"][index],
				"title",
			),
			reviewerPool: [],
			student: true,
			fate: "open",
		});
		item.isDraft = false;
		item.title = item.title.replace(/^Draft: /u, "");
		if (tutor !== undefined) {
			item.reviewers.push({
				personId: tutor.id,
				state: "REQUESTED",
				requestedAt: new Date(draft.now - days * DAY + HOUR),
				requestedById: author?.id,
			});
		}
	}
	return teamPlaceId;
}

export function addJourneys(scene: Scene): Journeys {
	const queues = addQueues(scene);
	return {
		...queues,
		...addMonday(scene, queues.mondayReader),
		outsider: addOutsideWork(scene),
		quietTeam: addQuietTeam(scene),
	};
}
