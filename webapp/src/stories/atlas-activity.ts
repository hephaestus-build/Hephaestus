import type { UserInfo, VisibleReference, WorkItem } from "@/api/types.gen";
import { ACTIVITY_KINDS, type ActivityKind } from "@/areas/work/activity/activity-kind-defs";
import type { ActivityPeriod } from "@/areas/work/activity/activity-period";
import type { SourceActivity } from "@/areas/work/activity/SourceActivityRow";
import { exampleReference } from "./integrations/test-data";
import { storyAvatar } from "./people-story-data";

const maya = { id: 1, login: "maya", title: "Maya Chen", avatarUrl: storyAvatar(0) };
const jo = { id: 2, login: "jo", title: "Jo Kim", avatarUrl: storyAvatar(1) };
const ari = { id: 3, login: "ari", title: "Ari Patel", avatarUrl: storyAvatar(2) };
const sam = { id: 4, login: "sam", title: "Sam Reed", avatarUrl: storyAvatar(4) };
const bot = { id: 5, login: "atlas-ci", title: "Atlas CI" };
type Person = typeof bot & { avatarUrl?: string };

function person(provider: string, { id, login, title, avatarUrl }: Person) {
	return {
		id,
		login,
		reference: exampleReference({
			provider,
			kind: "person",
			id: String(id),
			title,
			nativeLabel: login,
			avatarUrl,
		}),
	} satisfies UserInfo;
}

function at(day: number, hour: number, minute: number) {
	return new Date(Date.UTC(2026, 11, day, hour, minute));
}

function repository(id: number, provider: string, path: string) {
	return {
		id,
		hiddenFromContributions: false,
		reference: exampleReference({
			provider,
			kind: "scm.repository",
			id: String(id),
			nativeLabel: path,
			path,
		}),
	};
}

const routing = repository(1, "GITLAB", "atlas/routing");
const maps = repository(2, "GITHUB", "atlas/maps");

type CodeEvent = [kind: ActivityKind, actor: Person, occurredAt: Date];

function codeItem(
	id: number,
	repo: typeof maps,
	nativeLabel: string,
	title: string,
	events: [CodeEvent, ...CodeEvent[]],
) {
	const { provider } = repo.reference.origin;
	const [opening, author, createdAt] = events[0];
	const issue = opening === "ISSUE_OPENED";
	const merged = events.some(([kind]) => kind === "PULL_REQUEST_MERGED");
	const state = merged ? "MERGED" : "OPEN";
	const people = [...new Set(events.map(([, actor]) => actor))].map((actor) =>
		person(provider, actor),
	);
	const occurrences = events
		.map(([kind, actor, occurredAt]) => ({ kind, actorId: actor.id, occurredAt }))
		.reverse();
	const lastOccurredAt = occurrences[0]?.occurredAt ?? events[0][2];
	const actions = ACTIVITY_KINDS.flatMap((kind) => {
		const count = occurrences.filter((event) => event.kind === kind).length;
		return count ? [{ kind, count }] : [];
	});
	const work = {
		id,
		type: issue ? "ISSUE" : "PULL_REQUEST",
		repository: repo,
		author: person(provider, author),
		state,
		isDraft: false,
		createdAt,
		updatedAt: lastOccurredAt,
		reference: exampleReference({
			provider,
			id: String(id),
			kind: issue ? "scm.issue" : "scm.pull_request",
			nativeLabel,
			title,
			place: repo.reference,
			state: { code: state, name: merged ? "Merged" : "Open" },
		}),
	} satisfies WorkItem;
	return {
		id: `work:${id}`,
		itemId: String(id),
		hasLinkedWork: false,
		work,
		people,
		actions,
		occurrences,
		lastOccurredAt,
	};
}

