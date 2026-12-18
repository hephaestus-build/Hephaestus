import type { StoryContext } from "@storybook/react-vite";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Toggle } from "@/components/ui/toggle";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { expectFocusRing, expectSolidFocusLine } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

/**
 * A toggle carries four states at once, and each one owns a different channel so that no two of them
 * can look alike: **hover** paints the background, **selection** sets the border colour and the type
 * weight, **focus-visible** draws the ring and its solid outline, **disabled** drops the opacity.
 *
 * Selection stays off the background on purpose. `--muted`, `--accent` and `--secondary` are one and
 * the same colour in this theme, so any pressed background is also the hover background — which is
 * how a chosen filter came to look exactly like the filter the pointer happened to be resting on, on
 * every segmented picker in the app at once.
 *
 * The weight is not decoration. WCAG 2.2 SC 1.4.1 does not accept a hue as the only visual sign of
 * which item is chosen, and a border colour is still a hue, so the selected segment is also the bold
 * one.
 *
 * @see https://www.w3.org/WAI/WCAG22/Understanding/use-of-color.html
 */
const meta = preview.meta({
	component: Toggle,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { children: "Set by hand", variant: "outline" },
});

/** One toggle, driven by the controls panel. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("button", { name: "Set by hand" });
		await expect(toggle).not.toHaveAttribute("data-pressed");
		await expect(toggle).toHaveAttribute("aria-pressed", "false");
		await expect(getComputedStyle(toggle).borderTopColor).toBe(
			themeColor(toggle, "input", "border-top-color"),
		);
	},
});

export const DefaultDark = meta.story({ ...Default.input, globals: { theme: "dark" } });

/** The same toggle holding the chosen value. */
export const Pressed = meta.story({
	args: { defaultPressed: true },
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("button", { name: "Set by hand" });
		await expect(toggle).toHaveAttribute("data-pressed");
		await expect(toggle).toHaveAttribute("aria-pressed", "true");
		await expect(getComputedStyle(toggle).borderTopColor).toBe(
			themeColor(toggle, "primary", "border-top-color"),
		);
	},
});

export const PressedDark = meta.story({ ...Pressed.input, globals: { theme: "dark" } });

/** `quiet` takes the quiet button's look, for a toggle in a row of quiet actions, such as a vote. */
export const QuietPressed = meta.story({
	args: { variant: "quiet", defaultPressed: true },
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("button", { name: "Set by hand" });
		await expect(toggle).toHaveAttribute("aria-pressed", "true");
		await expect(getComputedStyle(toggle).backgroundColor).toBe(themeColor(toggle, "muted"));
		await expect(getComputedStyle(toggle).color).toBe(themeColor(toggle, "foreground", "color"));
	},
});

/** Not pressed, `quiet` rests muted with no ground, as the quiet button does. */
export const QuietNotPressed = meta.story({
	args: { variant: "quiet" },
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("button", { name: "Set by hand" });
		await expect(toggle).toHaveAttribute("aria-pressed", "false");
		await expect(getComputedStyle(toggle).color).toBe(
			themeColor(toggle, "muted-foreground", "color"),
		);
	},
});

/**
 * Focus draws a solid line in the ring colour as the outline, outside the border, so a selected
 * toggle shows its focus and keeps its selected border.
 */
export const FocusedWhilePressed = meta.story({
	// No transition, so the play reads the settled colours.
	args: { className: "transition-none" },
	play: async ({ canvas, userEvent }) => {
		const toggle = canvas.getByRole("button", { name: "Set by hand", pressed: false });
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(toggle).toHaveAttribute("data-pressed");
		await expect(toggle).toHaveAttribute("aria-pressed", "true");
		await expect(getComputedStyle(toggle).borderTopColor).toBe(
			themeColor(toggle, "primary", "border-top-color"),
		);
		await expectFocusRing(toggle);
		await expectSolidFocusLine(toggle);
	},
});

export const FocusedWhilePressedDark = meta.story({
	...FocusedWhilePressed.input,
	globals: { theme: "dark" },
});

/**
 * The hover specimen wears `bg-muted text-foreground` — the two utilities the base recipe applies on
 * `:hover` — because a play function drives synthetic pointer events, which never place a real
 * pointer over an element and so never match `:hover`. Comparing the pressed toggle against it is
 * still the regression this file exists for: it fails the moment selection borrows that fill back.
 */
