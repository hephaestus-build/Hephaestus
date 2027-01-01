import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { TaskCount } from "./DocumentRow";

const meta = preview.meta({
	component: TaskCount,
	args: examples.TaskCount,
	decorators: [
		(Story) => (
			<PartStage name="TaskCount">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const NotStarted = meta.story({ args: { completed: 0 } });
export const Complete = meta.story({ args: { completed: 3 } });
export const Empty = meta.story({ args: { completed: 0, total: 0 } });
export const Singular = meta.story({ args: { completed: 1, total: 1 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
