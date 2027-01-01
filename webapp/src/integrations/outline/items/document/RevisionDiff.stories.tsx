import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { RevisionDiff } from "./RevisionHistory";

const meta = preview.meta({
	component: RevisionDiff,
	args: examples.RevisionDiff,
	decorators: [
		(Story) => (
			<PartStage name="RevisionDiff">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Insertion = meta.story({ args: { change: { ...d.change, removed: "" } } });
export const Deletion = meta.story({ args: { change: { ...d.change, inserted: "" } } });

export const ReplacedSentence = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(d.change.removed, { selector: "del" })).toBeVisible();
		await expect(canvas.getByText(d.change.inserted, { selector: "ins" })).toBeVisible();
	},
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
