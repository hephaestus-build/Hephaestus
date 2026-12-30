import { useSearch } from "@tanstack/react-router";
import { startOfWeek, startOfDay } from "date-fns";
import { BuildingIcon, HashIcon, FolderGit2Icon, FolderIcon, BookOpenIcon } from "lucide-react";
import { useState, type ComponentProps } from "react";
import { expect, screen, within, fn, spyOn } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { GitHubDetail, VisibleReference } from "@/api/types.gen";
import { WorkItemDetails, type WorkItemState } from "@/areas/work/items/WorkItemDetails";
import {
	parseDetailStack,
	stackInSearch,
	type DetailStackEntry,
} from "@/components/patterns/details/drawer/detail-stack";
import { DetailDrawerHeader } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { DrawerBody, DrawerTitle } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import type { LibraryAdapter } from "@/integrations/define-integration";
import { GitHubComment } from "@/integrations/github/components/Comment";
import { WorkPage } from "@/integrations/github/components/WorkPage";
import { placeName, refKey, refText } from "@/integrations/items/ladder";

import type { WherePlace } from "@/integrations/places/Where";
import { adapters, useArtwork } from "@/integrations/registry";
import { dayAfterInstant } from "@/lib/date-range-search";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isAvailableReference } from "@/lib/item-reference";
import { capitalise } from "@/lib/text";
import {
	board,
	issue,
	merge,
	notes,
	pull,
	thread,
	quillroom,
} from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { settledDrawerPanel } from "@/stories/overlay";
import { storyAvatar } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import { worldPeople } from "@/stories/work-people";
import { selectItem } from "@/stories/world/world-api";
import { buildWorld, type World } from "@/stories/world/world-model";
import { seenBy, viewersOf } from "@/stories/world/world-viewer";
import type { ActivityPeriod } from "./activity-period";
import { ACTIVITY_RANGE_DEFS } from "./activity-range";
import { weekStarts } from "./activity-tally";
import { WorkHistory } from "./WorkHistory";
import {
	WorkspacePeopleList,
	workspaceLinks,
	WorkspacePersonWork,
	WorkspacePeopleTable,
	type WorkspacePeople,
	latestActivityFirst,
} from "./WorkspacePeopleTable";

const names = [
	"Maya Chen",
	"Jo Kim",
	"Ari Patel",
	"Sam Reed",
	"Lena Ortiz",
	"Noah Klein",
	"Imani Cole",
	"Finn Weber",
	"Zoe Tran",
	"Emil Bauer",
	"Sara Ali",
	"Leo Silva",
	"Jo Kim",
	"Alexandra Papadopoulou",
	"Luis Rios",
	"Tara Singh",
	"Nora Albers",
	"Yuki Mori",
	"Clara Kent",
	"Theo Meyer",
];
const changes = [
	"Save offline routes",
	"Keep the last stop",
	"Retry interrupted downloads",
	"Skip duplicate waypoints",
	"Cache the elevation profile",
	"Restore saved places",
	"Show a detour",
	"Import ferry timetables",
	"Preview the route",
	"Handle missing coordinates",
	"Simplify the map legend",
	"Add cycle routes",
	"Improve stop search",
	"Display distance in miles",
	"Validate survey entries",
	"Export GPS tracks",
	"Read cached landmarks",
	"Test the map projection",
	"Reduce tile size",
	"Repair broken route links",
	"Load contours in parallel",
	"Flag missing consent",
	"Add accessible station labels",
	"Support overnight journeys",
	"Handle circular routes",
];
const threads = [
	"Which tiles should we cache?",
	"Who can test the ferry route?",
	"Can we share the GPS tracks?",
	"Where should we run the pilot?",
	"Which phones support offline maps?",
];
const documents = [
	"Offline maps guide",
	"Field study protocol",
	"Interview notes",
	"Participant consent",
	"Map data dictionary",
];
const boards = [
	"Journey map",
	"Study planning",
	"Workshop sketches",
	"Survey flow",
	"Map legend variants",
];
const issues = [
	"Route disappears after a restart",
	"Ferry times use UTC",
	"Map labels overlap",
	"Missing cycle paths",
	"Zoom resets on rotation",
];
const offlineComment =
	"The route still loads after I switch off Wi-Fi. Can we keep the elevation profile too?";
