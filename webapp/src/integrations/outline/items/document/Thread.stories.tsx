import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { CommentThread } from "./CommentThread";

const meta = preview.meta({
	component: CommentThread,
	args: examples.Thread,
	decorators: [
		(Story) => (
			<PartStage name="Thread">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Single = meta.story({ args: { thread: d.question } });
export const Resolved = meta.story({ args: { thread: d.resolved } });
export const Reopened = meta.story({ args: { thread: d.reopened } });
export const ResolvedAgain = meta.story({ args: { thread: d.finalThread } });
export const MatchingNames = meta.story({
	args: {
		thread: {
			...d.question,
			replies: [
				{
					author: { ...d.sol, id: "another-sol" },
					text: "I’ll ask the crew.",
					time: "48 mins ago",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(d.sol.name)).toHaveLength(2);
	},
});
export const UnknownAuthor = meta.story({
	args: { thread: { ...d.question, root: { ...d.question.root, author: null } } },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
