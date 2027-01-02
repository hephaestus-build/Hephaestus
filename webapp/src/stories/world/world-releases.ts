import { DAY, HOUR, type WorldItem, type WorldMilestone, type WorldRelease } from "./world-types";
import { type Draft, weekStart } from "./world-work";

// Tag, repository, week, day of the week. The core has a release candidate before 3.0.0 and a fix
// after the outage.
const PLAN: readonly (readonly [string, string, number, number])[] = [
	["v2.9.0", "gh:a/tidewater", 3, 2],
	["v2.9.1", "gh:a/tidewater", 7, 1],
	["v3.0.0-rc.1", "gh:a/tidewater", 14, 3],
	["v3.0.0", "gh:a/tidewater", 15, 2],
	["v3.0.1", "gh:a/tidewater", 23, 2],
	["v3.0.2", "gh:a/tidewater", 24, 3],
	["v1.14.0", "gh:a/tidewater-ui", 10, 3],
	["v1.15.0", "gh:a/tidewater-ui", 16, 0],
	["v1.15.1", "gh:a/tidewater-ui", 24, 1],
	["v0.42.0", "gh:a/tidewater-cli", 5, 4],
	["v0.43.0", "gh:a/tidewater-cli", 17, 2],
	["tidewater-7.0.0", "gh:a/helm-charts", 15, 3],
];

/** The releases, newest first, each with the merged pull requests since the one before. */
export function buildReleases(draft: Draft): WorldRelease[] {
	const releases: WorldRelease[] = [];
	const last = new Map<string, number>();
	const author = draft.bots.release ?? draft.people.find((person) => person.role === "maintainer");
	for (const [tag, placeId, week, day] of PLAN) {
		const at = weekStart(draft, week) + day * DAY + 14 * HOUR;
		if (!draft.places.byId.has(placeId) || at > draft.now) {
			continue;
		}
		const after = last.get(placeId) ?? 0;
		const merged = (item: WorldItem) =>
			item.placeId === placeId &&
			item.state === "MERGED" &&
			item.closedAt !== undefined &&
			item.closedAt.getTime() > after &&
			item.closedAt.getTime() <= at;
		releases.push({
			tag,
			placeId,
			publishedAt: new Date(at),
			authorId: author?.id,
			isPrerelease: tag.includes("-rc."),
			itemIds: draft.items.filter(merged).map((item) => item.id),
		});
		last.set(placeId, at);
	}
	releases.sort((first, second) => second.publishedAt.getTime() - first.publishedAt.getTime());
	return releases;
}

interface MilestonePlan {
	title: string;
	placeId: string;
	state: "OPEN" | "CLOSED";
	/** Days from now; negative is in the past. */
	dueInDays?: number;
	/** The share of the repository's work that gets it, by when the work was created. */
	share: number;
	fromWeek: number;
	toWeek: number;
}

const MILESTONES: readonly MilestonePlan[] = [
	{
		title: "3.0",
		placeId: "gh:a/tidewater",
		state: "CLOSED",
		dueInDays: -70,
		share: 0.3,
		fromWeek: 0,
		toWeek: 15,
	},
	{
		title: "3.1",
		placeId: "gh:a/tidewater",
		state: "OPEN",
		dueInDays: 18,
		share: 0.27,
		fromWeek: 15,
		toWeek: 26,
	},
	{
		title: "Backlog",
		placeId: "gh:a/tidewater",
		state: "OPEN",
		share: 0.05,
		fromWeek: 0,
		toWeek: 26,
	},
	{
		title: "1.16",
		placeId: "gh:a/tidewater-ui",
		state: "OPEN",
		dueInDays: -4,
		share: 0.25,
		fromWeek: 16,
		toWeek: 26,
	},
];

/** A quarter of the work has a milestone. What a closed milestone left open moved to the next one. */
export function buildMilestones(draft: Draft): WorldMilestone[] {
	const random = draft.root.fork("milestones");
	const milestones: WorldMilestone[] = [];
	for (const plan of MILESTONES.filter((entry) => draft.places.byId.has(entry.placeId))) {
		const from = weekStart(draft, plan.fromWeek);
		const to = plan.toWeek > 25 ? draft.now : weekStart(draft, plan.toWeek);
		const open = plan.state === "OPEN";
		const mine = draft.items.filter(
			(item) =>
				item.placeId === plan.placeId &&
				item.kind.startsWith("scm.") &&
				item.milestone === undefined &&
				item.createdAt.getTime() >= from &&
				item.createdAt.getTime() <= to &&
				(open || item.state !== "OPEN") &&
				random.chance(plan.share),
		);
		for (const item of mine) {
			item.milestone = plan.title;
		}
		milestones.push({
			title: plan.title,
			placeId: plan.placeId,
			state: plan.state,
			dueOn: plan.dueInDays === undefined ? undefined : new Date(draft.now + plan.dueInDays * DAY),
			openCount: mine.filter((item) => item.state === "OPEN").length,
			closedCount: mine.filter((item) => item.state !== "OPEN").length,
		});
	}
	return milestones;
}