const range = "30d";
const initialPeriod: ActivityPeriod = { kind: "preset", preset: range };
const verdicts = ["REVIEW_APPROVED", "REVIEW_CHANGES_REQUESTED", "REVIEW_COMMENTED"];
const from = daysBefore(ACTIVITY_RANGE_DEFS[range].days);
const to = minutesBefore(0);
const tools = [pull, merge, thread, notes, board];
const article = exampleReference({
	provider: quillroom.provider,
	id: "article-1",
	kind: "docs.article",
	title: "A field guide to offline navigation",
	path: "Research bulletin",
	url: "https://quill.example.org/articles/1",
});
const quill: LibraryAdapter = {
	...quillroom,
	activityMeasures: [
		{
			kind: article.kind,
			label: "Articles",
			icon: quillroom.mark,
			eventLabels: { PUBLISHED: "Published" },
		},
	],
};
const repositories = ["atlas-lab/maps", "field-research/surveys", "open-mobility/routing"];
const projects = ["geo-lab/tiles", "transit-models/routes"];
const requestStates = new Map([
	[4, { code: "DRAFT", name: "Draft" }],
	[9, { code: "MERGED", name: "Merged" }],
	[13, { code: "CLOSED", name: "Closed" }],
	[14, { code: "MERGED", name: "Merged" }],
	[17, { code: "CLOSED", name: "Closed" }],
]);
function codeItem(source: VisibleReference, index: number, problem = false): VisibleReference {
	const paths = source === merge ? projects : repositories;
	const path = paths[index % paths.length] ?? "atlas-lab/maps";
	const id = String((problem ? 41 : 124) + index);
	const original = problem ? issue : source;
	const { origin } = source;
	const gitLabPath = problem ? "-/issues" : "-/merge_requests";
	const gitHubPath = problem ? "issues" : "pull";
	const titleList = problem ? issues : changes;
	return {
		...original,
		id,
		itemId: String((source === merge ? 20_000 : 10_000) + (problem ? 5000 : 0) + index),
		origin,
		place: exampleReference({
			...origin,
			kind: source === merge ? "scm.project" : "scm.repository",
			id: path,
			nativeLabel: path,
		}),
		title: titleList[index % titleList.length],
		nativeLabel: original.nativeLabel?.replace(/\d+$/u, id),
		state: (problem || (source === merge && index === 9)
			? undefined
			: requestStates.get(index)) ?? { code: "OPEN", name: "Open" },
		url: `https://${origin.host ?? "git.example.org"}/${path}/${source === merge ? gitLabPath : gitHubPath}/${id}`,
	};
}
function nativeItem(base: VisibleReference, index: number): VisibleReference {
	const titles =
		new Map([
			[thread, threads],
			[notes, documents],
			[board, boards],
			[
				article,
				[
					"A field guide to offline navigation",
					"Publishing map data",
					"Anonymizing field notes",
					"Using the field kit",
				],
			],
		]).get(base) ?? documents;
	return {
		...base,
		itemId: String(30_000 + 1000 * [...tools, article].indexOf(base) + (index % titles.length)),
		id: String(index % titles.length),
		title: titles[index % titles.length],
		url: `${base.url ?? "https://work.example.org"}/${index % titles.length}`,
	};
}
interface SamplePlace extends WherePlace {
	provider: string;
	path?: string;
	children?: SamplePlace[];
}
function samplePlaces(connected: LibraryAdapter[]): SamplePlace[] {
	return connected.flatMap((tool): SamplePlace[] => {
		const { provider, mark } = tool;
		const root = { provider, mark, icon: BuildingIcon };
		const paths = new Map([
			[pull.origin.provider, repositories],
			[merge.origin.provider, projects],
		]).get(provider);
		if (paths) {
			return paths.map((path, index) => {
				const [org, repo] = path.split("/");
				const key = `connection:${provider}/${index}`;
				return {
					...root,
					key,
					name: org ?? path,
					path,
					children: [
						{ key: `location:${key}`, provider, path, name: repo ?? path, icon: FolderGit2Icon },
					],
				};
			});
		}
		if (provider === thread.origin.provider) {
			return [
				{
					...root,
					key: "workspace:s",
					name: "Atlas chat",
					children: [{ key: "channel:124", name: "#maps", icon: HashIcon, provider }],
				},
			];
		}
		if (provider === notes.origin.provider) {
			return [
				{
					...root,
					key: "workspace:o",
					name: "Atlas library",
					children: [{ key: "collection:45", name: "Field notes", icon: FolderIcon, provider }],
				},
			];
		}
		if (provider === article.origin.provider) {
			return [
				{
					...root,
					key: "workspace:q",
					name: "Quillroom",
					children: [
						{ key: "publication:15", name: "Research bulletin", icon: BookOpenIcon, provider },
					],
				},
			];
		}
		return [
			{
				key: `source:${provider}`,
				provider,
				name: tool.openIn?.(board.kind) ?? tool.name,
				icon: mark,
			},
		];
	});
}

