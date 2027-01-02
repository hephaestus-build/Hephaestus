import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentLink } from "./DocumentLink";

const meta = preview.meta({
	component: DocumentLink,
	args: examples.DocumentLink,
	decorators: [
		(Story) => (
			<PartStage name="DocumentLink">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const NoAddress = meta.story({ args: { href: undefined } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
