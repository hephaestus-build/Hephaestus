import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Input } from "@/components/ui/input";
import {
	Stepper,
	StepperItem,
	StepperList,
	StepperTrigger,
	StepperPanel,
	StepperPrevious,
	StepperNext,
} from "@/components/ui/stepper";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Stepper,
	subcomponents: {
		StepperList,
		StepperItem,
		StepperTrigger,
		StepperPanel,
		StepperPrevious,
		StepperNext,
	},
	argTypes: {
		orientation: { control: "inline-radio", options: ["horizontal", "vertical"] },
		linear: {
			control: "boolean",
			description: "Require each preceding step before the next becomes available.",
		},
	},
	args: {
		orientation: "horizontal",
		loop: true,
		"aria-label": "Plan a practice",
		onValueChange: fn(),
		linear: true,
	},
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Stepper {...args}>
			<StepperList>
				<StepperItem value="goal">
					<StepperTrigger>Goal</StepperTrigger>
				</StepperItem>
				<StepperItem value="example">
					<StepperTrigger>Example</StepperTrigger>
				</StepperItem>
				<StepperItem value="review">
					<StepperTrigger>Review</StepperTrigger>
				</StepperItem>
			</StepperList>
			<StepperPanel value="goal">What do you want to practice?</StepperPanel>
			<StepperPanel value="example">Choose one change to try it on.</StepperPanel>
			<StepperPanel value="review">Check your plan before you share it.</StepperPanel>
			<div className="flex flex-wrap justify-between gap-2">
				<StepperPrevious>Back</StepperPrevious>
				<StepperNext>Next</StepperNext>
			</div>
		</Stepper>
	),
});

/** Arrow keys explore the sequence. Enter makes the focused step current. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Review" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		const example = canvas.getByRole("button", { name: "Example" });
		await expect(example).toHaveFocus();
		await expect(canvas.getByRole("button", { name: "Goal" })).toHaveAttribute(
			"aria-current",
			"step",
		);
		await userEvent.keyboard("{Enter}");
		await expect(example).toHaveAttribute("aria-current", "step");
		await expect(canvas.getByRole("group", { name: "Example" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Next" }));
		await expect(canvas.getByRole("button", { name: "Next" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Back" }));
		await expect(example).toHaveAttribute("aria-current", "step");
		await expectNoPageOverflow();
	},
});

export const Vertical = meta.story({
	args: { orientation: "vertical", linear: false },
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}{ArrowDown} ");
		await expect(canvas.getByRole("button", { name: "Review" })).toHaveAttribute(
			"aria-current",
			"step",
		);
	},
});

/** Returning to a kept panel restores a draft without saving it. */
export const KeepDraft = meta.story({
	parameters: { controls: { include: ["orientation", "loop"] } },
	render: (args) => (
		<Stepper {...args}>
			<StepperList>
				<StepperItem value="goal">
					<StepperTrigger>Goal</StepperTrigger>
				</StepperItem>
				<StepperItem value="review">
					<StepperTrigger>Review</StepperTrigger>
				</StepperItem>
			</StepperList>
			<StepperPanel value="goal" keepMounted>
				<Input aria-label="Practice goal" />
			</StepperPanel>
			<StepperPanel value="review">Read through your goal.</StepperPanel>
		</Stepper>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox"), "Explain the change");
		await userEvent.click(canvas.getByRole("button", { name: "Review" }));
		await expect(canvas.queryByRole("textbox")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Goal" }));
		await expect(canvas.getByRole("textbox")).toHaveValue("Explain the change");
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
	args: { defaultValue: "example" },
});
