import { useState } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { VisibleReference } from "@/api/types.gen";
import { openPull, apiPull, sam } from "@/integrations/items/token-examples";
import { workType } from "@/integrations/registry";
import {
	ada,
	AUTOMATION,
	LARGE_PEOPLE,
	lastWorkOn,
	longTitlePullRequest,
	PEOPLE,
	peopleOf,
	readyPeople,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { thread, notes, merge, issue, board } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { workspacePeopleState } from "./activity/workspace-people";
import { peopleWorkTableState, type WorkTableGroup } from "./work-table";
import { WorkTable, type WorkTableProps } from "./WorkTable";

const morePeople = LARGE_PEOPLE.slice(0, 7).map((row, i) =>
	i === 0 ? { ...row, lastWork: lastWorkOn(longTitlePullRequest, minutesBefore(50)) } : row,
);
const people = peopleWorkTableState(
	workspacePeopleState(
		readyPeople(peopleOf([...PEOPLE, ...morePeople], { automation: AUTOMATION })),
	),
	{
		viewerId: ada.id,
		personLink: (row) => <a href={`#person-${row.account.person.id}`} />,
		showAllLink: (row) => <a href={`#all-${row.account.person.id}`} />,
	},
);
const options = [
	{ key: "person", label: "Person", link: <a href="?by=person" /> },
	{ key: "type", label: "Type", link: <a href="?by=type" /> },
	{ key: "place", label: "Repository", link: <a href="?by=place" /> },
] satisfies WorkTableProps["options"];
const typeFilter = { tool: openPull.origin.provider, kind: openPull.kind };
const rows = {
	status: "ready",
	page: {
		content: [openPull, apiPull].map((reference, i) => ({
			...typeFilter,
			id: reference.id,
			reference,
			labels: [],
			people: [
				{
					role: "author",
					person: { key: "sam", name: "Sam", account: { ...sam, origin: reference.origin } },
				},
			],
			lastEventAt: minutesBefore(5 + i * 30),
			commentCount: 2 + i,
		})),
	},
} satisfies WorkTableGroup["rows"];
const count = {
	...typeFilter,
	label: "Pull requests",
	count: 2,
	link: <a href="?type=github.pull_request" />,
};
const pulls = {
	key: "pulls",
	name: "Pull requests",

	rows,
	counts: [count],
	showAllLink: <a href="?type=github.pull_request" />,
} satisfies WorkTableGroup;
const onRetry = fn();
const meta = preview.meta({
	component: WorkTable,
	decorators: [withStandardPage],
	args: {
		groupBy: "person",
		options,
		state: people,
		itemLink: (id, ids) => <a href={`#work-${id}`} data-order={ids.join(",")} />,
	},
});
function textStart(element: HTMLElement) {
	const range = document.createRange();
	range.selectNodeContents(element);
	return range.getBoundingClientRect().left;
}

export const ByPerson = meta.story({
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: "Work" }));
		await expect(table.getAllByRole("row")[1]).toHaveTextContent("Ada Lovelace (you)");
		await expect(table.queryByRole("columnheader", { name: "In the period" })).toBeNull();
		const heading = table.getByRole("columnheader", { name: "Last activity" });
		const time = table.getAllByText(/ago$/u)[0];
		if (!time) {
			throw new Error("Missing timestamp");
		}
		await expect(textStart(time)).toBeCloseTo(textStart(heading), 0);
		const toggle = table.getByRole("button", { name: "Ada Lovelace", expanded: false });
		await userEvent.click(toggle);
		await expect(table.getByRole("link", { name: "Show all Ada Lovelace" })).toHaveAttribute(
			"href",
			`#all-${ada.id}`,
		);
		await userEvent.click(toggle);
		await expect(canvas.queryByText("Show all")).toBeNull();
		await expect(canvas.getByText("Automation · 2")).toBeVisible();
	},
});
export const ByType = meta.story({
	args: {
		groupBy: "type",
		options: options.slice(1),
		state: {
			status: "ready",
			groups: [pulls],
			pinned: {
				key: "attention",
				name: "Needs your attention",
				rows,
				counts: [{ ...count, label: "Review requested", link: <a href="?waits=review" /> }],
			},
			quiet: 4,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "Type", current: "page" })).toBeVisible();
		await expect(canvas.queryByRole("columnheader", { name: "Working on" })).toBeNull();
		await expect(canvas.getAllByRole("row")[1]).toHaveTextContent("Needs your attention");
		await expect(canvas.getByRole("link", { name: /Review requested/u })).toHaveAttribute(
			"href",
			"?waits=review",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Pull requests" }));
		await expect(canvas.getByRole("link", { name: "Show all Pull requests" })).toBeVisible();
	},
});
export const OneType = meta.story({
	args: { groupBy: "type", filtered: { state: rows, typeFilter } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Reviewers" })).toBeVisible();
	},
});
export const Empty = meta.story({ args: { state: { status: "ready", groups: [] } } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: new Error("Unavailable"), onRetry, pending: false } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const dana = canvas.getByRole("row", { name: /Dana Okafor/u });
		await expect(dana.querySelector('[data-label="Working on"]')).not.toBeVisible();
		const title = await canvas.findByRole("link", { name: /#2325/u });
		await expect(title.getBoundingClientRect().height).toBeLessThan(28);
		const table = canvas.getByRole("table", { name: "Work" });
		await expect(table.parentElement?.scrollWidth).toBe(table.parentElement?.clientWidth);
		await expect(canvas.getByRole("navigation", { name: "Group by" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Person", current: "page" })).toHaveAttribute(
			"href",
			"?by=person",
		);
		await expect(canvas.getByRole("link", { name: "Type" })).toHaveAttribute("href", "?by=type");
		await expect(canvas.getByRole("link", { name: "Repository" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

function workspace(...references: VisibleReference[]): WorkTableProps["state"] {
	if (people.status !== "ready") {
		return people;
	}
	return {
		status: "ready",
		groups: people.groups.map((group, index) => {
			const selected = [
				...references.slice(index % references.length),
				...references.slice(0, index % references.length),
			].slice(0, 1 + (index % references.length));
			const counts = selected.map(({ origin, kind }, i) => {
				const type = workType(origin.provider, kind);
				if (!type) {
					throw new Error(kind);
				}
				return {
					tool: origin.provider,
					kind,
					label: `${origin.name} ${type.label}`,
					count: 1 + ((index + i) % 7),
					link: <a href={`?person=${index}&type=${type.key}`} />,
				};
			});
			const content = selected.slice(0, 3).map((reference, i) => ({
				reference,
				id: reference.itemId ?? reference.id,
				tool: reference.origin.provider,
				kind: reference.kind,
				lastEventAt: minutesBefore(5 + index * 40 + i * 18),
				labels: [],
				people: [],
			}));
			return {
				...group,
				link: <a href={`#person-${index}`} />,
				showAllLink: <a href={`?person=${index}`} />,
				latest: content[0]?.lastEventAt,
				counts,
				rows: { status: "ready", page: { content } },
			};
		}),
	};
}

export const SlackAndOutline = meta.story({
	args: { state: workspace(thread, notes), options: options.slice(0, 2) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByRole("columnheader").map((cell) => cell.textContent)).toEqual([
			"Person",
			"Working on",
			"In the period",
			"Activity",
			"Last activity",
		]);
		await expect(canvas.getAllByRole("link", { name: /Threads 1$/u })[0]).toHaveAttribute(
			"href",
			"?person=0&type=slack.thread",
		);
		await expect(canvas.getAllByRole("link", { name: /Documents/u })[0]).toHaveAttribute(
			"href",
			"?person=1&type=outline.document",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Ada Lovelace" }));
		const list = within(canvas.getByRole("list"));
		await expect(
			await list.findByRole("link", { name: /Where did the stops go/u }),
		).toHaveAttribute("data-order", thread.itemId ?? thread.id);
	},
});
export const GitHubOnly = meta.story({ args: { state: workspace(openPull, issue) } });
export const GitLabOnly = meta.story({
	args: {
		state: workspace(merge),
		options: [
			...options.slice(0, 2),
			{ key: "place", label: "Project", link: <a href="?by=place" /> },
		],
	},
});
export const AllFive = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("row")).toHaveLength(13);
		await expectNoPageOverflow();
	},
	args: { state: workspace(openPull, merge, thread, notes, board), options: options.slice(0, 2) },
});

export const ByPlace = meta.story({
	args: {
		groupBy: "place",
		state: {
			status: "ready",
			groups: [
				{
					...pulls,
					key: "web",
					counts: [{ ...count, link: <a href="?place=web&type=github.pull_request" /> }],
					name: "atlas/web",
					link: <a href="#place-web" />,
					showAllLink: <a href="?place=web" />,
					rows: { status: "ready", page: { content: rows.page.content.slice(0, 1) } },
				},
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "atlas/web" })).toHaveAttribute(
			"href",
			"#place-web",
		);
		await userEvent.click(canvas.getByRole("button", { name: "atlas/web" }));
		await expect(canvas.getByRole("link", { name: "Show all atlas/web" })).toHaveAttribute(
			"href",
			"?place=web",
		);
	},
});

const secondOrigin = { ...openPull.origin, sourceKey: "waypoint" };
const places = [
	openPull,
	{
		...apiPull,
		origin: secondOrigin,
		place: {
			...openPull.place,
			id: "waypoint-web",
			origin: secondOrigin,
			nativeLabel: "waypoint/web",
		},
		url: "https://git.example.org/waypoint/web/pull/18",
	},
	{
		...merge,
		id: "routes-web-18",
		place: { ...merge.place, nativeLabel: "routes/web" },
		url: "https://code.example.org/routes/web/-/merge_requests/18",
	},
].map((reference, index) => ({
	reference,
	id: reference.id,
	tool: reference.origin.provider,
	kind: reference.kind,
	people: [],
	labels: [],
	lastEventAt: minutesBefore(5 + index * 15),
}));

const byPlace = places.map((item) => {
	const parent = item.reference.origin.sourceKey;
	const type = workType(item.tool, item.kind);
	if (!type) {
		throw new Error(item.kind);
	}
	return {
		key: parent,
		name: "web",
		detail: parent,
		link: <a href={`#place-${parent}`} />,
		counts: [
			{
				tool: item.tool,
				kind: item.kind,
				label: type.label,
				count: 1,
				link: <a href={`?place=${parent}&type=${type.key}`} />,
			},
		],
		rows: { status: "ready", page: { content: [item] } },
	};
}) satisfies WorkTableGroup[];

const acrossPlaces: WorkTableGroup = {
	key: "ada",
	name: "Ada Lovelace",
	person: { login: "ada", isYou: true },
	link: <a href="#ada" />,
	counts: [
		{
			...count,
			label: "GitHub pull requests",
			link: <a href="?person=ada&type=github.pull_request" />,
		},
		{
			tool: merge.origin.provider,
			kind: merge.kind,
			label: "GitLab merge requests",
			count: 1,
			link: <a href="?person=ada&type=gitlab.merge_request" />,
		},
	],
	rows: { status: "ready", page: { content: places } },
};

function OrganizationTable(args: WorkTableProps) {
	const [groupBy, setGroupBy] = useState<"person" | "place">("place");
	const choice = (key: typeof groupBy, label: string) => ({
		key,
		label,
		link: (
			<a
				href={`?by=${key}`}
				onClick={(event) => {
					event.preventDefault();
					setGroupBy(key);
				}}
			/>
		),
	});
	return (
		<WorkTable
			{...args}
			groupBy={groupBy}
			options={[choice("person", "Person"), choice("place", "Place")]}
			state={{ status: "ready", groups: groupBy === "place" ? byPlace : [acrossPlaces] }}
		/>
	);
}

export const TwoOrganizationsAndOneGroup = meta.story({
	render: (args) => <OrganizationTable {...args} />,
	play: async ({ canvas, userEvent }) => {
		for (const parent of ["atlas", "waypoint", "routes"]) {
			await expect(canvas.getByRole("link", { name: `${parent} / web` })).toHaveAttribute(
				"href",
				`#place-${parent}`,
			);
		}
		await userEvent.click(canvas.getByRole("link", { name: "Person" }));
		await expect(canvas.getByRole("link", { name: "GitHub pull requests 2" })).toHaveAttribute(
			"href",
			"?person=ada&type=github.pull_request",
		);
		await expect(canvas.getByRole("link", { name: "GitLab merge requests 1" })).toHaveAttribute(
			"href",
			"?person=ada&type=gitlab.merge_request",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Ada Lovelace" }));
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		await userEvent.click(canvas.getByRole("link", { name: "Place" }));
		await expect(canvas.getByRole("link", { name: "Place", current: "page" })).toBeVisible();
	},
});
