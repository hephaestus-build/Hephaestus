import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Badge } from "./Badge";

const meta = preview.meta({
	component: Badge,
	args: examples.Badge,
	decorators: [
		(Story) => (
			<PartStage name="Badge">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Primary = meta.story({ args: { tone: "primary", children: "Owner" } });
export const Yellow = meta.story({ args: { tone: "yellow", children: "Guest" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
