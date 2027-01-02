import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { LiveSelection } from "./LiveSelection";

const meta = preview.meta({
	component: LiveSelection,
	args: examples.LiveSelection,
	decorators: [
		(Story) => (
			<PartStage name="LiveSelection">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
