import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Rating } from "@/components/ui/rating";
import { expectNoPageOverflow } from "@/stories/reflow";

const question = "How useful was this guide?";
const meta = preview.meta({
	component: Rating,
	args: {
		"aria-label": question,
		previewOnHover: true,
		deselectable: false,
		loop: false,
		disabled: false,
		onValueChange: fn(),
	},
	globals: { viewport: { value: "reflow" } },
	parameters: {
		layout: "padded",
		controls: { include: ["deselectable", "loop", "previewOnHover", "disabled"] },
	},
	render: (args) => (
		<div className="space-y-1">
			<p className="text-sm font-medium">{question}</p>
			<Rating {...args} />
		</div>
	),
});

/** The first Tab enters on the first score. An arrow changes it, and Space withdraws it. */
export const Default = meta.story({
	args: { deselectable: true },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("radiogroup", { name: question })).toBeVisible();
		await expect(canvas.queryByRole("radio", { checked: true })).toBeNull();
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("radio", { checked: true })).toHaveFocus();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(2, expect.anything());
		await userEvent.keyboard(" ");
		await expect(canvas.queryByRole("radio", { checked: true })).toBeNull();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(null, expect.anything());
		await expectNoPageOverflow();
	},
});

export const HalfStars = meta.story({
	args: { step: 0.5, defaultValue: 2 },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		await expect(args.onValueChange).toHaveBeenCalledWith(2.5, expect.anything());
		await expect(canvas.getByRole("radio", { checked: true })).toHaveAccessibleName(/2\.5/u);
	},
});

/** Pointer preview leaves the earlier answer intact until a press. */
export const Preview = meta.story({
	args: { defaultValue: 2 },
	play: async ({ canvas, userEvent, args }) => {
		const high = canvas.getByRole("radio", { name: /5 stars/u });
		await userEvent.hover(high);
		await expect(canvas.getByRole("radio", { checked: true })).toHaveAccessibleName(/2 stars/u);
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await userEvent.click(high);
		await expect(high).toBeChecked();
	},
});

/** An average can show a fraction of a star. It has one accessible name for the whole score. */
export const ReadOnly = meta.story({
	parameters: { controls: { include: ["value"] } },
	argTypes: { value: { control: { type: "range", min: 0, max: 5, step: 0.1 } } },
	args: {
		readOnly: true,
		value: 4.2,
		getValueLabel: (score, max) => `Guide rating, ${score} out of ${max}`,
	},
	render: ({ "aria-label": label, ...args }) => (
		<div>
			<p>{label}</p>
			<Rating {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Guide rating, 4.2 out of 5" })).toBeVisible();
		await expect(canvas.queryByRole("radio")).toBeNull();
	},
});

export const Disabled = meta.story({ args: { disabled: true, defaultValue: 3 } });
export const DarkMode = meta.story({
	args: { defaultValue: 3.5, step: 0.5 },
	globals: { theme: "dark" },
});
