import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Passage } from "./Preview";

const meta = preview.meta({
	component: Passage,
	args: examples.Passage,
	decorators: [
		(Story) => (
			<PartStage name="Passage">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Unquoted = meta.story({ args: { quote: undefined } });
export const NotFound = meta.story({ args: { quote: "21:41" } });
export const Ambiguous = meta.story({ args: { text: "21:40 and 21:40" } });
export const Overlapping = meta.story({ args: { text: "aaaa", quote: "aaa" } });
export const Literal = meta.story({
	args: { text: "Use <gate> & \nleave at 21:45.", quote: "<gate>" },
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
