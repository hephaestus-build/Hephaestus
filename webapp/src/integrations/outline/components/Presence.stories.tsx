import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Presence } from "./Presence";

const meta = preview.meta({
	component: Presence,
	args: examples.Presence,
	decorators: [
		(Story) => (
			<PartStage name="Presence">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Away = meta.story({ args: { status: "Away" } });
export const Viewing = meta.story({ args: { status: "Viewing" } });
export const Editing = meta.story({ args: { status: "Editing" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
