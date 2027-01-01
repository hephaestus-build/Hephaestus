import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Mark } from "./Mark";

const meta = preview.meta({
	component: Mark,
	args: examples.Mark,
	decorators: [
		(Story) => (
			<PartStage name="Mark">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Cover = meta.story({ args: { cover: true } });
export const Decorative = meta.story({ args: { "aria-label": undefined, "aria-hidden": true } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
