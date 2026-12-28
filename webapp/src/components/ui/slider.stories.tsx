import type { ComponentProps } from "react";
import { expect, fireEvent, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	Slider,
	SliderControl,
	SliderIndicator,
	SliderThumb,
	SliderTrack,
	SliderValue,
} from "@/components/ui/slider";
import { paintedLayers } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";
import { expectGenuinelyDisabled, expectTouchTarget } from "@/test/controls";

const clock = (minutes: number) =>
	`${String(Math.floor(minutes / 60)).padStart(2, "0")}:${String(minutes % 60).padStart(2, "0")}`;

function TextSize(args: ComponentProps<typeof Slider>) {
	return (
		<Slider {...args}>
			<div className="flex items-baseline gap-3">
				<FieldLabel>Text size</FieldLabel>
				<SliderValue />
			</div>
			<SliderControl>
				<SliderTrack>
					<SliderIndicator />
					<SliderThumb />
				</SliderTrack>
			</SliderControl>
		</Slider>
	);
}

function QuietHours(args: ComponentProps<typeof Slider>) {
	return (
		<Slider {...args}>
			<div className="flex items-baseline gap-3">
				<FieldLabel>Quiet hours</FieldLabel>
				<SliderValue />
			</div>
			<SliderControl>
				<SliderTrack>
					<SliderIndicator />
					<SliderThumb index={0} aria-label="Start of quiet hours" />
					<SliderThumb index={1} aria-label="End of quiet hours" />
				</SliderTrack>
			</SliderControl>
		</Slider>
	);
}

/** The box that a person sees for a range input, which itself is visually hidden inside it. */
function thumbOf(input: HTMLElement): HTMLElement {
	const thumb = input.closest<HTMLElement>("[data-slot='slider-thumb']");
	if (thumb === null) {
		throw new Error("The range input is not inside a slider thumb.");
	}
	return thumb;
}

function centerOf(element: HTMLElement) {
	const { left, top, width, height } = element.getBoundingClientRect();
	return { x: left + width / 2, y: top + height / 2 };
}

function partOf(input: HTMLElement, part: "control" | "track") {
	const element = input.closest<HTMLElement>(`[data-slot='slider-${part}']`);
	if (element === null) {
		throw new Error(`The thumb is not inside the slider ${part}.`);
	}
	return element;
}

const primaryButton = {
	button: 0,
	buttons: 1,
	pointerId: 1,
	pointerType: "mouse",
	isPrimary: true,
};

/**
 * A slider (APG): each thumb is a native range input inside the part that a person sees. The label of the `Field` names a single thumb.
 * In a range the label names the group, and each thumb has a name of its own.
 */
const meta = preview.meta({
	component: Slider,
	subcomponents: { SliderValue, SliderControl, SliderTrack, SliderIndicator, SliderThumb },
	parameters: {
		layout: "padded",
		controls: { include: ["step", "thumbAlignment", "disabled", "readOnly"] },
	},
	args: {
		defaultValue: 100,
		min: 80,
		max: 160,
		step: 5,
		thumbAlignment: "edge",
		disabled: false,
		readOnly: false,
		format: { style: "unit", unit: "percent" },
		locale: "en-GB",
		onValueChange: fn(),
		onValueCommit: fn(),
	},
	argTypes: {
		step: { control: "inline-radio", options: [1, 5, 10, 20] },
		thumbAlignment: { control: "inline-radio", options: ["edge", "center"] },
	},
	render: (args) => (
		<Field className="max-w-72">
			<TextSize {...args} />
			<FieldDescription>Changes the text in your drafts.</FieldDescription>
		</Field>
	),
});

