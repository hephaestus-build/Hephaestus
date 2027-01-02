import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { EditorHeading } from "./EditorHeading";

const meta = preview.meta({
	component: EditorHeading,
	args: examples.EditorHeading,
	decorators: [
		(Story) => (
			<PartStage name="EditorHeading">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Second = meta.story({ args: { level: 2 } });
export const Third = meta.story({ args: { level: 3 } });
export const Fourth = meta.story({ args: { level: 4 } });
export const Fifth = meta.story({ args: { level: 5 } });
export const Sixth = meta.story({ args: { level: 6 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