function StateBoard() {
	return (
		<div className="flex flex-col gap-6">
			<div className="flex flex-wrap items-center gap-3">
				<Toggle variant="outline" defaultPressed>
					Selected
				</Toggle>
				<Toggle variant="outline">Not selected</Toggle>
				<Toggle variant="outline" className="bg-muted text-foreground">
					Hovered
				</Toggle>
				<Toggle variant="outline" disabled>
					Disabled
				</Toggle>
				<Toggle variant="outline" disabled defaultPressed>
					Disabled and selected
				</Toggle>
			</div>
			<ToggleGroup variant="outline" size="sm" aria-label="Filter practices" defaultValue={["all"]}>
				<ToggleGroupItem value="all">All</ToggleGroupItem>
				<ToggleGroupItem value="overrides">Set by hand</ToggleGroupItem>
				<ToggleGroupItem value="paused" disabled>
					Paused
				</ToggleGroupItem>
			</ToggleGroup>
		</div>
	);
}

async function expectOneChannelPerState(canvas: StoryContext["canvas"]) {
	const toggleNamed = (name: string) => canvas.getByRole("button", { name });

	const selected = getComputedStyle(toggleNamed("Selected"));
	const plain = getComputedStyle(toggleNamed("Not selected"));
	const hovered = getComputedStyle(toggleNamed("Hovered"));
	const off = toggleNamed("Disabled");
	const groupOff = toggleNamed("Paused");

	await expect(selected.borderTopColor).not.toBe(plain.borderTopColor);
	await expect(Number(selected.fontWeight)).toBeGreaterThan(Number(plain.fontWeight));

	await expect(selected.backgroundColor).toBe(plain.backgroundColor);
	await expect(selected.backgroundColor).not.toBe(hovered.backgroundColor);
	await expect(hovered.borderTopColor).toBe(plain.borderTopColor);
	await expect(hovered.fontWeight).toBe(plain.fontWeight);

	// The focus ring is drawn as a box-shadow, so a selected toggle that shadows exactly like an
	// unselected one leaves that channel to focus alone.
	await expect(selected.boxShadow).toBe(plain.boxShadow);

	await expect(getComputedStyle(off).opacity).toBe("0.5");
	await expect(getComputedStyle(off).borderTopColor).toBe(plain.borderTopColor);
	// A disabled group item stays focusable, so it carries `aria-disabled` instead of the native
	// attribute, and the recipe has to answer to both spellings.
	await expect(groupOff).toHaveAttribute("aria-disabled", "true");
	await expect(getComputedStyle(groupOff).opacity).toBe("0.5");
}

async function expectSegmentsJoinOnce(canvas: StoryContext["canvas"]) {
	const group = canvas.getByRole("group", { name: "Filter practices" });
	const [first, second, third] = within(group).getAllByRole("button");
	if (!first || !second || !third) {
		throw new Error("The segmented run needs three segments");
	}

	// One pixel of overlap per seam, so two neighbouring one-pixel borders read as one line rather
	// than as a two-pixel rule, and the selected segment keeps a border on all four sides.
	await expect(second.getBoundingClientRect().left).toBeCloseTo(
		first.getBoundingClientRect().right - 1,
		0,
	);
	await expect(third.getBoundingClientRect().left).toBeCloseTo(
		second.getBoundingClientRect().right - 1,
		0,
	);

	// The ends of the run are round and its middle is square, which is what makes three buttons look
	// like one control.
	await expect(getComputedStyle(first).borderTopLeftRadius).not.toBe("0px");
	await expect(getComputedStyle(first).borderTopRightRadius).toBe("0px");
	await expect(getComputedStyle(second).borderTopLeftRadius).toBe("0px");
	await expect(getComputedStyle(third).borderTopRightRadius).not.toBe("0px");
}

/** Every state side by side, so a treatment that collides with another one is visible at a glance. */
export const States = meta.story({
	// A board of fixed states, not one toggle: there is no single set of args for the panel to drive,
	// so it says so rather than offering controls that edit nothing.
	parameters: { controls: { disable: true } },
	render: () => <StateBoard />,
	play: async ({ canvas }) => {
		await expectOneChannelPerState(canvas);
		await expectSegmentsJoinOnce(canvas);
	},
});

/**
 * The same board on the dark palette, where `--primary` inverts from near-black to white. The class
 * sits on a wrapper rather than on the theme global so that the Docs page can show both palettes at
 * once instead of repainting itself.
 */
export const StatesOnDark = meta.story({
	parameters: { controls: { disable: true } },
	render: () => (
		<div className="dark rounded-lg border border-border bg-background p-4 text-foreground">
			<StateBoard />
		</div>
	),
	play: async ({ canvas }) => {
		await expectOneChannelPerState(canvas);
		await expectSegmentsJoinOnce(canvas);
	},
});
