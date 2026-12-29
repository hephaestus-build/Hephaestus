import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	ColorPicker,
	ColorPickerArea,
	ColorPickerEyeDropper,
	ColorPickerInput,
	ColorPickerSlider,
	ColorPickerSwatch,
	ColorPickerSwatches,
	ColorPickerSwatchItem,
} from "@/components/ui/color-picker";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Popover, PopoverContent, PopoverTitle, PopoverTrigger } from "@/components/ui/popover";
import { expectFocusRing } from "@/stories/focus";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { expectGenuinelyDisabled, expectTouchTarget } from "@/test/controls";

const presets = [
	{ name: "Red", value: "#dc2626" },
	{ name: "Ember", value: "#ea580c" },
	{ name: "Amber", value: "#d97706" },
	{ name: "Green", value: "#16a34a" },
	{ name: "Teal", value: "#0d9488" },
	{ name: "Blue", value: "#2563eb" },
	{ name: "Violet", value: "#7c3aed" },
	{ name: "White", value: "#ffffff" },
];

function Presets() {
	return (
		<ColorPickerSwatches aria-label="Suggested colors">
			{presets.map(({ name, value }) => (
				<ColorPickerSwatchItem key={value} value={value} aria-label={name} />
			))}
		</ColorPickerSwatches>
	);
}

/**
 * No APG pattern covers a whole color picker. The thumbs are sliders and the presets are a listbox, so the plays check
 * the keys of those two patterns. Every part edits one value.
 */
const meta = preview.meta({
	component: ColorPicker,
	subcomponents: {
		ColorPickerArea,
		ColorPickerSlider,
		ColorPickerInput,
		ColorPickerSwatch,
		ColorPickerSwatches,
		ColorPickerSwatchItem,
		ColorPickerEyeDropper,
	},
	parameters: {
		layout: "padded",
		controls: { include: ["space", "format", "disabled", "readOnly"] },
	},
	argTypes: {
		space: { control: "inline-radio", options: ["hsv", "hsl", "oklch"] },
		format: { control: "select", options: ["hex", "hsl", "srgb", "oklch"] },
	},
	args: {
		"aria-label": "Label color",
		space: "hsv",
		format: "hex",
		disabled: false,
		readOnly: false,
		defaultValue: "#2563eb",
		onValueChange: fn(),
		onValueCommit: fn(),
	},
	render: (args) => (
		<ColorPicker {...args}>
			<ColorPickerArea />
			<ColorPickerSlider channel="hue" />
			<div className="flex items-center gap-2">
				<ColorPickerSwatch />
				<ColorPickerInput aria-label="Color code" />
				<ColorPickerEyeDropper />
			</div>
			<Presets />
		</ColorPicker>
	),
});

/** Each thumb is a tab stop that shows focus. Arrow keys move the color, and each key press commits it once. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("group", { name: "Label color" })).toBeVisible();
		await expect(canvas.getByRole("img")).toHaveAccessibleName(/blue/u);
		const area = canvas.getByRole("slider", { name: "Saturation and brightness" });
		await userEvent.tab();
		await expectFocusRing(area);
		await userEvent.keyboard("{Home}");
		// Home takes the saturation to zero, which leaves a gray of the same brightness.
		await expect(canvas.getByRole("textbox", { name: "Color code" })).toHaveValue("#ebebeb");
		await expect(args.onValueCommit).toHaveBeenCalledTimes(1);
		await expect(args.onValueCommit).toHaveBeenLastCalledWith(
			"#ebebeb",
			expect.objectContaining({ reason: "step-key" }),
		);
		await userEvent.keyboard("{End}{Tab}");
		const hue = canvas.getByRole("slider", { name: "Hue" });
		await expectFocusRing(hue);
		await userEvent.keyboard("{Home}");
		await expect(hue).toHaveAttribute("aria-valuenow", "0");
		await expect(canvas.getByRole("textbox", { name: "Color code" })).toHaveValue("#eb0000");
	},
});

/** The edges of the area, the tracks and a white preset stay visible on a dark page. */
export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** The presets are one tab stop, and arrow keys move without picking. A press or Enter picks a color, and typing that color selects its preset too. */
export const PresetColors = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("listbox", { name: "Suggested colors" })).toBeVisible();
		canvas.getByRole("textbox", { name: "Color code" }).focus();
		await userEvent.tab();
		if (canvas.queryByRole("button", { name: "Pick a color from the screen" }) !== null) {
			await userEvent.tab();
		}
		await expectFocusRing(canvas.getByRole("option", { name: "Blue" }));
		await userEvent.keyboard("{End}");
		await expect(canvas.getByRole("option", { name: "White" })).toHaveFocus();
		await userEvent.keyboard("{Home}");
		await expect(canvas.getByRole("option", { name: "Red" })).toHaveFocus();
		// Moving picks nothing, so a person can pass the presets without a change to their color.
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await userEvent.tab();
		await expect(canvas.getByRole("option", { name: "Red" })).not.toHaveFocus();
		await userEvent.click(canvas.getByRole("option", { name: "Green" }));
		await expect(args.onValueCommit).toHaveBeenLastCalledWith(
			"#16a34a",
			expect.objectContaining({ reason: "item-press" }),
		);
		await userEvent.keyboard("{ArrowRight}{Enter}");
		await expect(canvas.getByRole("option", { name: "Teal" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const code = canvas.getByRole("textbox", { name: "Color code" });
		await expect(code).toHaveValue("#0d9488");
		await userEvent.clear(code);
		await userEvent.type(code, "white{Enter}");
		await expect(canvas.getByRole("option", { selected: true })).toHaveAccessibleName("White");
	},
});

