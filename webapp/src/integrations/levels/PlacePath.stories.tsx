import { expect, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";

import { placeLevel } from "./level-kinds";
import { PlacePath, type PlacePathPlace } from "./PlacePath";

function places(...path: string[]): PlacePathPlace[] {
	return path.map((name, index) => {
		const key = `gitlab:${path.slice(0, index + 1).join("/")}`;
		return { key, name, link: <DetailStackLink entry={placeLevel(key)} /> };
	});
}

const meta = preview.meta({
	component: PlacePath,
	parameters: { layout: "padded" },
	args: { places: places("atlas", "platform", "routing"), current: "planner" },
	argTypes: { places: { control: false } },
});

/** Each place around the project opens its own level. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const path = within(canvas.getByRole("list", { name: "Location" }));
		await expect(path.getByText("planner")).toHaveAttribute("aria-current", "location");
		await expect(path.getByRole("link", { name: "platform" })).toHaveAttribute(
			"href",
			expect.stringContaining("detail=place:gitlab:atlas/platform"),
		);
	},
});

/** Beside a title that names the place, the path ends at the nearest place around it. */
export const WithoutCurrent = meta.story({
	args: { current: undefined },
	play: async ({ canvas }) => {
		const path = within(canvas.getByRole("list", { name: "Location" }));
		await expect(path.getAllByRole("link")).toHaveLength(3);
		await expect(path.queryByText("planner")).not.toBeInTheDocument();
	},
});

export const OnePlace = meta.story({
	args: { places: places("atlas"), current: "api" },
});

export const LongNames = meta.story({
	args: {
		places: places(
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

/** On a narrow line the nearest place stays, and the places before it share a menu. */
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
			expect.stringMatching(/detail=place:gitlab:atlas$/u),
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
