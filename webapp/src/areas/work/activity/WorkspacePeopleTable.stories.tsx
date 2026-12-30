import { expect, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { VisibleReference } from "@/api/types.gen";
import type { LibraryAdapter } from "@/integrations/define-integration";
import { refKey } from "@/integrations/items/ladder";
import { adapters } from "@/integrations/registry";
import { ITEM_KIND } from "@/lib/item-kinds";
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
import { ACTIVITY_RANGE_DEFS } from "./activity-range";
import { weekStarts } from "./activity-tally";
import { WorkspacePeopleTable, type WorkspacePeople } from "./WorkspacePeopleTable";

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
const range = "30d";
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
		origin,
		place: exampleReference({
			...origin,
			kind: source === merge ? "scm.project" : "scm.repository",
			id: path,
			nativeLabel: path,
		}),
		title: titleList[index % titleList.length],
		nativeLabel: original.nativeLabel?.replace(/\d+$/u, id),
		state: { code: "OPEN", name: "Open" },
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
		id: String(index % titles.length),
		title: titles[index % titles.length],
		url: `${base.url ?? "https://work.example.org"}/${index % titles.length}`,
	};
}
function sample(sources: VisibleReference[], size = names.length): WorkspacePeople {
	const connectedTools = [...adapters, quill].filter((tool) =>
		sources.some((source) => source.origin.provider === tool.provider),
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
			return { key: String(index), name, own: false, accounts, cells: [], current: [], events: [] };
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
					cell.provider === merge.origin.provider ? "REVIEW_APPROVED" : "REVIEW_COMMENTED";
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
			...history
				.filter(
					(event) =>
						(refKey(event.reference) !== refKey(lastWork.reference) ||
							lastKind === "CODE_COMMENTED") &&
						event.occurredAt < occurredAt,
				)
				.sort((a, b) => b.occurredAt.getTime() - a.occurredAt.getTime()),
		];
		const current = changesNow.map((item, i) => ({
			reference: item,
			waitingSince: index % 5 === 0 && i === 0 && index < 20 ? daysBefore(2) : undefined,
		}));
		return {
			key: String(index),
			name,
			own: index === 1,
			linkAccount: index === 1 && sources.includes(thread) ? "Slack" : undefined,
			accounts,
			lastWork,
			cells: cells.filter((cell) => cell.items.length > 0),
			current,
			events,
		};
	}
	const people = Array.from({ length: size }, (_, index) =>
		person(
			index,
			(names[index % names.length] ?? "Ari") + (index >= names.length ? ` ${index}` : ""),
		),
	);
	const linked = people.slice(0, 4);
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
	const participants = (item: VisibleReference) => [
		...new Map(byItem.get(refKey(item))?.map((event) => [event.personKey, event.name])).values(),
	];
	const connected =
		linked.length > 0
			? [
					{
						items: references,
						participants: [
							...new Map(
								references
									.flatMap((item) => byItem.get(refKey(item)) ?? [])
									.map((event) => [event.personKey, event.name]),
							).values(),
						],
					},
				]
			: [];
	const linkedKeys = new Set(references.slice(1).map((reference) => refKey(reference)));
	const current = people.flatMap((row) => row.current);
	const items = [...byItem.values()].flatMap(([latest]) => {
		if (!latest || linkedKeys.has(refKey(latest.reference))) {
			return [];
		}
		const related =
			latest.reference === references[0]
				? references.slice(1).map((reference) => ({
						reference,
						label: reference.kind === ITEM_KIND.issue ? "Closes" : "Linked from",
						participants: participants(reference),
					}))
				: [];
		return [
			{
				latest,
				participants: participants(latest.reference),
				related,
				waitingSince: current.find((item) => refKey(item.reference) === refKey(latest.reference))
					?.waitingSince,
			},
		];
	});
	const starts = weekStarts(from, to);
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
	return {
		range,
		from,
		to,
		tools: connectedTools,
		showPlaces: true,
		people,
		connected,
		items,
		weeks,
		automation: size > 0 ? [person(25, "Atlas CI")] : [],
		latest: people
			.slice(0, 3)
			.flatMap((row) => (row.lastWork ? [{ ...row.lastWork, name: row.name }] : [])),
	};
}
const data = { ...sample(tools), since: minutesBefore(60) };
const github = sample([pull]);
const meta = preview.meta({
	component: WorkspacePeopleTable,
	args: { data },
	render: (args) => (
		<Stateful initial={args.view ?? "people"}>
			{(view, setView) => <WorkspacePeopleTable {...args} view={view} onViewChange={setView} />}
		</Stateful>
	),
});
export const AllFiveTools = meta.story({
	args: { compact: false },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(table).toBeVisible();
		await expect(within(table).getAllByRole("row")).toHaveLength(21);
		await expect(within(table).getByRole("columnheader", { name: "FigJam" })).toBeVisible();
		await expect(
			within(canvas.getByRole("table", { name: "Automation" })).getByRole("columnheader", {
				name: "Account",
			}),
		).toBeVisible();
	},
});
export const ActivityColumn = meta.story({
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("columnheader", { name: "Activity" })).toBeVisible();
		await expect(table.getAllByRole("columnheader")).toHaveLength(5);
		await expect(table.getByText("No activity in the last 30 days")).toBeVisible();
		const last = table.getAllByRole("row")[2];
		if (!last) {
			throw new Error("Missing reviewer");
		}
		await expect(last).toHaveTextContent(/Preview the route.*Approved · .* · geo-lab\/tiles/u);
	},
});
export const MoreOpenWork = meta.story({
	play: async ({ canvas, userEvent }) => {
		const more = canvas.getByRole("button", { name: "2 more" });
		await userEvent.click(more);
		await expect(more).toHaveAttribute("aria-expanded", "true");
		await userEvent.click(more);
		await expect(more).toHaveAttribute("aria-expanded", "false");
	},
});
export const WeekDetails = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		const week = canvas.getAllByRole("button", { name: /Maya Chen, week of/u }).at(-1);
		if (!week) {
			throw new Error("Missing week");
		}
		await userEvent.hover(week);
		await expect(await screen.findByRole("tooltip")).toHaveTextContent(
			/Commented on code · Save offline routes/u,
		);
	},
});
export const ConnectedWork = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Maya Chen" }));
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: /Save offline routes/u }));
		await expect(await panel.findByText("People involved")).toBeVisible();
		await expect(panel.getByText(/Maya Chen, Jo Kim, .*Ari Patel, .*Sam Reed/u)).toBeVisible();
		await userEvent.click(panel.getByText("Offline maps guide"));
		await expect(await panel.findByRole("heading", { name: /Offline maps guide/u })).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Back to Maya Chen" }));
		await expect(panel.getByText(/GitHub · Pull requests/u)).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
