import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { StepIndicator } from "./StepIndicator";

const meta = preview.meta({
	component: StepIndicator,
	args: { steps: ["Name", "Tools", "People"] },
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"Shows the steps of a sequence. A finished step has a check mark and the open step is marked as current.",
			},
		},
	},
});

export const FirstStep = meta.story({
	args: { current: 1 },
});

export const SecondStep = meta.story({
	args: { current: 2 },
	play: async ({ canvas }) => {
		const steps = within(canvas.getByRole("list", { name: "Steps" }));
		await expect(steps.getByRole("listitem", { current: "step" })).toHaveTextContent(
			"Step 2: Tools",
		);
		steps.getByText("Step 1: Name, completed");
	},
});

export const LastStep = meta.story({
	args: { current: 3 },
});

export const OnAPhone = meta.story({
	...SecondStep.input,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
