import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { ThreadMenu } from "./CommentThread";

const meta = preview.meta({
	component: ThreadMenu,
	args: examples.ThreadMenu,
	decorators: [
		(Story) => (
			<PartStage name="ThreadMenu">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Mark as unresolved")).toBeVisible();
		canvas.getByText("Copy");
		canvas.getByText("Copy link");
	},
});
export const Open = meta.story({ args: { resolved: false } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
