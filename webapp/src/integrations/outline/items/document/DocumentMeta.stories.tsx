import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentMeta } from "./DocumentRow";

const meta = preview.meta({
	component: DocumentMeta,
	args: examples.DocumentMeta,
	decorators: [
		(Story) => (
			<PartStage name="DocumentMeta">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const NoComments = meta.story({ args: { comments: 0 } });
export const SingleViewer = meta.story({ args: { viewers: 1 } });
export const Unreported = meta.story({ args: { comments: undefined, viewers: undefined } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
