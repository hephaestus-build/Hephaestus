import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Reactions } from "./CommentThread";

const meta = preview.meta({
	component: Reactions,
	args: examples.Reaction,
	decorators: [
		(Story) => (
			<PartStage name="Reaction">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
