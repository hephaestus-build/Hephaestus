import { subDays } from "date-fns";
import { millisecondsInWeek } from "date-fns/constants";
import {
	latestActivityFirst,
	type WorkspacePeople,
} from "@/areas/work/activity/WorkspacePeopleTable";
import { adapters } from "@/integrations/registry";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isAvailableReference } from "@/lib/item-reference";
import { itemReference, itemsIn, personReference, workItem } from "./world/world-api";
import { TOOLS, type World } from "./world/world-model";

type Row = WorkspacePeople["people"][number];

/** The world gives each person an identity before it generates any accounts or events. */
export function worldPeople(world: World, placeId?: string): WorkspacePeople {
	const items = itemsIn(world, { placeId, readableOnly: true });
	const tools = TOOLS.filter((tool) =>
		world.places.some(
			(place) =>
				place.tool === tool && place.readable && (placeId === undefined || place.id === placeId),
		),
	);
	const weeks = world.weekStarts.slice(-12);
	const from = subDays(world.now, 30);
	const people: Row[] = [];
	const automation: Row[] = [];
	const rows = new Map<number, Row>();
	for (const person of world.people) {
		const accounts = tools
			.filter((tool) => person.handles[tool] !== undefined)
			.map((tool) => personReference(person, tool));
		const row: Row = {
			key: `p${person.id}`,
			name: person.name ?? personReference(person).title ?? "Unknown person",
			accounts,
			own: "personId" in world.viewer && person.id === world.viewer.personId,
			weekly: {},
			current: [],
			events: [],
			cells: [],
		};
		rows.set(person.id, row);
		(person.kind === "PERSON" ? people : automation).push(row);
	}
	const readable = new Map(
		items.flatMap((item) => {
			const reference = itemReference(world, item);
			return isAvailableReference(reference) ? [[item.id, { item, reference }] as const] : [];
		}),
	);
	for (const { item, reference } of readable.values()) {
		addCurrent(world, rows, item, reference);
	}
	for (const action of [...world.events].reverse()) {
		if (weeks[0] && action.at < weeks[0] && action.at < from) {
			break;
		}
		const row = action.actorId === undefined ? undefined : rows.get(action.actorId);
		const work = readable.get(action.itemId);
		if (!row || !work) {
			continue;
		}
		const { reference, item } = work;
		const { tool: provider } = item;
		const event = {
			placeKey: item.placeId,
			authorKey: item.authorId === undefined ? undefined : `p${item.authorId}`,
			reference,
			provider,
			kind: action.kind,
			occurredAt: action.at,
		};
		if (action.at >= from) {
			row.events.push(event);
			row.lastWork ??= event;
		}
		const review = action.kind.startsWith("REVIEW_");
		if (
			!review &&
			item.kind.startsWith("scm.") &&
			action.kind !== "PULL_REQUEST_OPENED" &&
			action.kind !== "ISSUE_OPENED"
		) {
			continue;
		}
		const kind = review ? ITEM_KIND.pullRequestReview : item.kind;
		const weeklyItem = { reference, kind };
		if (row.weekly && weeks[0] && action.at >= weeks[0]) {
			const index = Math.floor((action.at.getTime() - weeks[0].getTime()) / millisecondsInWeek);
			row.weekly[provider] ??= weeks.map((start) => ({ start, items: [] }));
			const week = row.weekly[provider][index];
			if (
				week &&
				(provider === "SLACK" ||
					!week.items.some(
						(other) => other.kind === kind && other.reference.itemId === reference.itemId,
					))
			) {
				week.items.push(weeklyItem);
			}
		}
		if (action.at < from) {
			continue;
		}
		let cell = row.cells.find(
			(candidate) => candidate.provider === provider && candidate.kind === kind,
		);
		if (!cell) {
			cell = { provider, kind, items: [] };
			row.cells.push(cell);
		}
		if (
			provider !== "SLACK" &&
			cell.items.some(
				(entry) =>
					isAvailableReference(entry.reference) && entry.reference.itemId === reference.itemId,
			)
		) {
			continue;
		}
		const author = item.authorId === undefined ? undefined : rows.get(item.authorId);
		cell.items.push({
			reference,
			review: review
				? {
						event,
						author: author && { name: author.name, avatarUrl: author.accounts[0]?.avatarUrl },
					}
				: undefined,
		});
	}

	const inPlace = (row: Row) =>
		placeId === undefined || row.current.length > 0 || row.events.length > 0;
	return {
		period: { kind: "preset", preset: "30d" },
		from,
		to: world.now,
		people: people.filter(inPlace).sort(latestActivityFirst),
		automation: automation.filter(inPlace).sort(latestActivityFirst),
		tools: adapters.filter((tool) => tools.some((provider) => provider === tool.provider)),
		showPlaces: placeId === undefined,
		latest: [],
		connected: [],
		items: [],
		timings: [],
		weeks: [],
	};
}

function addCurrent(
	world: World,
	rows: Map<number, Row>,
	item: World["items"][number],
	reference: Row["current"][number]["reference"],
) {
	if (item.state !== "OPEN" || !item.kind.startsWith("scm.")) {
		return;
	}
	const ids = new Set(item.assigneeIds);
	if (item.authorId !== undefined) {
		ids.add(item.authorId);
	}
	const requests = item.reviewers.filter((reviewer) => reviewer.state === "REQUESTED");
	let state = reference.state?.name;
	if (item.isDraft) {
		state = "Draft";
	} else if (item.checks === "FAILURE") {
		state = item.tool === "GITLAB" ? "Pipeline failed" : "Checks failing";
	} else if (item.reviewDecision === "CHANGES_REQUESTED") {
		state = "Changes requested";
	} else if (item.reviewDecision === "APPROVED") {
		state = "Approved";
	} else if (requests.length > 0 || item.requestedTeamIds.length > 0) {
		state = "Review requested";
	}
	for (const reviewer of requests) {
		ids.add(reviewer.personId);
	}
	const work = workItem(world, item);
	for (const id of ids) {
		const reviewer = requests.find((request) => request.personId === id) ?? requests[0];
		rows.get(id)?.current.push({
			work,
			placeKey: item.placeId,
			reference,
			state,
			checks: item.checks,
			request: reviewer
				? { reviewer: rows.get(reviewer.personId)?.name, since: reviewer.requestedAt }
				: undefined,
		});
	}
}
