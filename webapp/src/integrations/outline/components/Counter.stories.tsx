import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Counter } from "./Counter";

const meta = preview.meta({
	component: Counter,
	args: examples.Counter,
	decorators: [
		(Story) => (
			<PartStage name="Counter">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Many = meta.story({ args: { count: 1234 } });
export const None = meta.story({ args: { count: 0 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
