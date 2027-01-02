import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentLibrary } from "./DocumentLibrary";

const meta = preview.meta({
	component: DocumentLibrary,
	args: examples.DocumentLibrary,
	decorators: [
		(Story) => (
			<PartStage name="DocumentLibrary">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Empty = meta.story({ args: { pins: [], rows: [] } });
export const WithoutPins = meta.story({ args: { pins: [] } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
