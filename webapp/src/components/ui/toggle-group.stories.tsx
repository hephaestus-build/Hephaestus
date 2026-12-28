import { CodeIcon, TextIcon } from "lucide-react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";

import { expectFocusRing, paintedLayers } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

const meta = preview.meta({
	component: ToggleGroup,
	subcomponents: { ToggleGroupItem },
	parameters: {
		layout: "padded",
		controls: {
			include: ["variant", "size", "spacing", "orientation", "deselectable", "loop", "disabled"],
		},
	},
	args: {
		variant: "outline",
		size: "sm",
		spacing: 0,
		orientation: "horizontal",
		deselectable: true,
		loop: true,
		disabled: false,
		defaultValue: ["rendered"],
		"aria-label": "How to show the feedback",
		onValueChange: fn(),
	},
	argTypes: {
		variant: {
			control: "select",
			options: ["default", "outline", "quiet", "chip", "filled", "action", "button"],
		},
		size: { control: "inline-radio", options: ["sm", "default", "lg"] },
		orientation: { control: "inline-radio", options: ["horizontal", "vertical"] },
		spacing: { control: { type: "range", min: 0, max: 4, step: 1 } },
	},
	render: (args) => (
		<ToggleGroup {...args}>
			<ToggleGroupItem value="rendered">
				<TextIcon aria-hidden />
				Rendered
			</ToggleGroupItem>
			<ToggleGroupItem value="source">
				<CodeIcon aria-hidden />
				Source
			</ToggleGroupItem>
		</ToggleGroup>
	),
});

/** A group has one tab stop. Arrow keys move focus without changing the selection. */
export const HorizontalHasNoAriaOrientation = meta.story({
	name: "Keyboard",
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "How to show the feedback" });
		await expect(group).not.toHaveAttribute("aria-orientation");
		await expect(group).toHaveAttribute("data-orientation", "horizontal");
		const rendered = canvas.getByRole("button", { name: "Rendered" });
		const source = canvas.getByRole("button", { name: "Source" });
		await userEvent.tab();
		await expect(rendered).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(source).toHaveFocus();
		await expect(rendered).toHaveAttribute("aria-pressed", "true");
		await userEvent.keyboard(" ");
		await expect(source).toHaveAttribute("aria-pressed", "true");
		await expect(rendered).toHaveAttribute("aria-pressed", "false");
		await expect(args.onValueChange).toHaveBeenCalledWith(
			["source"],
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/** In a column the Down arrow reaches the second choice. */
export const VerticalHasNoAriaOrientation = meta.story({
	name: "Vertical",
	args: { orientation: "vertical" },
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group");
		await expect(group).not.toHaveAttribute("aria-orientation");
		await expect(group).toHaveAttribute("data-orientation", "vertical");
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}");
		await expect(canvas.getByRole("button", { name: "Source" })).toHaveFocus();
	},
});

