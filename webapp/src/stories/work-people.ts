import type { WorkspacePeople } from "@/areas/work/activity/WorkspacePeopleTable";
import { adapters } from "@/integrations/registry";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isAvailableReference } from "@/lib/item-reference";
import { daysBefore } from "./story-clock";
import { itemReference, personReference } from "./world/world-api";
import { TOOLS, type World } from "./world/world-model";

const eventKinds = new Map([
	["MESSAGE_POSTED", "CREATED"],
	["REPLY_POSTED", "REPLIED"],
	["DOCUMENT_EDITED", "REVISED"],
	["DOCUMENT_PUBLISHED", "PUBLISHED"],
	["DOCUMENT_COMMENTED", "COMMENTED"],
]);
type Row = WorkspacePeople["people"][number];

/** The world gives each person an identity before it generates any accounts or events. */
export function worldPeople(world: World): WorkspacePeople {
	const from = daysBefore(30);
	const people: Row[] = [];
	const automation: Row[] = [];
	const rows = new Map<number, Row>();
	for (const person of world.people) {
		const accounts = TOOLS.filter((tool) => person.handles[tool] !== undefined).map((tool) =>
			personReference(person, tool),
		);
		const row: Row = {
			key: String(person.id),
			name: person.name ?? personReference(person).title ?? "Unknown person",
			accounts,
			own: person.id === world.cast.maintainer,
			current: [],
			events: [],
			cells: [],
		};
		rows.set(person.id, row);
		(person.kind === "PERSON" ? people : automation).push(row);
	}
	const readable = new Map(
		world.items.flatMap((item) => {
			const reference = itemReference(world, item);
			return isAvailableReference(reference)
				? [[item.id, { item, reference: { ...reference, itemId: String(item.sequence) } }] as const]
				: [];
		}),
	);
	for (const { item, reference } of readable.values()) {
		if (item.state !== "OPEN" || !item.kind.startsWith("scm.")) {
			continue;
		}
		const ids = new Set(item.assigneeIds);
		if (item.authorId !== undefined) {
			ids.add(item.authorId);
		}
		const requests = item.reviewers.filter((reviewer) => reviewer.state === "REQUESTED");
		for (const reviewer of requests) {
			ids.add(reviewer.personId);
		}
		for (const id of ids) {
			const reviewer = requests.find((request) => request.personId === id) ?? requests[0];
			rows.get(id)?.current.push({
				reference,
				request: reviewer ? { reviewer: rows.get(reviewer.personId)?.name } : undefined,
			});
		}
	}
	for (const action of [...world.events].reverse()) {
		if (action.at < from) {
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
			reference,
			provider,
			kind: eventKinds.get(action.kind) ?? action.kind,
			occurredAt: action.at,
		};
		row.events.push(event);
		row.lastWork ??= event;
		const review = action.kind.startsWith("REVIEW_");
		if (review && provider === "GITLAB" && action.kind !== "REVIEW_APPROVED") {
			continue;
		}
		if (
			!review &&
			item.kind.startsWith("scm.") &&
			action.kind !== "PULL_REQUEST_OPENED" &&
			action.kind !== "ISSUE_OPENED"
		) {
			continue;
		}
		const kind = review ? ITEM_KIND.pullRequestReview : item.kind;
		let cell = row.cells.find(
			(candidate) => candidate.provider === provider && candidate.kind === kind,
		);
		if (!cell) {
			cell = { provider, kind, items: [] };
			row.cells.push(cell);
		}
		if (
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
	const latestFirst = (a: Row, b: Row) =>
		(b.lastWork?.occurredAt.getTime() ?? 0) - (a.lastWork?.occurredAt.getTime() ?? 0);
	return {
		period: { kind: "preset", preset: "30d" },
		from,
		to: world.now,
		people: people.sort(latestFirst),
		automation: automation.sort(latestFirst),
		tools: adapters.filter((tool) => TOOLS.some((provider) => provider === tool.provider)),
		showPlaces: true,
		latest: [],
		connected: [],
		items: [],
		timings: [],
		weeks: [],
	};
}
