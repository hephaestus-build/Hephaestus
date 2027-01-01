import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { structureLevel } from "@/integrations/levels/level-kinds";
import { allStructures } from "@/integrations/people/structure";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { atlas, longDirectory, withDirectory, rosterFor } from "@/stories/people-examples";
import { PeopleTable } from "./PeopleDirectory";
import { StructureDrawer } from "./StructureDrawer";

const structures = allStructures(atlas.structures);
function group(key: string) {
	const structure = structures.find((entry) => entry.key === key);
	if (!structure) {
		throw new Error(key);
	}
	return {
		structure,
		structures,
		roster: rosterFor(atlas)(key),
	};
}
const team = group("github.team.11-2");
const meta = preview.meta({
	component: StructureDrawer,
	tags: ["drawer-level"],
	decorators: [withDirectory],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/atlas/people" },
	},
	args: {
		...team,
		path: { behind: [{ depth: 0, label: "People" }], onClose: fn() },
		nested: false,
		onSelect: fn(),
	},
	render: (args) => (
		<InLevelStack path={args.path} entry={structureLevel(args.structure?.key ?? "unavailable")}>
			{(level) => <StructureDrawer {...args} {...level} />}
		</InLevelStack>
	),
});
export const Team = meta.story({
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Show only this team" }));
		await expect(args.onSelect).toHaveBeenCalledWith("github.team.11-2");
	},
});
export const Group = meta.story({
	args: group("gitlab.group.21-1"),
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Subgroups" })).toBeVisible();
		await expect(panel.getByRole("heading", { name: "Projects" })).toBeVisible();
		await expect(panel.getByRole("link", { name: /^notebooks/u })).toHaveAttribute(
			"href",
			"https://gitlab.example.org/notebooks",
		);
	},
});
export const Organization = meta.story({
	args: group("github.organization.11"),
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Teams" })).toBeVisible();
		await expect(panel.getByRole("heading", { name: "Repositories" })).toBeVisible();
		await expect(panel.getByRole("link", { name: /^field-kit/u })).toBeVisible();
	},
});
export const Empty = meta.story({
	args: { roster: <PeopleTable rows={[]} /> },
});
export const Loading = meta.story({
	args: {
		roster: <PeopleTable state={{ status: "loading" }} rows={[]} />,
	},
});
const onRetry = fn();
export const ErrorState = meta.story({
	name: "Error",
	args: {
		roster: (
			<PeopleTable
				state={{ status: "error", error: new Error("offline"), pending: false, onRetry }}
				rows={[]}
			/>
		),
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
export const MembersNotVisible = meta.story({
	args: {
		structure: { ...group("gitlab.group.21-2").structure, membersVisible: false, members: [] },
		roster: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("You cannot see the members")).toBeVisible();
		await expect(panel.queryByRole("table")).toBeNull();
	},
});
export const Unavailable = meta.story({
	args: { structure: undefined, roster: undefined },
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });
const long = longDirectory();
const longStructures = allStructures(long.structures);
/** The organization has the most members of the example, and every name is long. */
export const LongNamesPhone = meta.story({
	args: {
		structure: longStructures.find((entry) => entry.key === "github.organization.11"),
		structures: longStructures,
		roster: rosterFor(long)("github.organization.11"),
	},
	globals: { viewport: { value: "reflow" } },
});
