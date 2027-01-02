import preview from "#.storybook/preview";
import { DocumentPath } from "@/integrations/outline/examples/DocumentPath";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";

const meta = preview.meta({
	component: DocumentPath,
	args: examples.Breadcrumb,
	decorators: [
		(Story) => (
			<PartStage name="Breadcrumb">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Short = meta.story({ args: { path: [d.field.name] } });
export const Deleted = meta.story({
	args: { collection: undefined, path: ["Trash", "Deleted collection"] },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
