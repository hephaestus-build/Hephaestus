import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { DecisionFlow } from "./DecisionFlow";
import { JamCanvas } from "./FigJam";

const meta = preview.meta({
	component: DecisionFlow,
	parameters: { layout: "padded" },
	decorators: [caption("DecisionFlow")],
	args: {
		start: { shape: "pill", label: "At home", color: "blue" },
		decision: "Space?",
		exits: [
			{ when: "Yes", target: { shape: "rectangle", label: "Save map", color: "green" } },
			{ when: "No", target: { shape: "rectangle", label: "Clear space", color: "pink" } },
		],
	},
	render: (args) => (
		<JamCanvas>
			<DecisionFlow {...args} />
		</JamCanvas>
	),
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

export const RightToLeft = meta.story({
	decorators: [
		(Story) => (
			<div dir="rtl">
				<Story />
			</div>
		),
	],
	globals: { viewport: { value: "reflow" } },
});
