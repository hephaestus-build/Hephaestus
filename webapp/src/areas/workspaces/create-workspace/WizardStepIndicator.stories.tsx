import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WizardStepIndicator } from "./WizardStepIndicator";

/**
 * Visual progress indicator for the workspace creation wizard.
 * Shows three steps (Connect, Select group, Configure) with
 * completed, current, and future states.
 */
const meta = preview.meta({
	component: WizardStepIndicator,
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"Three-step progress indicator with completed checkmarks, active highlight, and future muted states.",
			},
		},
	},
	argTypes: {
		currentStep: {
			control: { type: "inline-radio" },
			options: [1, 2, 3],
			description: "The currently active wizard step",
		},
	},
	decorators: [
		(Story) => (
			<div className="max-w-full">
				<Story />
			</div>
		),
	],
});

/**
 * Step 1 active — no completed steps.
 */
export const Step1Connect = meta.story({
	args: { currentStep: 1 },
});

/**
 * Step 2 active — step 1 shows a completed checkmark.
 */
export const Step2SelectGroup = meta.story({
	args: { currentStep: 2 },
	play: async ({ canvas }) => {
		const progress = within(canvas.getByRole("list", { name: "Setup progress" }));
		await expect(progress.getByRole("listitem", { current: "step" })).toHaveTextContent(
			"Step 2: Select group",
		);
	},
});

/**
 * Step 3 active — steps 1 and 2 show completed checkmarks.
 */
export const Step3Configure = meta.story({
	args: { currentStep: 3 },
});

export const OnAPhone = meta.story({
	...Step2SelectGroup.input,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
