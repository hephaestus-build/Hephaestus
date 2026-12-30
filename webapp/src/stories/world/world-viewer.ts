import {
	TOOLS,
	type World,
	type WorldItem,
	type WorldLinkTo,
	type WorldPerson,
	type WorldPlace,
	type WorldSpot,
	type WorldViewer,
} from "./world-types";

/**
 * The world as one viewer sees it. Every read takes a world, so a number and its list agree for
 * every viewer: what a visitor may not see is not in the visitor's world.
 */
export function viewersOf(world: World): Record<"member" | "admin" | "visitor", WorldViewer> {
	return {
		member: { kind: "MEMBER", personId: world.cast.mondayReader },
		admin: { kind: "ADMIN", personId: world.cast.maintainer },
		visitor: { kind: "VISITOR" },
	};
}

/** A public repository or project, or an organization or group above one. Chat, documents and boards are never public. */
export function isPublicPlace(place: WorldPlace): boolean {
	const code =
		place.kind === "scm.organization" ||
		place.kind === "scm.group" ||
		place.kind === "scm.repository";
	return code && !place.isPrivate && place.readable;
}

interface Shown {
	places: Set<string>;
	people: Set<number>;
}
const person = (shown: Shown, id: number | undefined) =>
	id !== undefined && shown.people.has(id) ? id : undefined;
const spot = (shown: Shown, value: WorldSpot | undefined): WorldSpot | undefined =>
	value === undefined ? undefined : { ...value, authorId: person(shown, value.authorId) };

/** Work in a public place stays. Somebody who did not choose to be shown is not named on it. */
function publicItem(shown: Shown, item: WorldItem, links: WorldLinkTo[]): WorldItem {
	return {
		...item,
		authorId: person(shown, item.authorId),
		assigneeIds: item.assigneeIds.filter((id) => shown.people.has(id)),
		participantIds: item.participantIds.filter((id) => shown.people.has(id)),
		reviewers: item.reviewers
			.filter((reviewer) => shown.people.has(reviewer.personId))
			.map((reviewer) => ({ ...reviewer, requestedById: person(shown, reviewer.requestedById) })),
		// A team is not public.
		requestedTeamIds: [],
		links: links.map((link) => ({
			...link,
			from: spot(shown, link.from),
			to: spot(shown, link.to),
		})),
	};
}

/** A person with only the accounts in tools that have a public place. */
function publicPerson(entry: WorldPerson, tools: Set<string>): WorldPerson {
	const handles: WorldPerson["handles"] = {};
	for (const tool of TOOLS.filter((name) => tools.has(name) && entry.handles[name] !== undefined)) {
		handles[tool] = entry.handles[tool];
	}
	return { ...entry, handles, teamPlaceId: undefined };
}

function visitorWorld(world: World): World {
	const open = world.places.filter(isPublicPlace);
	const tools = new Set<string>(open.map((place) => place.tool));
	// Somebody who chose to be shown and has no account in a public tool is not there for a visitor.
	const people = world.people
		.filter((entry) => entry.shown === "YES")
		.map((entry) => publicPerson(entry, tools))
		.filter((entry) => Object.keys(entry.handles).length > 0);
	const shown: Shown = {
		places: new Set(open.map((place) => place.id)),
		people: new Set(people.map((entry) => entry.id)),
	};
	const kept = world.items.filter((item) => item.readable && shown.places.has(item.placeId));
	const ids = new Set(kept.map((item) => item.id));
	return {
		...world,
		viewer: { kind: "VISITOR" },
		visits: [],
		places: world.places
			.filter((place) => shown.places.has(place.id))
			.map((place) => ({ ...place, memberIds: [], repositoryIds: [] })),
		people,
		items: kept.map((item) =>
			publicItem(
				shown,
				item,
				item.links.filter((link) => ids.has(link.itemId)),
			),
		),
		events: world.events
			.filter((event) => ids.has(event.itemId))
			.map((event) => ({ ...event, actorId: person(shown, event.actorId) })),
		releases: world.releases
			.filter((release) => shown.places.has(release.placeId))
			.map((release) => ({
				...release,
				authorId: person(shown, release.authorId),
				itemIds: release.itemIds.filter((id) => ids.has(id)),
			})),
		milestones: world.milestones.filter((milestone) => shown.places.has(milestone.placeId)),
	};
}

/**
 * A member and an admin read the same work: `readable` already says what they may open. They
 * differ in who "you" is. A visitor reads public places only, with the people who chose to be shown.
 */
export function seenBy(world: World, viewer: WorldViewer): World {
	return viewer.kind === "VISITOR" ? visitorWorld(world) : { ...world, viewer };
}