const items = [
	codeItem(1219, routing, "!219", "Keep routes offline", [
		["PULL_REQUEST_OPENED", jo, at(10, 9, 12)],
		["CODE_COMMENTED", maya, at(10, 11, 3)],
		["REVIEW_APPROVED", maya, at(11, 16, 21)],
		["PULL_REQUEST_MERGED", jo, at(11, 16, 42)],
	]),
	{
		...codeItem(2219, maps, "#219", "Show the last known position", [
			["PULL_REQUEST_OPENED", maya, at(9, 11, 32)],
			["CODE_COMMENTED", bot, at(9, 12, 5)],
			["REVIEW_CHANGES_REQUESTED", ari, at(10, 15, 30)],
		]),
		outcome: {
			reviewId: "2204bb23-7e06-415d-bc55-09fdef3beff0",
			aboutYou: [],
			resultIds: [
				"9114548c-5874-458a-afaf-86429f0ab101",
				"9114548c-5874-458a-afaf-86429f0ab102",
				"9114548c-5874-458a-afaf-86429f0ab103",
			],
			recordedAt: at(11, 16, 15),
			counts: { MET: 2, NOT_MET: 1 },
		},
	},
	codeItem(2216, maps, "#216", "Date saved maps", [
		["PULL_REQUEST_OPENED", ari, at(8, 14, 48)],
		["REVIEW_APPROVED", maya, at(9, 8, 46)],
		["PULL_REQUEST_MERGED", ari, at(9, 9, 10)],
	]),
	codeItem(1215, routing, "!215", "Retry routes on reconnect", [
		["PULL_REQUEST_OPENED", maya, at(7, 9, 4)],
		["REVIEW_APPROVED", jo, at(8, 13, 10)],
		["PULL_REQUEST_MERGED", maya, at(8, 14, 20)],
	]),
	codeItem(2212, maps, "#212", "Missing pin at the tunnel exit", [
		["ISSUE_OPENED", bot, at(7, 14, 33)],
		["COMMENTED", ari, at(8, 10, 11)],
		["COMMENTED", maya, at(8, 10, 21)],
	]),
];

type SourceEvent = [kind: string, actor: Person, occurredAt: Date];

function sourceItem(
	reference: VisibleReference,
	events: [SourceEvent, ...SourceEvent[]],
	author?: Person,
): SourceActivity {
	const occurrences = events
		.map(([kind, actor, occurredAt]) => ({
			kind,
			actor: person(reference.origin.provider, actor).reference,
			occurredAt,
		}))
		.reverse();
	return {
		reference,
		author: author && person(reference.origin.provider, author).reference,
		itemId: reference.id,
		hasLinkedWork: false,
		lastOccurredAt: occurrences[0]?.occurredAt ?? events[0][2],
		occurrences,
		actions: [...new Set(occurrences.map(({ kind }) => kind))].map((kind) => ({
			kind,
			count: occurrences.filter((event) => event.kind === kind).length,
		})),
		omitted: 0,
	};
}

const sourceItems = [
	sourceItem(
		exampleReference({
			provider: "SLACK",
			kind: "chat.thread",
			id: "301",
			title: "Which map should we cache offline?",
			place: exampleReference({
				provider: "SLACK",
				kind: "chat.channel",
				id: "3",
				nativeLabel: "#field-tests",
			}),
		}),
		[
			["CREATED", sam, at(10, 10, 14)],
			["REPLIED", maya, at(10, 10, 32)],
			["REPLIED", sam, at(11, 12, 22)],
		],
		sam,
	),
	sourceItem(
		exampleReference({
			provider: "OUTLINE",
			kind: "docs.document",
			id: "401",
			title: "Test a route without a signal",
			state: { code: "PUBLISHED", name: "Published" },
			place: exampleReference({
				provider: "OUTLINE",
				kind: "docs.collection",
				id: "4",
				title: "Field manual",
			}),
		}),
		[
			["PUBLISHED", maya, at(8, 9, 6)],
			["REVISED", maya, at(11, 11, 32)],
		],
		maya,
	),
	sourceItem(
		exampleReference({
			provider: "FIGMA",
			kind: "design.board",
			sourceKey: "submission:FIGMA",
			id: "501",
			title: "Trail planning",
			noun: { one: "FigJam board", many: "FigJam boards" },
		}),
		[["SUBMITTED", ari, at(9, 14, 11)]],
	),
];

export const atlasWeek = {
	period: {
		kind: "custom",
		from: new Date(2026, 11, 7),
		to: new Date(2026, 11, 13),
	} satisfies ActivityPeriod,
	items,
	sourceItems,
};
export const atlasReaderId = maya.id;

export const atlasPage = [
	...atlasWeek.sourceItems,
	...atlasWeek.items.map((scm) => ({
		scm,
		reference: scm.work.reference,
		itemId: scm.itemId,
		hasLinkedWork: scm.hasLinkedWork,
		occurrences: scm.occurrences,
		actions: scm.actions,
		omitted: 0,
	})),
];