/** The code field reads any CSS color. Escape and text that is not a color return to the last color. */
export const TypedColor = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const code = canvas.getByRole("textbox", { name: "Color code" });
		await userEvent.clear(code);
		await userEvent.type(code, "rebeccapurple{Enter}");
		await expect(code).toHaveValue("#663399");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"#663399",
			expect.objectContaining({ reason: "input-commit" }),
		);
		await userEvent.clear(code);
		await userEvent.type(code, "not a color{Enter}");
		await expect(code).toHaveValue("#663399");
		await userEvent.type(code, "00{Escape}");
		await expect(code).toHaveValue("#663399");
		await expect(args.onValueChange).toHaveBeenCalledTimes(1);
	},
});

/** A caller can refuse a change. Every part then keeps the color it had. */
export const RefusedChange = meta.story({
	args: {
		onValueChange: fn<NonNullable<ComponentProps<typeof ColorPicker>["onValueChange"]>>(
			(_value, details) => {
				details.cancel();
			},
		),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("option", { name: "Green" }));
		await expect(args.onValueChange).toHaveBeenCalledWith("#16a34a", expect.anything());
		await expect(canvas.getByRole("option", { selected: true })).toHaveAccessibleName("Blue");
		await expect(canvas.getByRole("textbox", { name: "Color code" })).toHaveValue("#2563eb");
	},
});

/** A second slider edits the transparency. The checkerboard shows through the color, and the code gets two more digits. */
export const WithTransparency = meta.story({
	args: { "aria-label": "Highlight color", defaultValue: "#ea580c80" },
	render: (args) => (
		<ColorPicker {...args}>
			<ColorPickerArea />
			<ColorPickerSlider channel="hue" />
			<ColorPickerSlider channel="alpha" />
			<div className="flex items-center gap-2">
				<ColorPickerSwatch />
				<ColorPickerInput aria-label="Color code" />
			</div>
		</ColorPicker>
	),
	play: async ({ canvas, userEvent }) => {
		const alpha = canvas.getByRole("slider", { name: "Alpha" });
		alpha.focus();
		await userEvent.keyboard("{End}");
		await expect(canvas.getByRole("textbox", { name: "Color code" })).toHaveValue("#ea580c");
		await userEvent.keyboard("{Home}");
		await expect(canvas.getByRole("textbox", { name: "Color code" })).toHaveValue("#ea580c00");
	},
});

