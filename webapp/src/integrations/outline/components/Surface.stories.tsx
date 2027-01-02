import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Surface } from "./Surface";

const meta = preview.meta({
	component: Surface,
	args: examples.Surface,
	decorators: [
		(Story) => (
			<PartStage name="Surface">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