export const RightToLeft = meta.story({
	args: { dir: "rtl" },
	play: async ({ canvas, userEvent }) => {
		const first = canvas.getByRole("button", { name: "Rendered" });
		const second = canvas.getByRole("button", { name: "Source" });
		await expect(first.getBoundingClientRect().left).toBeCloseTo(
			second.getBoundingClientRect().right - 1,
			0,
		);
		await expect(getComputedStyle(first).borderTopLeftRadius).toBe("0px");
		await expect(getComputedStyle(second).borderTopRightRadius).toBe("0px");
		await userEvent.tab();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(second).toHaveFocus();
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

/**
 * The change of one toggle saves. The group keeps its value, its look and its focus, and ignores
 * presses. The toggle that saves keeps its label and shows its spinner after a second.
 */
export const Pending = meta.story({
	args: { variant: "button", spacing: 2, pending: true },
	render: (args) => (
		<ToggleGroup {...args}>
			<ToggleGroupItem value="rendered" pending={args.pending}>
				<TextIcon aria-hidden />
				Rendered
			</ToggleGroupItem>
			<ToggleGroupItem value="source">
				<CodeIcon aria-hidden />
				Source
			</ToggleGroupItem>
		</ToggleGroup>
	),
	play: async ({ args, canvas, userEvent }) => {
		const saving = canvas.getByRole("button", { name: "Rendered", pressed: true });
		const waiting = canvas.getByRole("button", { name: "Source", pressed: false });
		for (const toggle of [saving, waiting]) {
			await expect(toggle).toHaveAttribute("aria-disabled", "true");
			await expect(getComputedStyle(toggle).opacity).toBe("1");
		}
		await userEvent.tab();
		await expect(saving).toHaveFocus();
		await userEvent.keyboard(" ");
		await userEvent.click(waiting);
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await waitFor(async () => expect(saving.querySelector('[data-slot="spinner"]')).toBeVisible(), {
			timeout: 3000,
		});
		await expect(saving.querySelector(`[data-slot="spinner"] + svg`)).not.toBeVisible();
		await expect(saving).toHaveAccessibleName("Rendered");
		await expect(waiting.querySelector('[data-slot="spinner"]')).toBeNull();
	},
});

const TONE_LABELS = {
	success: "Helpful",
	destructive: "Not helpful",
	neutral: "Not sure",
};

const TONES = ["success", "destructive", "neutral"] as const;
const TONE_BACKGROUNDS = {
	success: "success-pressed",
	destructive: "destructive-pressed",
	neutral: "muted",
} as const;

const groundOf = (button: HTMLElement) => getComputedStyle(button).backgroundColor;

/** Each tone at rest in the first group, and pressed in the second. */
function RestAndPressed({ quiet = false }: { quiet?: boolean }) {
	return (
		<div className="flex flex-col gap-2 p-4">
			{[false, true].map((pressed) => (
				<ToggleGroup
					key={String(pressed)}
					aria-label={pressed ? "Pressed" : "At rest"}
					className="flex-wrap"
					spacing={2}
					multiple
					defaultValue={pressed ? [...TONES] : []}
				>
					{TONES.map((tone) => (
						<ToggleGroupItem
							key={tone}
							value={tone}
							pressedTone={tone}
							variant={quiet ? "quiet" : "button"}
						>
							{TONE_LABELS[tone]}
						</ToggleGroupItem>
					))}
				</ToggleGroup>
			))}
		</div>
	);
}

/** Selection preserves the response tone under keyboard focus. */
export const PressedTones = meta.story({
	render: () => <RestAndPressed />,
	play: async ({ canvas, userEvent }) => {
		const atRest = within(canvas.getByRole("group", { name: "At rest" }));
		const chosen = within(canvas.getByRole("group", { name: "Pressed" }));
		for (const tone of TONES) {
			const rest = atRest.getByRole("button", { name: TONE_LABELS[tone], pressed: false });
			const pressed = chosen.getByRole("button", { name: TONE_LABELS[tone], pressed: true });
			await expect(groundOf(rest)).toBe(themeColor(rest, "button-outline"));
			await expect(groundOf(pressed)).toBe(themeColor(pressed, TONE_BACKGROUNDS[tone]));
		}
		// Each group is one Tab stop, and the arrow keys move inside it.
		await userEvent.tab();
		await expect(atRest.getByRole("button", { name: TONE_LABELS.success })).toHaveFocus();
		await userEvent.tab();
		for (const tone of TONES) {
			const pressed = chosen.getByRole("button", { name: TONE_LABELS[tone] });
			await expect(pressed).toHaveFocus();
			const ring = themeColor(pressed, "ring");
			await waitFor(async () => {
				await expectFocusRing(pressed);
				const { borderTopColor, boxShadow } = getComputedStyle(pressed);
				await expect(borderTopColor).toBe(ring);
				await expect(paintedLayers(boxShadow).join(" ")).toContain(ring);
			});
			await userEvent.keyboard("{ArrowRight}");
		}
	},
});

export const PressedTonesDark = meta.story({
	...PressedTones.input,
	globals: { theme: "dark" },
});

/**
 * Quiet responses, as the practice feedback card draws its ratings: no border and no ground at
 * rest, so they sit below the card's action, and the same tint as an outlined response once pressed.
 */
export const QuietTones = meta.story({
	render: () => <RestAndPressed quiet />,
	play: async ({ canvas }) => {
		for (const tone of TONES) {
			const rest = canvas.getByRole("button", { name: TONE_LABELS[tone], pressed: false });
			const pressed = canvas.getByRole("button", { name: TONE_LABELS[tone], pressed: true });
			await expect(groundOf(rest)).toBe("rgba(0, 0, 0, 0)");
			await expect(groundOf(pressed)).toBe(themeColor(pressed, TONE_BACKGROUNDS[tone]));
		}
	},
});

export const QuietTonesDark = meta.story({ ...QuietTones.input, globals: { theme: "dark" } });
