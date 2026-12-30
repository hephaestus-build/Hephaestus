import { addJourneys } from "./world-journeys";
import { VISITS_AGO } from "./world-monday";
import { buildPeople, byLogin, fillTeams } from "./world-people";
import { buildPlaces } from "./world-places";
import { createRandom } from "./world-random";
import { buildMilestones, buildReleases } from "./world-releases";
import { addLinks, addStories, castOf, sceneOf } from "./world-story";
import { toolsWeek } from "./world-tools";
import {
	DAY,
	LAST_WEEK,
	need,
	WEEK,
	WORLD_NOW,
	WORLD_SEED,
	WORLD_WEEKS,
	type World,
	type WorldMoment,
	type WorldOptions,
	type WorldSize,
} from "./world-types";
import {
	addOldWork,
	courseWeek,
	dependencyBatch,
	type Draft,
	gitHubCast,
	gitHubWeek,
} from "./world-work";

/**
 * One invented project with the amounts, gaps and extremes of real workspaces: an open source
 * project on two GitHub organizations, a student course on GitLab, a Slack workspace, an Outline
 * collection tree and FigJam boards. `buildWorld` gives its shape as plain objects, and
 * `world-api.ts` gives it the types of the API.
 *
 * The same seed, size and clock give the same world. Everything is invented.
 */
const CALENDAR: WorldMoment[] = [
	{ kind: "newcomers", label: "Contributor sprint", fromWeek: 6, toWeek: 7 },
	{ kind: "away", label: "A reviewer is away", fromWeek: 8, toWeek: 12 },
	{ kind: "course-start", label: "Course starts", fromWeek: 9, toWeek: 9 },
	{ kind: "deadline", label: "Feature freeze", fromWeek: 13, toWeek: 14 },
	{ kind: "release", label: "Release 3.0.0", fromWeek: 15, toWeek: 15 },
	{ kind: "holiday", label: "Winter break", fromWeek: 19, toWeek: 20 },
	{ kind: "incident", label: "Ingest outage", fromWeek: 23, toWeek: 23 },
];

/** How much of a normal week each of the 26 weeks carries: a slow start, a freeze, a break. */
const WEEK_LOAD = [
	0.7, 0.8, 0.9, 1, 1.1, 0.9, 1.3, 1.2, 1, 0.9, 1, 1.1, 1.2, 1.7, 2.5, 1.3, 0.6, 0.9, 1, 0.15, 0.1,
	0.8, 1.1, 1.4, 1, 1,
];
const SCALE: Record<WorldSize, number> = { small: 0.15, normal: 1, large: 8 };

function mondayOf(date: Date): number {
	const day = (date.getUTCDay() + 6) % 7;
	return Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate()) - day * DAY;
}

function startDraft(options: WorldOptions): Draft {
	const seed = options.seed ?? WORLD_SEED;
	const now = options.now ?? WORLD_NOW;
	const small = options.size === "small";
	const root = createRandom(seed);
	const weekStarts = Array.from(
		{ length: WORLD_WEEKS },
		(_, week) => new Date(mondayOf(now) - (LAST_WEEK - week) * WEEK),
	);
	const places = buildPlaces(small);
	const people = buildPeople(root, small, places.teamPlaceIds);
	fillTeams(people, places.byId, places.teamPlaceIds);
	return {
		seed,
		now: now.getTime(),
		from: need(weekStarts[0], "first week").getTime(),
		weekStarts,
		scale: SCALE[options.size ?? "normal"],
		places,
		people,
		items: [],
		events: [],
		numbers: new Map(),
		root,
		bots: {
			dependency: need(byLogin(people, "depbot[bot]"), "dependency bot"),
			review: need(byLogin(people, "review-assistant[bot]"), "review bot"),
			ci: byLogin(people, "tidewater-ci[bot]"),
			release: byLogin(people, "release-bot"),
		},
	};
}

export function buildWorld(options: WorldOptions = {}): World {
	const draft = startDraft(options);
	const { people, items, events } = draft;
	// One reviewer is away for five weeks, and one person of the core left after the release.
	const away = byLogin(people, "dagnys") ?? need(people[2], "person");
	away.away = [8, 12];
	const left = byLogin(people, "foltmanns") ?? need(people[3], "person");
	left.activeTo = 16;

	const cast = gitHubCast(draft);
	addOldWork(draft, cast);
	// The last week is not over: it carries the part of a week that has passed.
	const elapsed = Math.max(
		0.03,
		(draft.now - need(draft.weekStarts[LAST_WEEK], "week").getTime()) / WEEK,
	);
	for (let week = 0; week < WORLD_WEEKS; week += 1) {
		const random = draft.root.fork(`week-${week}`);
		const load =
			need(WEEK_LOAD[week], "week load") * draft.scale * (week === LAST_WEEK ? elapsed : 1);
		gitHubWeek(draft, random, week, load, cast);
		dependencyBatch(draft, random, week, cast);
		courseWeek(draft, random, week);
		toolsWeek(draft, random, week, load);
	}
	const scene = sceneOf(draft, cast);
	const picks = addStories(scene, away);
	const { mondayReader, weeklyLead, weeklyMember, busyReviewer, outsider, ...journeys } =
		addJourneys(scene);
	addLinks(draft);
	const milestones = buildMilestones(draft);

	events.sort(
		(first, second) =>
			first.at.getTime() - second.at.getTime() || first.itemId.localeCompare(second.itemId),
	);
	items.sort(
		(first, second) =>
			second.updatedAt.getTime() - first.updatedAt.getTime() || first.sequence - second.sequence,
	);
	return {
		seed: draft.seed,
		size: options.size ?? "normal",
		now: new Date(draft.now),
		from: new Date(draft.from),
		weekStarts: draft.weekStarts,
		workspace: { slug: "tidewater", displayName: "Tidewater" },
		calendar: CALENDAR,
		places: draft.places.places,
		people,
		items,
		events,
		releases: buildReleases(draft),
		milestones,
		visits: VISITS_AGO.map((ago) => new Date(draft.now - ago)),
		cast: castOf(draft, away, left, {
			mondayReader,
			weeklyLead,
			weeklyMember,
			busyReviewer,
			outsider,
		}),
		viewer: { kind: "MEMBER", personId: mondayReader.id },
		picks: { ...picks, ...journeys },
	};
}

export { TOOLS, WORLD_NOW, WORLD_SEED } from "./world-types";
export type * from "./world-types";