function scopedRows(rows: WorkspacePeople["people"], place?: SamplePlace) {
	if (!place) {
		return rows;
	}
	const { provider, path } = place;
	function matches(item: VisibleReference) {
		return item.origin.provider === provider && (path === undefined || placeName(item) === path);
	}
	return rows
		.flatMap((row) => {
			const events = row.events.filter((event) => matches(event.reference));
			const cells = row.cells
				.map((cell) => ({
					...cell,
					items: cell.items.filter(
						({ reference }) => isAvailableReference(reference) && matches(reference),
					),
				}))
				.filter((cell) => cell.items.length > 0);
			const current = row.current.filter((item) => matches(item.reference));
			if (events.length === 0 && cells.length === 0 && current.length === 0) {
				return [];
			}
			return [
				{
					...row,
					accounts: row.accounts.filter((account) => account.origin.provider === place.provider),
					events,
					cells,
					current,
					lastWork: events[0],
					linkAccount: undefined,
				},
			];
		})
		.sort(
			(a, b) => (b.lastWork?.occurredAt.getTime() ?? 0) - (a.lastWork?.occurredAt.getTime() ?? 0),
		);
}
function sample(
	sources: VisibleReference[],
	size = names.length,
	place?: SamplePlace,
	period: ActivityPeriod = initialPeriod,
): WorkspacePeople {
	const startDate =
		period.kind === "custom"
			? period.from
			: daysBefore(period.preset === "all" ? 30 : ACTIVITY_RANGE_DEFS[period.preset].days);
	const endDate =
		period.kind === "custom"
			? new Date(Math.min(dayAfterInstant(period.to).getTime(), to.getTime()))
			: to;
	const connectedTools = [...adapters, quill].filter(
		(tool) =>
			sources.some((source) => source.origin.provider === tool.provider) &&
			(!place || place.provider === tool.provider),
	);
	function person(index: number, name: string): WorkspacePeople["people"][number] {
		const base = sources[index % sources.length] ?? pull;
		const { provider } = base.origin;
		const code = base.kind === ITEM_KIND.pullRequest;
		const account = (ref: VisibleReference, handle: string) =>
			exampleReference({
				...ref.origin,
				id: String(index),
				title: name,
				kind: "account",
				nativeLabel: `@${handle}`,
				avatarUrl: storyAvatar(index),
			});
		const linked = index === 0 && sources.includes(merge) && sources.includes(pull);
		const accounts = [account(base, `${(name.split(" ")[0] ?? name).toLowerCase()}${index}`)];
		if (linked) {
			accounts.push(account(merge, "mchen"));
		}
		const occurredAt = minutesBefore(5 + index * Math.min(index, 60) * 8);
		const reviewOnly = code && index === 1;
		const changesNow =
			code && !reviewOnly
				? Array.from({ length: index === 6 ? 5 : 1 }, (_, i) => codeItem(base, index + i))
				: [];
		const reference = changesNow[0] ?? nativeItem(base, Math.floor(index / sources.length));
		const cells = [
			{
				provider,
				kind: base.kind,
				items: code
					? changesNow
					: Array.from({ length: 1 + (index % 4) }, (_, offset) =>
							nativeItem(base, Math.floor(index / sources.length) + offset),
						),
			},
		];
		const reviewItems = Array.from(
			{ length: [3, 1, 2, 4, 5, 7, 14][index] ?? 1 + (index % 5) },
			(_, i) => codeItem(base, index + i + 7),
		);
		if (code) {
			cells.push({ provider, kind: ITEM_KIND.pullRequestReview, items: reviewItems });
			if (index % 3 !== 1 && !reviewOnly) {
				cells.push({ provider, kind: ITEM_KIND.issue, items: [codeItem(base, index, true)] });
			}
		}
		if (linked) {
			cells.push({
				provider: merge.origin.provider,
				kind: merge.kind,
				items: [codeItem(merge, 4)],
			});
		}
		if (sources.includes(thread) && sources.includes(notes) && (index === 3 || index === 5)) {
			accounts.push(account(thread, `atlas-${index}`));
			cells.push({
				provider: thread.origin.provider,
				kind: thread.kind,
				items: [nativeItem(thread, 1), nativeItem(thread, 3)],
			});
		}
		if (index === 19) {
			return {
				key: String(index + 1),
				name,
				own: false,
				accounts,
				cells: [],
				current: [],
				events: [],
			};
		}
		const lastReview = code && index % 2 === 1 ? reviewItems[0] : undefined;
		const native = new Map([
			[thread, "REPLIED"],
			[board, "SUBMITTED"],
			[notes, "REVISED"],
			[article, "PUBLISHED"],
		]);
		const opened = index % 5 === 0 ? "CODE_COMMENTED" : "PULL_REQUEST_OPENED";
		const lastKind = lastReview ? "REVIEW_APPROVED" : opened;
		const lastWork = {
			provider,
			kind: native.get(base) ?? lastKind,
			occurredAt,
			reference: lastReview ?? reference,
		};
		const history = cells.flatMap((cell, position) =>
			cell.items.map((item, offset) => {
				const days = 2 + ((index * 3 + position * 13 + offset * 7) % 28);
				const action = cell.kind === ITEM_KIND.issue ? "ISSUE_OPENED" : "PULL_REQUEST_OPENED";
				const review =
					cell.provider === merge.origin.provider
						? "REVIEW_APPROVED"
						: (verdicts[offset % verdicts.length] ?? "REVIEW_COMMENTED");
				return {
					provider: cell.provider,
					kind:
						native.get(
							sources.find((source) => source.origin.provider === cell.provider) ?? base,
						) ?? (cell.kind === ITEM_KIND.pullRequestReview ? review : action),
					occurredAt: daysBefore(days),
					reference: item,
				};
			}),
		);

		const events = [
			lastWork,
			...(index === 0 && code ? [{ ...lastWork, kind: "COMMENTED" }] : []),
			...history
				.filter(
					(event) =>
						(refKey(event.reference) !== refKey(lastWork.reference) ||
							lastKind === "CODE_COMMENTED") &&
						event.occurredAt < occurredAt,
				)
				.sort((a, b) => b.occurredAt.getTime() - a.occurredAt.getTime()),
		].filter((event) => event.occurredAt >= startDate && event.occurredAt <= endDate);
		const counted = cells.map((cell) => {
			const items = cell.items.flatMap((item) => {
				const event = events.find(
					(action) =>
						refKey(action.reference) === refKey(item) &&
						action.kind.startsWith("REVIEW_") === (cell.kind === ITEM_KIND.pullRequestReview),
				);
				if (!event) {
					return [];
				}
				const authorIndex = (Number(item.id) - 124) % names.length;
				const authorName = names[authorIndex];
				const author =
					authorName === undefined
						? undefined
						: { name: authorName, avatarUrl: storyAvatar(authorIndex) };
				return [
					{
						reference: item,
						review: cell.kind === ITEM_KIND.pullRequestReview ? { event, author } : undefined,
					},
				];
			});
			return { ...cell, items };
		});
		const current = changesNow
			.filter((item) => item.state?.code === "OPEN" || item.state?.code === "DRAFT")
			.map((item, i) => ({
				reference: item,
				request:
					index % 5 === 0 && i === 0 && index < 20
						? { reviewer: names[index + 1], since: index === 5 ? undefined : daysBefore(2) }
						: undefined,
			}));
		return {
			key: String(index + 1),
			name,
			own: index === 1,
			linkAccount: index === 1 && sources.includes(thread) ? "Slack" : undefined,
			accounts,
			lastWork: events[0],
			cells: counted.filter((cell) => cell.items.length > 0),
			current,
			events,
		};
	}
	const members = Array.from({ length: size }, (_, index) =>
		person(
			index,
			(names[index % names.length] ?? "Ari") + (index >= names.length ? ` ${index}` : ""),
		),
	);
	if (sources.includes(pull) && sources.includes(merge) && sources.length === tools.length) {
		const actor = members[5];
		if (actor && minutesBefore(215) >= startDate && minutesBefore(215) <= endDate) {
			const merged = {
				provider: pull.origin.provider,
				kind: "PULL_REQUEST_MERGED",
				occurredAt: minutesBefore(215),
				reference: codeItem(pull, 9),
			};
			actor.events.splice(1, 0, merged);
		}
		const closer = members[10];
		if (closer && minutesBefore(870) >= startDate && minutesBefore(870) <= endDate) {
			closer.events.splice(1, 0, {
				provider: pull.origin.provider,
				kind: "PULL_REQUEST_CLOSED",
				occurredAt: minutesBefore(870),
				reference: codeItem(pull, 13),
			});
		}
	}
	const people = scopedRows(members, place);
	const linked = members.slice(0, 4);
	const references = [
		...linked.flatMap((row) => (row.lastWork ? [row.lastWork.reference] : [])),
		codeItem(sources[0] ?? pull, 0, true),
	];
	const events = people
		.flatMap((row) => row.events.map((event) => ({ ...event, name: row.name, personKey: row.key })))
		.sort((a, b) => b.occurredAt.getTime() - a.occurredAt.getTime());
	const byItem = new Map<string, typeof events>();
	for (const event of events) {
		const key = refKey(event.reference);
		byItem.set(key, [...(byItem.get(key) ?? []), event]);
	}
	const participants = (reference: VisibleReference) => {
		const actions = byItem.get(refKey(reference)) ?? [];
		return [...new Set(actions.map((event) => event.personKey))].flatMap((key) => {
			const row = people.find((candidate) => candidate.key === key);
			return row
				? [
						{
							name: row.name,
							key,
							avatarUrl: row.accounts[0]?.avatarUrl,
							actions: actions.filter((event) => event.personKey === key),
						},
					]
				: [];
		});
	};
	const groups = [references];
	if (
		sources.includes(notes) &&
		sources.includes(thread) &&
		sources.includes(pull) &&
		sources.includes(merge)
	) {
		for (const [index, extra] of [5, 10, 15, 12].entries()) {
			groups.push([
				codeItem(pull, extra),
				nativeItem(thread, index + 1),
				nativeItem(notes, index + 1),
			]);
		}
	}
	const connected = groups
		.map((group) => group.filter((item) => byItem.has(refKey(item))))
		.filter((group) => group.length > 1);
	const linkedKeys = new Set(connected.flatMap((group) => group.slice(1).map(refKey)));
	const current = people.flatMap((row) => row.current);
	const words = new Map([
		[
			refKey(codeItem(pull, 9)),
			"Keep the last known position when the device loses its GPS signal.",
		],
		[refKey(codeItem(pull, 13)), "We’ll keep kilometres as the default after the pilot."],
		[refKey(codeItem(merge, 4)), "Read the elevation profile from the same cache as the route."],
		[refKey(codeItem(pull, 0)), offlineComment],
		[refKey(codeItem(merge, 8)), "The preview now matches the saved route."],
		[
			refKey(codeItem(pull, 5)),
			"Restore saved places from the local cache when the network is down.",
		],
		[refKey(codeItem(pull, 12)), "The station name now matches even when the query omits accents."],
		[
			refKey(codeItem(merge, 6)),
			"Show the detour before the next turn and keep the original route visible.",
		],
		[refKey(codeItem(pull, 10)), "Remove duplicate symbols from the legend on narrow screens."],
		[refKey(codeItem(pull, 15)), "Export only the points that participants agreed to share."],
		[
			refKey(nativeItem(board, 0)),
			"Added the steps between planning a trip and boarding the ferry.",
		],
	]);
	const messages = [
		"Let’s keep the tiles for the whole route.",
		"I can test the ferry crossing on Friday.",
		"Please remove the home coordinates first.",
		"The pilot starts at the north entrance.",
		"The shared phones have limited storage.",
	];
	const paragraphs = [
		"Save a route before leaving the network.",
		undefined,
		"Two participants searched by station name.",
		"Participants can withdraw their tracks.",
		"Distances are stored in metres.",
	];
	const items = [...byItem.values()].flatMap(([latest]) => {
		if (!latest || linkedKeys.has(refKey(latest.reference))) {
			return [];
		}
		const group = connected.find(
			(set) => set[0] !== undefined && refKey(set[0]) === refKey(latest.reference),
		);
		const related =
			group?.slice(1).map((reference) => {
				const common = { reference, participants: participants(reference) };
				const target = latest.reference.noun.one;
				if (reference.kind === ITEM_KIND.issue) {
					return { ...common, label: `This ${target} closes the issue` };
				}
				if (reference.url === undefined) {
					return { ...common, label: `Links to this ${target}` };
				}
				if (reference.kind === thread.kind) {
					return {
						...common,
						label: `Slack message links to this ${target}`,
						url: `${reference.url}#message-${reference.id}`,
						excerpt: messages[Number(reference.id)],
					};
				}
				if (reference.kind === notes.kind) {
					return {
						...common,
						label: `Outline document links to this ${target}`,
						url: reference.url,
						excerpt: paragraphs[Number(reference.id)],
					};
				}
				return {
					...common,
					label: `${reference.origin.name} ${reference.noun.one} links to this ${target}`,
					url: `${reference.url}#description`,
					excerpt: words.get(refKey(reference)),
				};
			}) ?? [];
		return [
			{
				latest,
				participants: participants(latest.reference),
				excerpt: words.get(refKey(latest.reference)),
				related,
				request: current.find((item) => refKey(item.reference) === refKey(latest.reference))
					?.request,
			},
		];
	});
	const starts = weekStarts(startDate, endDate);
	const weeks = starts.flatMap((start, i) =>
		connectedTools.flatMap((tool) =>
			(tool.activityMeasures ?? []).map(({ kind }) => {
				const next = starts[i + 1];
				const work = events.filter(
					(event) =>
						event.provider === tool.provider &&
						event.occurredAt >= start &&
						(!next || event.occurredAt < next) &&
						(event.kind.startsWith("REVIEW_")
							? ITEM_KIND.pullRequestReview
							: event.reference.kind) === kind,
				);
				return {
					start,
					provider: tool.provider,
					kind,
					items: [
						...new Map(work.map((event) => [refKey(event.reference), event.reference])).values(),
					],
				};
			}),
		),
	);
	const timings = connectedTools.flatMap((tool) => {
		const source = [pull, merge].find((candidate) => candidate.origin.provider === tool.provider);
		if (!source || size === 0) {
			return [];
		}
		const samples =
			source === pull
				? [
						[6, null, 9, 16, 5, 12],
						[23, 32, 28, 40, 18, 29],
					]
				: [
						[11, 8, 7, 14, 9, 6],
						[28, 19, 21, 30, 26, 17],
					];
		return samples.map((hours, index) => ({
			tool,
			measure: {
				kind: index === 0 ? "first-review" : "merge",
				label: index === 0 ? "Time to first review" : "Time to merge",
			},
			points: starts.map((start, position) => {
				const incomplete = source === merge && position === 0;
				const value = incomplete ? null : (hours[position] ?? null);
				const paths = source === pull ? repositories : projects;
				const offset =
					place?.path === undefined
						? position
						: paths.indexOf(place.path) + position * paths.length;
				const request = codeItem(source, 48 + offset);
				const reference = { ...request, state: { code: "MERGED", name: "Merged" } };
				return { start, value, incomplete, items: value === null ? [] : [reference] };
			}),
		}));
	});
	return {
		period,
		timings,
		from: startDate,
		to: endDate,
		tools: connectedTools,
		showPlaces: true,
		people: [...people].sort(latestActivityFirst),
		connected,
		items,
		weeks,
		automation: size > 0 ? scopedRows([person(25, "Atlas CI")], place) : [],
		latest: people
			.slice(0, 3)
			.flatMap((row) => (row.lastWork ? [{ ...row.lastWork, name: row.name }] : [])),
	};
}
const data = { ...sample(tools), since: minutesBefore(300) };
const github = sample([pull]);
function sampleItem(
	reference: VisibleReference,
	workspace: WorkspacePeople,
): Omit<Extract<WorkItemState, { status: "ready" }>, "links"> {
	const events = [...workspace.people, ...workspace.automation]
		.flatMap((row) =>
			row.events
				.filter((event) => event.reference.itemId === reference.itemId)
				.map(({ kind, occurredAt, provider }) => ({
					kind,
					occurredAt,
					actor: row.accounts.find((account) => account.origin.provider === provider),
				})),
		)
		.sort((a, b) => b.occurredAt.getTime() - a.occurredAt.getTime());
	const item = {
		status: "ready",
		reference,
		asOf: workspace.to,
		history:
			events.length > 0 ? (
				<WorkHistory provider={reference.origin.provider} events={events} />
			) : undefined,
	} as const;
	if (refKey(reference) !== refKey(codeItem(pull, 0))) {
		return item;
	}
	const author = workspace.people
		.find((row) => row.key === "1")
		?.accounts.find((account) => account.origin.provider === reference.origin.provider);
	if (!author) {
		return item;
	}
	const detail = {
		work: {
			id: 124,
			type: "PULL_REQUEST",
			state: "OPEN",
			isDraft: false,
			reference,
			author: { id: 1, login: "maya0", reference: author },
			createdAt: daysBefore(2),
			updatedAt: minutesBefore(5),
		},
		sourceBranch: "offline-routes",
		targetBranch: "main",
		labels: [],
		body: "Save the route on the device so you can open it without a connection.",
		discussions: {
			partial: false,
			threads: [
				{
					id: "1",
					comments: [
						{
							id: "12",
							author,
							createdAt: minutesBefore(5),
							body: offlineComment,
							url: reference.url === undefined ? undefined : `${reference.url}#discussion_r12`,
						},
					],
				},
			],
		},
	} satisfies GitHubDetail;
	return {
		...item,
		work: detail.work,
		renderItem: (parts) => <WorkPage detail={detail} {...parts} />,
		feedback: (
			<InlineLink render={<DetailStackLink entry={{ kind: "part", id: "comment:12" }} />}>
				Open comment on offline use
			</InlineLink>
		),
		review: {
			recordedAt: minutesBefore(15),
			reviewedPerson: { id: "1", displayName: "Maya Chen" },
			counts: { NOT_MET: 1 },
			results: [
				{
					resultId: "144",
					practiceName: "Test offline use",
					outcome: "NOT_MET",
					explanation:
						"The test saves a route while connected. Turn off the network and check that the saved route still opens.",
				},
			],
			link: <DetailStackLink entry={{ kind: "result", id: "144" }} />,
		},
	};
}
function WorldItemPanel({ world, reference }: { world: World; reference: VisibleReference }) {
	const artwork = useArtwork(reference.origin.provider);
	const { detail } = selectItem(world, reference.id);
	if (!detail) {
		return null;
	}
	const native = artwork?.workDetail?.(detail, 3);
	return (
		<WorkItemDetails
			frame="panel"
			state={{
				status: "ready",
				...native,
				reference,
				asOf: detail.asOf,
				discussion: detail.discussion,
				links: [],
				history:
					detail.history.length > 0 ? (
						<WorkHistory
							provider={reference.origin.provider}
							events={detail.history}
							omitted={detail.omitted}
							discussions={native?.discussions}
						/>
					) : undefined,
			}}
		/>
	);
}
function WorkspaceExample({
	world,

	overview = false,
	...args
}: ComponentProps<typeof WorkspacePeopleTable> & {
	world?: World;

	overview?: boolean;
}) {
	const [showAll, setShowAll] = useState(false);
	const [where, setWhere] = useState(args.where.value);
	const [period, setPeriod] = useState(args.data.period);
	const places = samplePlaces(args.data.tools);
	const selected = places
		.flatMap((root) => [root, ...(root.children ?? [])])
		.find((place) => place.key === where);
	const sources = [...tools, article].filter((source) =>
		args.data.tools.some((tool) => tool.provider === source.origin.provider),
	);
	const result =
		selected || period !== args.data.period
			? sample(sources, args.data.people.length, selected, period)
			: args.data;
	const references = [
		...result.items.flatMap((entry) => [
			entry.latest.reference,
			...entry.related.map((link) => link.reference),
		]),
		...[...result.people, ...result.automation].flatMap((row) => [
			...row.events.map((event) => event.reference),
			...row.current.map((entry) => entry.reference),
			...Object.values(row.weekly ?? {}).flatMap((weeks) =>
				weeks.flatMap((week) => week.items.map((item) => item.reference)),
			),
			...row.cells.flatMap((cell) =>
				cell.items.map((item) => item.reference).filter(isAvailableReference),
			),
		]),
		...result.timings.flatMap((series) => series.points.flatMap((point) => point.items)),
	];
	const byId = new Map(references.map((reference) => [reference.itemId, reference]));
	const stack = useSearch({
		strict: false,
		select: (search) =>
			parseDetailStack(stackInSearch(search.detail), ["person", "item", "part", "result", "place"]),
	});
	const { close } = useDetailStack();
	const people = [...result.people, ...result.automation];
	function labelOf(entry: DetailStackEntry) {
		if (entry.kind === "person") {
			return people.find((row) => row.key === entry.id)?.name ?? "Person";
		}
		if (entry.kind === "place") {
			return world?.places.find((place) => place.id === entry.id)?.name ?? "Repository";
		}
		const reference = byId.get(entry.id);
		return reference ? refText(reference, "named") : "Work";
	}
	const pathAt = levelPathAt(stack, { pageLabel: "Work", labelOf });
	const { since } = args.data;
	const recent = result.latest.filter((event) => since === undefined || event.occurredAt > since);
	return (
		<Stateful initial={args.view ?? "people"}>
			{(view, setView) => (
				<>
					{world ? (
						<WorkspacePeopleList
							allPeopleLink={
								overview && !showAll ? (
									<button type="button" onClick={() => setShowAll(true)} />
								) : undefined
							}
							{...workspaceLinks}
							selectedKey={stack.find((entry) => entry.kind === "person")?.id}
							state={{ status: "ready", ...result }}
						/>
					) : (
						<WorkspacePeopleTable
							{...args}
							data={{
								...result,
								since: recent.length === 0 ? undefined : since,
								latest: recent.length === 0 ? result.latest : recent,
							}}
							where={{
								places,
								value: where,
								onChange: (key) => {
									setWhere(key);
									args.where.onChange(key);
								},
							}}
							view={view}
							onViewChange={setView}
							onPeriodChange={setPeriod}
						/>
					)}
					<DetailDrawerStack stack={stack} onClose={close}>
						{(entry, drawer) => {
							const at = { nested: drawer.nested, path: pathAt(drawer) };
							if (entry.kind === "place" && world) {
								const place = world.places.find((candidate) => candidate.id === entry.id);
								if (place) {
									return (
										<>
											<LevelHeader
												{...at}
												current={capitalise(place.noun.one)}
												title={place.name}
											/>
											<DrawerBody data-agent-hidden>
												<WorkspacePeopleList
													{...workspaceLinks}
													state={{ status: "ready", ...worldPeople(world, place.id) }}
												/>
											</DrawerBody>
										</>
									);
								}
							}
							const person = people.find((row) => row.key === entry.id);
							if (entry.kind === "person" && person) {
								return (
									<>
										<LevelHeader {...at} current="Person" title={person.name} />
										<DrawerBody data-agent-hidden>
											<WorkspacePersonWork data={result} person={person} />
										</DrawerBody>
									</>
								);
							}
							const reference = byId.get(entry.id);
							if (entry.kind === "item" && reference) {
								const group = result.connected.find((set) =>
									set.some((other) => refKey(reference) === refKey(other)),
								);
								const links =
									group?.flatMap((other) => {
										const id = other.itemId;
										return id !== undefined && id !== entry.id
											? [
													{
														reference: other,
														label: "Related",
														link: <DetailStackLink entry={{ kind: "item", id }} />,
													},
												]
											: [];
									}) ?? [];
								return (
									<>
										<DetailDrawerHeader {...at} current={capitalise(reference.noun.one)}>
											<DrawerTitle render={<span />} className="sr-only" data-agent-hidden>
												{labelOf(entry)}
											</DrawerTitle>
										</DetailDrawerHeader>
										<DrawerBody data-agent-hidden>
											<article>
												{world ? (
													<WorldItemPanel world={world} reference={reference} />
												) : (
													<WorkItemDetails
														frame="panel"
														state={{ ...sampleItem(reference, result), links }}
													/>
												)}
											</article>
										</DrawerBody>
									</>
								);
							}
							if (entry.kind === "part" && entry.id === "comment:12") {
								return (
									<>
										<LevelHeader {...at} current="Comment" title="Offline use" />
										<DrawerBody data-agent-hidden>
											<GitHubComment
												comment={{
													author: { kind: "person", login: "maya0", name: "Maya Chen" },
													body: offlineComment,
												}}
											/>
										</DrawerBody>
									</>
								);
							}
							const review = sampleItem(codeItem(pull, 0), result).review?.results?.[0];
							if (entry.kind === "result" && review?.resultId === entry.id) {
								return (
									<>
										<LevelHeader {...at} current="Review" title={review.practiceName} />
										<DrawerBody data-agent-hidden>{review.explanation}</DrawerBody>
									</>
								);
							}
							return <LevelHeader {...at} current="Work unavailable" />;
						}}
					</DetailDrawerStack>
				</>
			)}
		</Stateful>
	);
}
const whereProps = { places: samplePlaces(data.tools), onChange: fn() };
const meta = preview.meta({
	component: WorkspacePeopleTable,
	parameters: { router: { initialUrl: "/w/atlas/work" } },
	args: {
		data,
		where: whereProps,
		onPeriodChange: fn(),
	},
	render: (args) => <WorkspaceExample {...args} />,
});
export const AllFiveTools = meta.story({
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(table).toBeVisible();
		const rows = within(table).getAllByRole("row");
		await expect(rows).toHaveLength(21);
		await expect(rows[1]).toHaveTextContent("Maya Chen");
		await expect(canvas.queryByText("Latest activity first")).toBeNull();
		await expect(within(table).getByRole("columnheader", { name: "Last activity" })).toBeVisible();
		await expect(
			within(canvas.getByRole("table", { name: "Automation" })).getByRole("columnheader", {
				name: "Person",
			}),
		).toBeVisible();
	},
});
export const ActivityColumn = meta.story({
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("columnheader", { name: "Last activity" })).toBeVisible();
		await expect(table.getAllByRole("columnheader")).toHaveLength(9);
		await expect(table.getByText("No activity in the last 30 days")).toBeVisible();
		const last = table.getAllByRole("row").find((row) => row.textContent.includes("You"));
		if (!last) {
			throw new Error("Missing reviewer");
		}
		await expect(last).toHaveTextContent(/geo-lab\/tiles.*Preview the route.*Approved/u);
	},
});
export const MoreOpenWork = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "+4 more open work for Imani Cole" }));
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Imani Cole" })).toBeVisible();
		await expect(panel.getByText("Repositories and channels")).toBeVisible();
	},
});
export const WeekDetails = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Maya Chen" }));
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Weekly activity")).toBeVisible();
		await expect(panel.getAllByText(/Week of/u).length).toBeGreaterThan(1);
		await expect(panel.queryByText("Items by tool")).toBeNull();
		const entry = panel
			.getAllByRole("listitem")
			.find((row) => row.textContent.includes("Save offline routes"));
		if (!entry) {
			throw new Error("Missing weekly pull request");
		}
		await expect(within(entry).getAllByRole("link")).toHaveLength(1);
		await expect(within(entry).getByRole("img", { name: /Commented on code$/u })).toBeVisible();
		await expect(within(entry).getByRole("img", { name: /· Commented$/u })).toBeVisible();
	},
});
export const PersonDrawer = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "People" });
		const { width } = table.getBoundingClientRect();
		const activity = within(table).getByRole("columnheader", { name: "Last activity" });
		await userEvent.click(canvas.getByRole("button", { name: "Since you last looked" }));
		await expect(canvas.getByRole("button", { name: "Since you last looked" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Since you last looked" }));
		await userEvent.click(canvas.getByRole("link", { name: "Maya Chen" }));
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText(/Review requested from Jo Kim/u)).toBeVisible();
		await expect(table.getBoundingClientRect().width).toBe(width);
		await expect(activity).toBeInTheDocument();
		await expect(table.querySelectorAll("tbody tr:first-child td")).toHaveLength(9);
		within(table).getByText("Selected person");
	},
});
export const DrawerPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Maya Chen" }));
		await expect(within(await settledDrawerPanel()).getByText("Last activity")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const ItemInDrawer = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Maya Chen" }));
		const panel = within(await settledDrawerPanel());
		const first = panel.getAllByRole("link", { name: /Save offline routes/u })[0];
		if (!first) {
			throw new Error("Missing current work");
		}
		await userEvent.click(first);
		await screen.findByText("Test offline use");
		const item = within(await settledDrawerPanel());
		await expect(item.getByText(offlineComment)).toBeVisible();
		await expect(item.getByRole("button", { name: "Maya Chen" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const CommentInDrawer = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Maya Chen" }));
		const person = within(await settledDrawerPanel());
		const first = person.getAllByRole("link", { name: /Save offline routes/u })[0];
		if (!first) {
			throw new Error("Missing current work");
		}
		await userEvent.click(first);
		const link = await screen.findByRole("link", { name: "Open comment on offline use" });
		await settledDrawerPanel();
		await userEvent.click(link);
		await screen.findByRole("heading", { name: "Offline use" });
		const comment = within(await settledDrawerPanel());
		await expect(comment.getByText(offlineComment)).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const ConnectedWork = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Maya Chen" }));
		const panel = within(await settledDrawerPanel());
		const first = panel.getAllByRole("link", { name: /Save offline routes/u })[0];
		if (!first) {
			throw new Error("Missing current work");
		}
		await userEvent.click(first);
		await screen.findByText("Test offline use");
		const item = within(await settledDrawerPanel());
		await userEvent.click(item.getByText("Offline maps guide"));
		await screen.findByRole("heading", { name: /^Offline maps guide/u });
		const guide = within(await settledDrawerPanel());
		await userEvent.click(guide.getByRole("button", { name: "Back" }));
		await screen.findByRole("link", { name: "Open review" });
		await userEvent.keyboard("{Escape}");
		await expect(await screen.findByRole("heading", { name: "Maya Chen" })).toBeVisible();
	},
});
export const ThisWeek = meta.story({
	args: {
		data: sample(tools, names.length, undefined, {
			kind: "custom",
			from: startOfWeek(to, { weekStartsOn: 1 }),
			to: startOfDay(to),
		}),
	},
	play: async ({ canvas, userEvent }) => {
		const week = canvas.queryByRole("radio", { name: "This week" });
		if (week) {
			await expect(week).toHaveAttribute("aria-checked", "true");
			await expect(
				canvas.queryByRole("button", { name: /Maya Chen · GitHub · Code reviews/u }),
			).toBeNull();
			await userEvent.click(canvas.getByRole("radio", { name: "30 days" }));
			await expect(
				canvas.getByRole("button", { name: "Maya Chen · GitHub · Code reviews, 3" }),
			).toBeVisible();
			await userEvent.click(week);
		} else {
			await expect(canvas.getByRole("combobox", { name: "Time range" })).toHaveTextContent(
				"This week",
			);
		}
		await expectNoPageOverflow();
	},
});
export const WaitingForReview = meta.story({
	play: async ({ canvas, userEvent }) => {
		const filter = canvas.getByRole("button", { name: "Review requested" });
		await userEvent.click(filter);
		await expect(canvas.getByRole("status", { name: "Results" })).toHaveTextContent(
			"4 of 20 people",
		);
		await expect(canvas.getAllByTitle(/Review requested from/u)).toHaveLength(4);
		await userEvent.click(filter);
		await expect(canvas.getByRole("status", { name: "Results" })).toHaveTextContent(/^20 people$/u);
		await userEvent.click(filter);
	},
});
export const Quillroom = meta.story({ args: { data: sample([...tools, article]) } });
export const GitHubOnly = meta.story({ args: { data: github } });
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});
export const GitLabOnly = meta.story({
	args: { data: sample([merge]) },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Maya Chen · GitLab · Code reviews, 3" }),
		);
		const popup = await screen.findByRole("dialog");
		await expect(within(popup).getAllByText("Approved")).toHaveLength(3);
		await expect(popup).toHaveTextContent("Finn Weber");
		await userEvent.keyboard("{Escape}");
	},
});
export const TwoAccounts = meta.story({
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByLabelText("Search people");
		await userEvent.type(field, "mchen");
		await expect(canvas.getByRole("status", { name: "Results" })).toHaveTextContent(
			"1 of 20 people",
		);
		await userEvent.clear(field);
		await userEvent.type(field, "Jo Kim");
		await expect(canvas.getByRole("status", { name: "Results" })).toHaveTextContent(
			"2 of 20 people",
		);
	},
});
export const NobodyActive = meta.story({ args: { data: sample(tools, 0) } });
export const ManyPeople = meta.story({ args: { data: sample(tools, 84) } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});
export const ReviewsOpen = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: /Maya Chen · GitHub · Code reviews/u }),
		);
		const popup = await screen.findByRole("dialog");
		await expect(within(popup).getByRole("button", { name: "Copy links" })).toBeVisible();
		await expect(within(popup).getAllByRole("listitem")).toHaveLength(3);
		await expect(popup).toHaveTextContent(/Finn Weber.*Approved/u);
		await expect(popup).toHaveTextContent(/Zoe Tran.*Changes requested/u);
		await expect(popup).toHaveTextContent(/Emil Bauer.*Reviewed with comments/u);
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.click(within(popup).getByRole("button", { name: "Copy links" }));
			await expect(write).toHaveBeenCalledWith(
				[7, 8, 9].map((index) => codeItem(pull, index).url).join("\n"),
			);
		} finally {
			write.mockRestore();
		}
	},
});

