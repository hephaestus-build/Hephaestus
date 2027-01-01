import { expect, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";

import { structureLevel } from "@/domain/items/levels/level-kinds";
import { StructurePath, type StructurePathEntry } from "./StructurePath";

function parents(...path: string[]): StructurePathEntry[] {
	return path.map((name, index) => {
		const key = `gitlab.group.${path.slice(0, index + 1).join("/")}`;
		return { key, name, link: <DetailStackLink entry={structureLevel(key)} /> };
	});
}

const meta = preview.meta({
	component: StructurePath,
	parameters: { layout: "padded" },
	args: { parents: parents("atlas", "platform", "routing"), current: "planner" },
	argTypes: { parents: { control: false } },
});

/** Each group around the project opens its own level. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const path = within(canvas.getByRole("list", { name: "Location" }));
		await expect(path.getByText("planner")).toHaveAttribute("aria-current", "location");
		await expect(path.getByRole("link", { name: "platform" })).toHaveAttribute(
			"href",
			expect.stringContaining("detail=gitlab.group:atlas/platform"),
		);
	},
});

/** Beside a title that names the project, the path ends at its nearest group. */
export const WithoutCurrent = meta.story({
	args: { current: undefined },
	play: async ({ canvas }) => {
		const path = within(canvas.getByRole("list", { name: "Location" }));
		await expect(path.getAllByRole("link")).toHaveLength(3);
		await expect(path.queryByText("planner")).not.toBeInTheDocument();
	},
});

export const OneParent = meta.story({
	args: { parents: parents("atlas"), current: "api" },
});

export const LongNames = meta.story({
	args: {
		parents: parents(
			"atlas-research-and-teaching",
			"commuter-survey-2027-winter-term",
			"interview-analysis-working-group",
		),
		current: "transcripts-and-coding-scheme",
	},
	play: async ({ canvas }) => {
		const path = canvas.getByRole("list", { name: "Location" });
		await expect(path.scrollWidth).toBeLessThanOrEqual(path.clientWidth);
	},
});

/** On a narrow line the nearest group stays, and the groups before it share a menu. */
export const NarrowLine = meta.story({
	decorators: [
		(Story) => (
			<div className="w-64">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, userEvent }) => {
		const path = within(canvas.getByRole("list", { name: "Location" }));
		await expect(path.getByRole("link", { name: "routing" })).toBeVisible();
		await expect(path.queryByRole("link", { name: "atlas" })).not.toBeInTheDocument();
		await userEvent.click(path.getByRole("button", { name: "Show full location" }));
		await expect(await screen.findByRole("menuitem", { name: "atlas" })).toHaveAttribute(
			"href",
			expect.stringMatching(/detail=gitlab\.group:atlas$/u),
		);
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	parameters: { chromatic: { viewports: [390] } },
	play: async ({ canvas }) => {
		const path = canvas.getByRole("list", { name: "Location" });
		await expect(within(path).getByRole("link", { name: "routing" })).toBeVisible();
		await expect(path.scrollWidth).toBeLessThanOrEqual(path.clientWidth);
	},
});
