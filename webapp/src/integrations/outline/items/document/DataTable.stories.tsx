import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DataTable } from "./EditorBlocks";

const meta = preview.meta({
	component: DataTable,
	args: examples.DataTable,
	decorators: [
		(Story) => (
			<PartStage name="DataTable">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
