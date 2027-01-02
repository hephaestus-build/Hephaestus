import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkListItem } from "@/domain/integrations/contract/work-list-item";
import { merge, sam } from "@/domain/items/token-fixtures";
import { columns as fields } from "@/domain/items/work-columns";
import { minutesBefore } from "@/stories/story-clock";
import { WorkCell, workColumns } from "./WorkCell";

const item = {
	id: "work-18",
	kind: merge.kind,
	tool: "gitlab",
	reference: merge,
	people: [{ role: "reviewer", person: { key: "member.7", name: "Sam", account: sam } }],
	lastEventAt: minutesBefore(35),
} satisfies WorkListItem;

const meta = preview.meta({
	component: WorkCell,
	args: {
		column: fields.title("Merge request"),
		item,
		itemLink: (id) => <a href={`#work-${id}`} />,
		personLink: (key) => <a href={`#person-${key}`} />,
	},
});

export const MergeRequest = meta.story({
	render: (args) => {
		const { origin, kind } = args.item.reference;
		const columns = workColumns(origin.provider, kind);
		return (
			<table className="w-full text-start text-sm">
				<thead>
					<tr>
						{columns?.map((column) => (
							<th key={column.key} scope="col" className="text-start">
								{column.label}
							</th>
						))}
					</tr>
				</thead>
				<tbody>
					<tr>
						{columns?.map((column) => (
							<td key={column.key}>
								<WorkCell {...args} column={column} />
							</td>
						))}
					</tr>
				</tbody>
			</table>
		);
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("!18")).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Merge request" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Keep the route/u })).toHaveAttribute(
			"href",
			"#work-work-18",
		);
		await expect(canvas.getByText("atlas/web")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Sam" })).toHaveAttribute(
			"href",
			"#person-member.7",
		);
		await expect(canvas.getByText("35 minutes ago")).toBeVisible();
	},
});

export const InProject = meta.story({
	args: { hidePlace: true },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("!18")).toBeVisible();
		await expect(canvas.queryByText("atlas/web")).toBeNull();
	},
});

export const Unavailable = meta.story({
	args: { item: { ...item, reference: { ...merge, availability: "HIDDEN" } } },
	render: (args) => (
		<>
			<WorkCell {...args} />
			<WorkCell {...args} column={fields.reviewer} />
		</>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/atlas|Keep the route|Sam/u)).toBeNull();
	},
});

export const ToolColumn = meta.story({
	args: {
		column: {
			key: "discussion",
			label: "Discussion",
			render: ({ item: row }) => `Notes for ${row.id}`,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Notes for work-18")).toBeVisible();
	},
});
