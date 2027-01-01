import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Byline } from "./DocumentRow";

const meta = preview.meta({
	component: Byline,
	args: examples.Byline,
	decorators: [
		(Story) => (
			<PartStage name="Byline">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const WithoutCollection = meta.story({ args: { collection: undefined } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
