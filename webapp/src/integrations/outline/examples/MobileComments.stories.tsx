import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { MobileComments } from "./MobileComments";

const meta = preview.meta({
	component: MobileComments,
	args: examples.MobileComments,
	decorators: [
		(Story) => (
			<PartStage name="MobileComments">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Unresolved = meta.story({ args: { resolved: false, threads: [d.question] } });
export const Empty = meta.story({ args: { threads: [] } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