/** Drag the thumb or press an arrow key. Release it to commit the new text size. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const slider = canvas.getByRole("slider", { name: "Text size" });
		await expect(slider).toHaveAccessibleDescription("Changes the text in your drafts.");
		await expect(slider).toHaveAttribute("aria-valuetext", "100%");
		const restingShadow = paintedLayers(getComputedStyle(thumbOf(slider)).boxShadow).length;

		await userEvent.click(canvas.getByText("Text size"));
		await expect(slider).toHaveFocus();
		await userEvent.keyboard("{Home}");
		await expect(slider).toHaveValue("80");
		await userEvent.keyboard("{ArrowRight}");
		await expect(slider).toHaveValue("85");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			85,
			expect.objectContaining({ reason: "step-key", thumb: 0 }),
		);
		await expect(args.onValueCommit).toHaveBeenLastCalledWith(
			85,
			expect.objectContaining({ reason: "step-key" }),
		);
		await userEvent.keyboard("{PageUp}");
		await expect(slider).toHaveValue("135");
		await userEvent.keyboard("{End}{ArrowUp}");
		await expect(slider).toHaveValue("160");
		await userEvent.keyboard("{ArrowDown}");
		await expect(canvas.getByText("155%")).toBeVisible();
		await expect(paintedLayers(getComputedStyle(thumbOf(slider)).boxShadow).length).toBeGreaterThan(
			restingShadow,
		);
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** Each end has its own name and tab stop. A thumb stops one hour before the other, and the value reads as a span. */
export const Range = meta.story({
	parameters: { controls: { include: ["thumbAlignment", "disabled", "readOnly"] } },
	args: {
		defaultValue: [540, 1020],
		min: 0,
		max: 1440,
		step: 30,
		minStepsBetweenThumbs: 2,
		format: clock,
	},
	render: (args) => (
		<Field className="max-w-72">
			<QuietHours {...args} />
			<FieldDescription>Messages wait until quiet hours end.</FieldDescription>
		</Field>
	),
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("group", { name: "Quiet hours" })).toHaveAccessibleDescription(
			"Messages wait until quiet hours end.",
		);
		const start = canvas.getByRole("slider", { name: "Start of quiet hours" });
		const end = canvas.getByRole("slider", { name: "End of quiet hours" });
		await expect(start).toHaveAttribute("aria-valuetext", "09:00");
		await expect(canvas.getByText("09:00 – 17:00")).toBeVisible();

		await userEvent.tab();
		await expect(start).toHaveFocus();
		await userEvent.keyboard("{End}");
		await expect(canvas.getByText("16:00 – 17:00")).toBeVisible();
		await userEvent.tab();
		await expect(end).toHaveFocus();
		await userEvent.keyboard("{Home}{ArrowRight}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			[960, 1050],
			expect.objectContaining({ reason: "step-key", thumb: 1 }),
		);
	},
});

/** A press on the track moves the thumb there. A drag reports each step and saves once, and Escape puts the thumb back. */
export const Pointer = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const slider = canvas.getByRole("slider", { name: "Text size" });
		const control = partOf(slider, "control");
		const track = partOf(slider, "track").getBoundingClientRect();
		const y = track.top + track.height / 2;
		await expect(control.getBoundingClientRect().height).toBeGreaterThanOrEqual(32);
		await expectTouchTarget(thumbOf(slider));

		const press = { ...primaryButton, clientX: track.right, clientY: y };
		await fireEvent.pointerDown(control, press);
		await fireEvent.pointerUp(control, { ...press, buttons: 0 });
		await expect(slider).toHaveValue("160");
		await expect(slider).toHaveFocus();
		await expect(args.onValueCommit).toHaveBeenLastCalledWith(
			160,
			expect.objectContaining({ reason: "track-press" }),
		);

		const thumb = centerOf(thumbOf(slider));
		const grab = { ...primaryButton, clientX: thumb.x, clientY: thumb.y };
		await fireEvent.pointerDown(thumbOf(slider), grab);
		await fireEvent.pointerMove(document, { ...grab, clientX: track.left + track.width / 2 });
		await expect(thumbOf(slider)).toHaveAttribute("data-dragging");
		await waitFor(async () => expect(slider).toHaveValue("120"));
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			120,
			expect.objectContaining({ reason: "drag" }),
		);
		await expect(args.onValueCommit).toHaveBeenCalledTimes(1);

		await userEvent.keyboard("{Escape}");
		await expect(slider).toHaveValue("160");
		await fireEvent.pointerUp(document, { ...grab, buttons: 0 });
		await expect(args.onValueCommit).toHaveBeenCalledTimes(1);
	},
});

