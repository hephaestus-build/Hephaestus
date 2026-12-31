import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkItem } from "@/api/types.gen";
import { pull, openPull, merge, sam, unavailable } from "@/integrations/items/token-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import type { WorkListItem } from "./work-list-item";
import { WorkRow, WorkReference } from "./WorkRow";

const change = {
	type: "PULL_REQUEST",
	id: 192,
	reference: { ...pull, itemId: "change-18", state: undefined },
	state: "OPEN",
	isDraft: false,
	author: { id: 5, login: "sam", reference: { ...sam, origin: pull.origin } },
	reviewers: [
		{
			state: "REQUESTED",
			user: {
				id: 7,
				login: "lee",
				reference: {
					...sam,
					origin: pull.origin,
					id: "lee",
					nativeLabel: "lee",
					title: "Lee Park",
				},
			},
		},
	],
	createdAt: minutesBefore(185),
	updatedAt: minutesBefore(18),
	checks: "FAILURE",
} satisfies WorkItem;

const meta = preview.meta({
	component: WorkRow,
	args: {
		item: change,
		itemLink: (id) => <a href={`#work-${id}`} />,
	},
});

export const Default = meta.story({
	args: { aside: "Requested by Lee Park on Friday" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Review requested")).toBeVisible();
		await expect(canvas.getByText("Checks failing")).toBeVisible();
		await expect(canvas.getByText("atlas/web#18")).toBeVisible();
		await expect(canvas.getByText(/^Updated/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Save the last stop" })).toHaveAttribute(
			"href",
			"#work-change-18",
		);
		await expect(canvas.getByText("Requested by Lee Park on Friday")).toBeVisible();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});
export const InRepository = meta.story({
	args: {
		hideTime: true,
		hidePlace: true,
		item: { ...change, reviewDecision: "CHANGES_REQUESTED" },
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Changes requested")).toBeVisible();
		await expect(canvas.getByText("#18")).toBeVisible();
		await expect(canvas.queryByText(/^Updated/u)).toBeNull();
		await expect(canvas.queryByText(/atlas\/web/u)).toBeNull();
	},
});
export const InTrail = meta.story({
	render: (args) => (
		<div className="max-w-48">
			<WorkReference {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("#18")).toBeVisible();
		await expect(canvas.getByRole("link")).toHaveTextContent("Save the last stop");
		await expectNoPageOverflow();
	},
});
export const Unavailable = meta.story({
	args: { item: { ...change, reference: unavailable } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/last stop|sam|lee|checks/iu)).toBeNull();
	},
});
export const LongTitle = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		item: {
			...change,
			reference: {
				...change.reference,
				title:
					"Keep the selected stop when someone opens a saved route on a phone and the station name has changed",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Review requested")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Activity = meta.story({
	args: {
		item: {
			reference: { ...pull, itemId: undefined },
			itemId: "scoped-change",
			actions: [],
			occurrences: [],
			hasLinkedWork: false,
			omitted: 0,
			scm: {
				work: change,
				actions: [],
				occurrences: [],
				people: [],
				hasLinkedWork: false,
				id: "group",
				lastOccurredAt: minutesBefore(1),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Review requested")).toBeVisible();
		await expect(canvas.getByRole("link")).toHaveAttribute("href", "#work-scoped-change");
	},
});
export const ReferenceOnly = meta.story({
	args: { item: { ...pull, itemId: "short" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("link")).toHaveAttribute("href", "#work-short");
		await expect(canvas.queryByText("Review requested")).toBeNull();
	},
});

const listed = {
	id: "work-18",
	tool: "github",
	kind: pull.kind,
	reference: openPull,
	place: "github.repository.19",
	state: "open",
	draft: true,
	labels: [{ name: "routes", color: "0e8a16" }],
	people: [
		{
			role: "author",
			person: { key: "member.7", name: "Sam", account: { ...sam, origin: pull.origin } },
		},
		{
			role: "reviewer",
			person: {
				key: "member.8",
				name: "Jo",
				account: { ...sam, id: "jo", title: "Jo", origin: pull.origin },
			},
		},
		{
			role: "assignee",
			person: {
				key: "member.9",
				name: "Kit",
				account: { ...sam, id: "kit", title: "Kit", origin: pull.origin },
			},
		},
	],
	openedAt: minutesBefore(420),
	lastEventAt: minutesBefore(5),
	sourceBranch: "save-route",
	targetBranch: "main",
	milestone: "April",
	commentCount: 3,
} satisfies WorkListItem;
const links = {
	placeLink: (key: string) => <a href={`#place-${key}`} />,
	personLink: (key: string) => <a href={`#person-${key}`} />,
};
export const InWorkList = meta.story({
	args: { ...links, item: listed },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("routes")).toBeVisible();
		await expect(canvas.getByLabelText(/Draft/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Save the last stop" })).toHaveAttribute(
			"href",
			"#work-work-18",
		);
		for (const [name, target] of [
			["atlas/web", "place-github.repository.19"],
			["Sam", "person-member.7"],
			["Jo", "person-member.8"],
			["Kit", "person-member.9"],
		] as const) {
			await expect(canvas.getByRole("link", { name })).toHaveAttribute("href", `#${target}`);
		}
		await expect(canvas.getByText("3 comments")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const ListedMergeRequest = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		...links,
		item: {
			...listed,
			tool: "gitlab",
			reference: merge,
			place: "gitlab.project.27",
			state: "opened",
			draft: false,
			commentCount: 0,
			labels: [{ name: "area::map" }],
			people: [{ role: "author", person: { key: "member.7", name: "Sam", account: sam } }],
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("map")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Merge request · Open" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "atlas/web" })).toHaveAttribute(
			"href",
			"#place-gitlab.project.27",
		);
		await expect(canvas.getByText("0 comments")).toBeVisible();
		await expectNoPageOverflow();
	},
});
const waiting = [
	{ key: "review", number: "#21", reason: "requests", reviewRequestedAt: daysBefore(2) },
	{ key: "changes", number: "#22", reason: "changes" },
	{ key: "failed", number: "#23", reason: "failed" },
	{ key: "approved", number: "#24", reason: "approved" },
] as const;
const waitingRows = [openPull, merge].flatMap((reference) =>
	waiting.map(({ key, number, reason, ...facts }) => ({
		reason,
		item: {
			id: `${reference.origin.provider}-${key}`,
			tool: reference.origin.provider.toLowerCase(),
			kind: reference.kind,
			reference: {
				...reference,
				id: `${reference.id}-${key}`,
				nativeLabel: reference.nativeLabel
					.replace("#18", number)
					.replace("!18", `!${number.slice(1)}`),
			},
			state: "open",
			draft: false,
			labels: [],
			people: [],
			openedAt: daysBefore(3),
			lastEventAt: minutesBefore(40),
			...facts,
		} satisfies WorkListItem,
	})),
);
/**
 * Work that waits for its reader, as "Needs your attention" lists it. Each tool draws the reason
 * as its own state on the line of the number, so a row has two lines.
 */
export const Waiting = meta.story({
	args: { hideTime: true },
	render: (args) => (
		<ul className="divide-y divide-border">
			{waitingRows.map(({ item, reason }) => (
				<li key={item.id}>
					<WorkRow {...args} item={item} reason={reason} />
				</li>
			))}
		</ul>
	),
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		const words = [
			"Review requested",
			"Changes requested",
			"Checks failing",
			"Changes approved",
			"Review requested",
			"Changes requested",
			"Pipeline failed",
			"Approved",
		];
		for (const [index, row] of rows.entries()) {
			const state = await within(row).findByText(words[index] ?? "", undefined, { timeout: 3000 });
			const number = within(row).getByText(/atlas\/web[#!]2\d$/u);
			await expect(number).toAppearBefore(state);
			// The state stands on the line of the number, not on a line of its own.
			const drop = state.getBoundingClientRect().top - number.getBoundingClientRect().top;
			await expect(Math.abs(drop)).toBeLessThan(8);
		}
		// A request says its time once, beside the state.
		for (const row of [rows[0], rows[4]]) {
			await expect(row).toHaveTextContent(/Review requested ?2 days ago/u);
			await expect(row?.textContent.match(/Review requested/gu)).toHaveLength(1);
		}
	},
});
export const WithheldListItem = meta.story({
	args: { ...links, item: { ...listed, reference: { ...openPull, availability: "HIDDEN" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/Save the last stop|Sam|routes/u)).toBeNull();
	},
});