export const WaitingForReview = meta.story({
	play: async ({ canvas, userEvent }) => {
		const filter = canvas.getByRole("button", { name: "Waiting for a review" });
		await userEvent.click(filter);
		await expect(canvas.getByRole("status")).toHaveTextContent("4 of 20 people");
		await userEvent.click(filter);
		await expect(canvas.getByRole("status")).toHaveTextContent("20 people");
	},
});
export const Quillroom = meta.story({ args: { data: sample([...tools, article]) } });
export const GitHubOnly = meta.story({ args: { data: github } });
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});
export const GitLabOnly = meta.story({ args: { data: sample([merge]) } });
export const TwoAccounts = meta.story({
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByLabelText("Search people");
		await userEvent.type(field, "mchen");
		await expect(canvas.getByRole("status")).toHaveTextContent("1 of 20 people");
		await userEvent.clear(field);
		await userEvent.type(field, "Jo Kim");
		await expect(canvas.getByRole("status")).toHaveTextContent("2 of 20 people");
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
		await userEvent.click(canvas.getByRole("button", { name: /Maya Chen · GitHub · Reviews/u }));
		const popup = await screen.findByRole("dialog");
		await expect(within(popup).getByRole("button", { name: "Copy items" })).toBeVisible();
		await expect(within(popup).getAllByRole("listitem")).toHaveLength(3);
	},
});

export const Items = meta.story({
	args: { view: "timeline" },
	play: async ({ canvas, userEvent }) => {
		const list = within(canvas.getByRole("list", { name: "Work items" }));
		await expect(list.getByText("Closes")).toBeVisible();
		await expect(list.getByText("Offline maps guide")).toBeVisible();
		const waiting = canvas.getByRole("button", { name: "Waiting for a review" });
		await userEvent.click(waiting);
		await expect(canvas.getByRole("status")).toHaveTextContent("4 of");
		await userEvent.click(waiting);
	},
});
export const Trends = meta.story({
	args: { view: "trends" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("rowgroup", { name: "GitHub" })).toHaveTextContent(
			"Pull requests",
		);
		await expect(canvas.getByRole("rowgroup", { name: "GitLab" })).toHaveTextContent("Approvals");
		await userEvent.click(canvas.getByRole("tab", { name: "People" }));
		await expect(canvas.getByRole("table", { name: "People" })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Trends" }));
	},
});