export const ReviewItem = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: /Maya Chen · GitHub · Code reviews/u }),
		);
		const popup = within(await screen.findByRole("dialog"));
		await userEvent.click(popup.getByRole("link", { name: /Import ferry timetables/u }));
		await expect(
			await screen.findByRole("dialog", { name: /Import ferry timetables/u }),
		).toBeVisible();
		await expect(
			within(await settledDrawerPanel()).getByRole("heading", { name: "History" }),
		).toBeVisible();
		await expect(screen.queryByRole("button", { name: "Copy links" })).toBeNull();
	},
});

export const Items = meta.story({
	args: { view: "timeline" },
	play: async ({ canvas, userEvent }) => {
		const list = within(canvas.getByRole("list", { name: "Work items" }));
		const more = canvas.getByRole("button", { name: "Show more" });
		await expect(
			list
				.getAllByRole("listitem")
				.filter((item) => item.parentElement?.getAttribute("aria-label") === "Work items"),
		).toHaveLength(15);
		await userEvent.click(more);
		await userEvent.click(more);
		await expect(canvas.queryByRole("button", { name: "Show more" })).toBeNull();
		await expect(list.getByText("This pull request closes the issue")).toBeVisible();
		await expect(list.getByText("Offline maps guide")).toBeVisible();
		await expect(
			list.getAllByRole("link", { name: /Slack message links to this pull request/u }),
		).toHaveLength(5);
		await expect(list.getAllByText("New", { exact: true }).length).toBeGreaterThan(1);
		const documentLinks = list.getAllByRole("link", {
			name: "Outline document links to this pull request",
		});
		await expect(
			documentLinks
				.map((link) => link.getAttribute("href") ?? "")
				.sort((a, b) => a.localeCompare(b)),
		).toEqual([0, 1, 2, 3, 4].map((id) => `https://notes.example.org/river/${id}`));
		const firstMessage = list.getAllByRole("link", {
			name: /Slack message links to this pull request/u,
		})[0];
		await expect(firstMessage).toHaveAttribute(
			"href",
			"https://chat.example.org/maps/p41/0#message-0",
		);
		const author = list.getAllByRole("button", { name: "Maya Chen" })[0];
		if (!author) {
			throw new Error("Missing participant");
		}
		await userEvent.hover(author);
		await expect(await screen.findByRole("tooltip")).toHaveTextContent("Commented on code");
		await userEvent.unhover(author);
		await expect(list.getAllByRole("img", { name: /Merged/iu })[0]).toBeVisible();
		await expect(list.getAllByRole("img", { name: /Closed/iu })[0]).toBeVisible();
		await expect(list.getAllByRole("img", { name: /Draft/iu })[0]).toBeVisible();
		const waiting = canvas.getByRole("button", { name: "Waiting for a review" });
		await userEvent.click(waiting);
		await expect(canvas.getByRole("status", { name: "Results" })).toHaveTextContent("4 of");
		await userEvent.click(waiting);
	},
});
export const Trends = meta.story({
	args: { view: "trends" },
	play: async ({ canvas, userEvent }) => {
		const pulls = within(canvas.getByRole("group", { name: "GitHub · Pull requests" }));
		await expect(canvas.getByRole("group", { name: "GitLab · Approvals" })).toBeVisible();
		const reviews = within(canvas.getByRole("group", { name: "GitHub · Time to first review" }));
		await expect(
			reviews.getByText(weekStarts(from, to).length === 5 ? "10.3 h" : "9 h"),
		).toBeVisible();
		await expect(reviews.getByRole("button", { name: /No events/u })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		const merges = within(canvas.getByRole("group", { name: "GitLab · Time to merge" }));
		await expect(merges.getByText("Partial")).toBeVisible();
		await expect(merges.getByRole("button", { name: /Partial/u })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		const buttons = pulls.getAllByRole("button");
		const index = buttons.findIndex((button) => button.getAttribute("aria-disabled") !== "true");
		const week = buttons[index];
		if (!week) {
			throw new Error("Missing current week");
		}
		await userEvent.hover(week);
		await expect(week).toHaveTextContent(/\d/u);
		week.focus();
		await expect(pulls.getByText(/Scale 0/u)).toBeVisible();
		await expect(merges.getByText(/Scale 0/u)).not.toBeVisible();
		const approvals = within(canvas.getByRole("group", { name: "GitLab · Approvals" }));
		await expect(approvals.getAllByRole("button")[index]).toHaveTextContent(/\d/u);
		await userEvent.click(week);
		await expect(await screen.findByRole("button", { name: "Copy links" })).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await userEvent.click(canvas.getByRole("tab", { name: "People" }));
		await expect(canvas.getByRole("table", { name: "People" })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Trends" }));
	},
});

export const Repository = meta.story({
	args: { where: { ...whereProps, value: "location:connection:GITHUB/0" } },
	play: async ({ canvas, userEvent }) => {
		const people = within(canvas.getByRole("table", { name: "People" }));
		await expect(people.getByRole("columnheader", { name: "Last activity" })).toBeVisible();
		await expect(people.queryByText("geo-lab/tiles")).toBeNull();
		await expect(
			canvas.getByRole("button", { name: "Maya Chen · GitHub · Code reviews, 1" }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Items" }));
		await expect(canvas.getByRole("button", { name: "maps" })).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Work items" })).not.toHaveTextContent(
			"open-mobility/routing",
		);
		await userEvent.click(canvas.getByRole("tab", { name: "Trends" }));
		await expect(canvas.getByRole("group", { name: "GitHub · Pull requests" })).toBeVisible();
		await expect(canvas.queryByRole("group", { name: "GitLab · Approvals" })).toBeNull();
		await userEvent.click(canvas.getByRole("tab", { name: "People" }));
	},
});
export const ChoosePlace = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		async function tree(current: string) {
			const nav = canvas.queryByRole("navigation", { name: "Where" });
			if (nav) {
				return within(nav);
			}
			await userEvent.click(canvas.getByRole("button", { name: current }));
			return within(await settledDrawerPanel());
		}
		const all = await tree("Everything");
		await userEvent.click(all.getByRole("button", { name: "Expand atlas-lab" }));
		await userEvent.click(all.getByRole("button", { name: "maps" }));
		await expect(
			await canvas.findByRole("button", { name: "Maya Chen · GitHub · Code reviews, 1" }),
		).toBeVisible();
		const scoped = await tree("maps");
		await userEvent.click(scoped.getByRole("button", { name: "Everything" }));
		const restored = within(await canvas.findByRole("table", { name: "People" }));
		await expect(restored.getByRole("columnheader", { name: "Last activity" })).toBeVisible();
	},
});

const listState = {
	status: "ready",
	people: data.people,
	automation: data.automation,
	tools: data.tools,
	showPlaces: data.showPlaces,
} as const;
const retry = fn();
export const PeopleList = meta.story({
	render: () => <WorkspacePeopleList {...workspaceLinks} state={listState} />,
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("link", { name: "Maya Chen" })).toHaveAttribute(
			"href",
			expect.stringContaining("person"),
		);
		await expect(canvas.getByLabelText("Search people")).toBeVisible();
	},
});

