import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Insights } from "./Insights";

const meta = preview.meta({
	component: Insights,
	args: examples.Insights,
	decorators: [
		(Story) => (
			<PartStage name="Insights">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const NoContributors = meta.story({ args: { contributors: [] } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
