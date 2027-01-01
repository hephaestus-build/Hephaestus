import preview from "#.storybook/preview";
import { DocumentMention } from "@/integrations/outline/examples/CollectionTree";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";

const meta = preview.meta({
	component: DocumentMention,
	args: examples.DocumentMention,
	decorators: [
		(Story) => (
			<PartStage name="DocumentMention">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
