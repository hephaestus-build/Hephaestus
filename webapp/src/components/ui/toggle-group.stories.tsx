import { CodeIcon, TextIcon } from "lucide-react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";

const meta = preview.meta({
	component: ToggleGroup,
	subcomponents: { ToggleGroupItem },
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		variant: "outline",
		size: "sm",
		defaultValue: ["rendered"],
		"aria-label": "How to show the feedback",
		onValueChange: fn(),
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
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

/**
 * The change of one toggle saves. The group keeps its value, its look and its focus, and ignores
 * presses. The toggle that saves keeps its label and shows its spinner after a second.
 */
export const Pending = meta.story({
	parameters: { controls: { disable: true } },
	render: ({ onValueChange }) => (
		<ToggleGroup
			variant="button"
			spacing={2}
			value={["rendered"]}
			onValueChange={onValueChange}
			pending
			aria-label="How to show the feedback"
		>
			<ToggleGroupItem value="rendered" pending>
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
