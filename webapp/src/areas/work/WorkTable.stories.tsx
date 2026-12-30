import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { openPull, apiPull, sam } from "@/integrations/items/token-examples";
import { ada, AUTOMATION, PEOPLE, peopleOf, readyPeople } from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { workspacePeopleState } from "./activity/workspace-people";
import { peopleWorkTableState, type WorkTableGroup } from "./work-table";
import { WorkTable, type WorkTableProps } from "./WorkTable";

const people = peopleWorkTableState(
	workspacePeopleState(readyPeople(peopleOf(PEOPLE, { automation: AUTOMATION }))),
	{
		viewerId: ada.id,
		personLink: (row) => <a href={`#person-${row.account.person.id}`} />,
		showAllLink: (row) => <a href={`#all-${row.account.person.id}`} />,
	},
);
const options = [
	{ key: "person", label: "Person", link: <a href="?by=person" /> },
	{ key: "kind", label: "Type", link: <a href="?by=kind" /> },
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
	link: <a href="?by=kind&state=open" />,
};
const pulls = {
	key: "pulls",
	name: "Pull requests",

	rows,
	counts: [count],
	showAllLink: <a href="?kind=pull" />,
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
export const ByPerson = meta.story({
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: "Work" }));
		await expect(table.getAllByRole("row")[1]).toHaveTextContent("Ada Lovelace (you)");
		await expect(table.queryByRole("columnheader", { name: "In the period" })).toBeNull();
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
		groupBy: "kind",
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
	args: { groupBy: "kind", filtered: { state: rows, typeFilter } },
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
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("button", { name: /Group by/u }));
		await expect(await screen.findByRole("link", { name: "Type" })).toHaveAttribute(
			"href",
			"?by=kind",
		);
	},
});
