import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { expectNoPageOverflow } from "@/stories/reflow";
import { PinnedDocuments } from "./PinnedDocuments";

const meta = preview.meta({
	component: PinnedDocuments,
	args: examples.PinnedDocuments,
	decorators: [
		(Story) => (
			<PartStage name="PinnedDocuments">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const FourDocuments = meta.story({
	args: {
		documents: [...d.pins, { page: d.crossings, minutes: 5 }, { page: d.quay, time: "1 hour ago" }],
	},
});
export const Empty = meta.story({ args: { documents: [] } });

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const first = canvas.getByText("The last ferry").getBoundingClientRect();
		const other = canvas.getByText("Step-free route").getBoundingClientRect();
		await expect(Math.abs(first.x - other.x)).toBeGreaterThan(0);
	},
});