/** At both ends the thumb stays inside the track, so the control lines up with its label. */
export const Ends = meta.story({
	play: async ({ canvas, userEvent }) => {
		const slider = canvas.getByRole("slider", { name: "Text size" });
		const track = partOf(slider, "track").getBoundingClientRect();
		await userEvent.tab();
		await userEvent.keyboard("{Home}");
		await expect(thumbOf(slider).getBoundingClientRect().left).toBeCloseTo(track.left, 0);
		await userEvent.keyboard("{End}");
		await expect(thumbOf(slider).getBoundingClientRect().right).toBeCloseTo(track.right, 0);
	},
});

/** The bottom is the minimum, and ArrowUp raises the value. */
export const Vertical = meta.story({
	args: { orientation: "vertical" },
	render: (args) => (
		<Slider {...args} className="w-fit">
			<SliderControl>
				<SliderTrack>
					<SliderIndicator />
					<SliderThumb aria-label="Text size" />
				</SliderTrack>
			</SliderControl>
		</Slider>
	),
	play: async ({ canvas, userEvent }) => {
		const slider = canvas.getByRole("slider", { name: "Text size" });
		await expect(slider).toHaveAttribute("aria-orientation", "vertical");
		await userEvent.tab();
		await userEvent.keyboard("{Home}");
		const low = centerOf(thumbOf(slider)).y;
		await userEvent.keyboard("{ArrowUp}");
		await expect(slider).toHaveValue("85");
		await expect(centerOf(thumbOf(slider)).y).toBeLessThan(low);
	},
});

/** The minimum is on the right, so ArrowLeft raises the value and the arrow follows the thumb. */
export const RightToLeft = meta.story({
	render: (args) => (
		<div dir="rtl">
			<Field className="max-w-72">
				<TextSize {...args} />
			</Field>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const slider = canvas.getByRole("slider", { name: "Text size" });
		const track = partOf(slider, "track").getBoundingClientRect();
		await userEvent.tab();
		await userEvent.keyboard("{Home}");
		await expect(thumbOf(slider).getBoundingClientRect().right).toBeCloseTo(track.right, 0);
		await userEvent.keyboard("{ArrowLeft}");
		await expect(slider).toHaveValue("85");
		await expect(centerOf(thumbOf(slider)).x).toBeLessThan(track.right);
	},
});

/** A disabled slider keeps its value on screen and takes no focus. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ args, canvas }) => {
		const slider = canvas.getByRole("slider", { name: "Text size" });
		await expectGenuinelyDisabled(slider);
		const control = partOf(slider, "control");
		const { left, top } = control.getBoundingClientRect();
		await fireEvent.pointerDown(control, { ...primaryButton, clientX: left, clientY: top });
		await expect(slider).toHaveValue("100");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A read-only slider takes focus, so a screen reader can read it, and no key moves it. */
export const ReadOnly = meta.story({
	args: { readOnly: true },
	play: async ({ args, canvas, userEvent }) => {
		const slider = canvas.getByRole("slider", { name: "Text size" });
		await userEvent.tab();
		await expect(slider).toHaveFocus();
		await expect(slider).toHaveAttribute("aria-readonly", "true");
		await userEvent.keyboard("{ArrowRight}");
		await expect(slider).toHaveValue("100");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** The error belongs to the group of a range, and both thumbs show it. */
export const Invalid = meta.story({
	parameters: { controls: { include: ["thumbAlignment", "disabled", "readOnly"] } },
	args: { ...Range.input.args },
	render: (args) => (
		<Field className="max-w-72" invalid>
			<QuietHours {...args} />
			<FieldError match>Leave at least 18 hours outside quiet hours.</FieldError>
		</Field>
	),
	play: async ({ canvas }) => {
		const group = canvas.getByRole("group", { name: "Quiet hours" });
		await expect(group).toHaveAccessibleDescription("Leave at least 18 hours outside quiet hours.");
		for (const slider of canvas.getAllByRole("slider")) {
			const thumb = thumbOf(slider);
			await expect(getComputedStyle(thumb).borderTopColor).toBe(
				themeColor(thumb, "destructive", "border-top-color"),
			);
		}
	},
});

/** At 320 px the slider takes the width of the page and nothing scrolls sideways. */
export const Reflow = meta.story({
	...Range.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Quiet hours" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
