import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Workspace } from "./Workspace";

const meta = preview.meta({
	component: Workspace,
	args: examples.Workspace,
	decorators: [
		(Story) => (
			<PartStage name="Workspace">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Draft = meta.story({
	args: { page: { ...d.ferry, draft: true } },
	play: async ({ canvas }) => {
		canvas.getByText("Publish");
		await expect(canvas.queryByText(/Viewed by/u)).toBeNull();
	},
});
export const Solo = meta.story({ args: { editors: [d.mira] } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