export const Loading = meta.story({
	render: () => <WorkspacePeopleList {...workspaceLinks} state={{ status: "loading" }} />,
});
export const Empty = meta.story({
	render: () => (
		<WorkspacePeopleList {...workspaceLinks} state={{ ...listState, people: [], automation: [] }} />
	),
});
export const Failed = meta.story({
	render: () => (
		<WorkspacePeopleList
			{...workspaceLinks}
			state={{
				status: "error",
				error: new Error("Network unavailable"),
				pending: false,
				onRetry: retry,
			}}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
export const Retrying = meta.story({
	render: () => (
		<WorkspacePeopleList
			{...workspaceLinks}
			state={{
				status: "error",
				error: new Error("Network unavailable"),
				pending: true,
				onRetry: retry,
			}}
		/>
	),
});

function TidewaterList({
	overview,
	...args
}: ComponentProps<typeof WorkspacePeopleTable> & { overview?: boolean }) {
	const [world] = useState(() => {
		const source = buildWorld({ size: "normal", now: minutesBefore(0) });
		return seenBy(source, viewersOf(source).member);
	});
	const [rows] = useState(() => worldPeople(world));
	return <WorkspaceExample {...args} data={rows} world={world} overview={overview} />;
}

export const InTheOverview = meta.story({
	render: (args) => <TidewaterList {...args} overview />,
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getAllByRole("row")).toHaveLength(9);
		await expect(canvas.queryByLabelText("Search people")).toBeNull();
		await expect(table.getAllByRole("button", { name: /12 weeks/u }).length).toBeGreaterThan(0);
		await expectNoPageOverflow();
		const bars = table.getAllByRole("button", { name: /12 weeks/u })[0];
		if (!bars) {
			throw new Error("Missing weekly activity");
		}
		await userEvent.click(bars);
		await expect(await screen.findByRole("dialog", { name: /Weekly activity/u })).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
export const ShowAllPeople = meta.story({
	render: (args) => <TidewaterList {...args} overview />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /All .* people/u }));
		await expect(canvas.getByLabelText("Search people")).toBeVisible();
	},
});
export const Tidewater = meta.story({
	render: (args) => <TidewaterList {...args} />,
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getAllByRole("row")).toHaveLength(26);
		await userEvent.click(canvas.getByRole("button", { name: "Go to next page" }));
		await expect(canvas.getByRole("button", { name: "Go to page 2" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Name" }));
		await expect(canvas.getByRole("button", { name: "Go to page 1" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Name" }));
		await expectNoPageOverflow();
	},
});
export const Incomplete = meta.story({
	render: () => (
		<WorkspacePeopleList
			{...workspaceLinks}

			state={{
				...listState,
				coverage: { completeRepositories: 4, totalRepositories: 6 },
				stale: true,
			}}
		/>
	),
});
