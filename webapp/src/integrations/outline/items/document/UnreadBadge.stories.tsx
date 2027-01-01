import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { UnreadBadge } from "./UnreadBadge";

const meta = preview.meta({
	component: UnreadBadge,
	args: examples.UnreadBadge,
	decorators: [
		(Story) => (
			<PartStage name="UnreadBadge">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
