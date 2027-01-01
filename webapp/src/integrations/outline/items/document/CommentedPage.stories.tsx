import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { CommentedPage } from "./CommentedPage";

const meta = preview.meta({
	component: CommentedPage,
	args: examples.CommentedPage,
	decorators: [
		(Story) => (
			<PartStage name="CommentedPage">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("3 comments")).toBeVisible();
		canvas.getByRole("heading", { level: 2, name: "Last boarding" });
	},
});
export const Resolved = meta.story({
	args: { thread: d.finalThread },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/\d+ comments/u)).toBeNull();
		canvas.getByText("Comment");
	},
});
export const FocusedReply = meta.story({
	args: { reply: d.focusedReply },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reply")).toBeVisible();
		await expect(canvas.getByText(d.focusedReply.text)).toBeVisible();
	},
});
export const Reopened = meta.story({ args: { thread: d.reopened } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
