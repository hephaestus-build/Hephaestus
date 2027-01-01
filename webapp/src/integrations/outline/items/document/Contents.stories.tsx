import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Contents } from "./DocumentPage";

const meta = preview.meta({
	component: Contents,
	args: examples.Contents,
	decorators: [
		(Story) => (
			<PartStage name="Contents">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
