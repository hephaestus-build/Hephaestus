import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { CompareVersions } from "./CompareVersions";

const meta = preview.meta({
	component: CompareVersions,
	args: examples.CompareVersions,
	decorators: [
		(Story) => (
			<PartStage name="CompareVersions">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("4 changes")).toBeVisible();
		await expect(canvas.queryByText("Selected insertion")).toBeNull();
	},
});
export const Selected = meta.story({
	args: { current: 2 },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 of 4 changes")).toBeVisible();
		canvas.getByText("Selected insertion");
		canvas.getByText("Selected revision");
	},
});
export const SingleChange = meta.story({
	args: { sections: [{ heading: "Last boarding", change: { ...d.change, removed: "" } }] },
});
export const NoChanges = meta.story({
	args: {
		sections: [
			{
				heading: "Last boarding",
				change: { before: d.after, removed: "", inserted: "", after: "" },
			},
		],
	},
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
