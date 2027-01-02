import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { TeamLogo } from "./TeamLogo";

const meta = preview.meta({
	component: TeamLogo,
	args: examples.TeamLogo,
	decorators: [
		(Story) => (
			<PartStage name="TeamLogo">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Initial = meta.story({ args: { emoji: undefined } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