/** OKLCH keeps the perceived lightness while the hue changes. Its area is painted, because no gradient has this shape. */
export const EvenLightness = meta.story({
	args: {
		"aria-label": "Chart color",
		space: "oklch",
		format: "oklch",
		defaultValue: "oklch(0.62 0.19 259)",
	},
	play: async ({ canvas, canvasElement, userEvent }) => {
		await expect(canvasElement.querySelector("canvas")).toBeVisible();
		canvas.getByRole("slider", { name: "Hue" }).focus();
		await userEvent.keyboard("{Home}");
		await expect(canvas.getByRole("textbox", { name: "Color code" })).toHaveDisplayValue(
			/^oklch\(0\.62 /u,
		);
	},
});

function LabelColor(args: React.ComponentProps<typeof ColorPicker>) {
	const [color, setColor] = useState("#ea580c");
	return (
		<Field className="max-w-64">
			<FieldLabel>Label color</FieldLabel>
			<ColorPicker
				{...args}
				value={color}
				onValueChange={(next, details) => {
					args.onValueChange?.(next, details);
					setColor(next);
				}}
			>
				<Popover>
					<PopoverTrigger
						aria-label={`Label color ${color}`}
						render={<Button variant="outline" className="justify-start" />}
					>
						<ColorPickerSwatch className="size-4 rounded-sm" />
						<span className="font-mono">{color}</span>
					</PopoverTrigger>
					<PopoverContent align="start" className="w-64 gap-3">
						<PopoverTitle>Label color</PopoverTitle>
						<ColorPickerArea className="h-32" />
						<ColorPickerSlider channel="hue" />
						<ColorPickerInput aria-label="Color code" />
						<Presets />
					</PopoverContent>
				</Popover>
			</ColorPicker>
			<FieldDescription>The label keeps its name beside the color.</FieldDescription>
		</Field>
	);
}

/** In a form, a `Popover` keeps the picker behind one button. The button shows the color, and Escape returns focus to it. */
export const InAPopover = meta.story({
	args: { "aria-label": undefined, defaultValue: undefined },
	render: (args) => <LabelColor {...args} />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("group", { name: "Label color" })).toBeVisible();
		const trigger = canvas.getByRole("button", { name: "Label color #ea580c" });
		await userEvent.click(trigger);
		await expectSettledVisible(await screen.findByRole("listbox", { name: "Suggested colors" }));
		await userEvent.click(screen.getByRole("option", { name: "Violet" }));
		await expect(trigger).toHaveTextContent("#7c3aed");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(screen.queryByRole("listbox")).toBeNull();
	},
});

/** The eyedropper reads a color from the screen in a browser that supports it, and hides elsewhere. */
export const FromTheScreen = meta.story({
	beforeEach: () => {
		const original = Object.getOwnPropertyDescriptor(window, "EyeDropper");
		Object.defineProperty(window, "EyeDropper", {
			configurable: true,
			value: class {
				readonly open = fn().mockResolvedValue({ sRGBHex: "#0d9488" });
			},
		});
		return () => {
			Reflect.deleteProperty(window, "EyeDropper");
			if (original !== undefined) {
				Object.defineProperty(window, "EyeDropper", original);
			}
		};
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Pick a color from the screen" }));
		await waitFor(async () =>
			expect(args.onValueCommit).toHaveBeenLastCalledWith(
				"#0d9488",
				expect.objectContaining({ reason: "eye-dropper-pick" }),
			),
		);
		await expect(canvas.getByRole("option", { selected: true })).toHaveAccessibleName("Teal");
	},
});

/** A disabled picker takes no focus, no key and no press. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ args, canvas, userEvent }) => {
		await expectGenuinelyDisabled(canvas.getByRole("textbox", { name: "Color code" }));
		await userEvent.click(canvas.getByRole("option", { name: "Green" }));
		await userEvent.tab();
		for (const slider of canvas.getAllByRole("slider")) {
			await expect(slider).toHaveAttribute("aria-disabled", "true");
			await expect(slider).not.toHaveFocus();
		}
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A read-only picker keeps its tab stops, so a person can read and copy the color. No key changes it. */
export const ReadOnly = meta.story({
	args: { readOnly: true },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("slider", { name: "Saturation and brightness" })).toHaveFocus();
		await userEvent.keyboard("{Home}");
		await expect(canvas.getByRole("textbox", { name: "Color code" })).toHaveAttribute("readonly");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** In a right-to-left page both axes start at the right. Left arrow increases the hue, and the thumb follows. */
export const RightToLeft = meta.story({
	args: { dir: "rtl", lang: "ar", "aria-label": "لون التصنيف" },
	play: async ({ canvas, userEvent }) => {
		const hue = canvas.getByRole("slider", { name: "Hue" });
		hue.focus();
		await userEvent.keyboard("{Home}{ArrowLeft}");
		await expect(hue).toHaveAttribute("aria-valuenow", "1");
		const track = hue.parentElement?.getBoundingClientRect();
		await userEvent.keyboard("{Home}");
		await expect(hue.getBoundingClientRect().right).toBeCloseTo(track?.right ?? Number.NaN, 0);
		await userEvent.keyboard("{End}");
		await expect(hue.getBoundingClientRect().left).toBeCloseTo(track?.left ?? Number.NaN, 0);
		await expect(getComputedStyle(canvas.getByRole("textbox")).direction).toBe("ltr");
	},
});

/** At 320 px the page does not scroll sideways, and each preset keeps a 24 px target. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		for (const option of canvas.getAllByRole("option")) {
			await expectTouchTarget(option);
		}
	},
});
