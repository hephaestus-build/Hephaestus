import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { CodeBlock } from "./CodeBlock";

const meta = preview.meta({
	component: CodeBlock,
	args: examples.CodeBlock,
	decorators: [
		(Story) => (
			<PartStage name="CodeBlock">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Wrapped = meta.story({
	args: { wrap: true, text: "A long line of text that wraps at the edge of a narrow document." },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
