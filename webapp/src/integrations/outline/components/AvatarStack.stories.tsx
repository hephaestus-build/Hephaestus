import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { AvatarStack } from "./AvatarStack";

const meta = preview.meta({
	component: AvatarStack,
	args: examples.AvatarStack,
	decorators: [
		(Story) => (
			<PartStage name="AvatarStack">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Single = meta.story({ args: { people: [d.mira] } });
export const Overflow = meta.story({ args: { people: [...d.editors, d.orin] } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
