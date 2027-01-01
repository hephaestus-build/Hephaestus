import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { ChangePosition } from "./RevisionHistory";

const meta = preview.meta({
	component: ChangePosition,
	args: examples.ChangePosition,
	decorators: [
		(Story) => (
			<PartStage name="ChangePosition">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const BeforeSelection = meta.story({ args: { current: undefined } });
export const Empty = meta.story({ args: { current: undefined, total: 0 } });
export const Last = meta.story({ args: { current: 2 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
