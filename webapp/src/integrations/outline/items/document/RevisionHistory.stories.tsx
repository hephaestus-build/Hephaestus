import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { RevisionHistory } from "./RevisionHistory";

const meta = preview.meta({
	component: RevisionHistory,
	args: examples.RevisionHistory,
	decorators: [
		(Story) => (
			<PartStage name="RevisionHistory">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const NoSelection = meta.story({
	args: { selected: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Highlight changes")).toBeVisible();
		await expect(canvas.queryByText("Compare to")).toBeNull();
	},
});
export const Empty = meta.story({ args: { entries: [], selected: undefined } });
export const Retired = meta.story({ args: { entries: d.retired, selected: undefined } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
