import type { ComponentProps } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { changeSourceInput } from "@/stories/change-source-input";
import { expectSettledVisible } from "@/stories/overlay";

/** Relative luminance of a computed colour. A canvas also converts the `oklch()` that tokens compute to. */
function luminance(color: string) {
	const context = document.createElement("canvas").getContext("2d", { willReadFrequently: true });
	if (!context) {
		throw new Error("No 2D canvas");
	}
	context.fillStyle = color;
	context.fillRect(0, 0, 1, 1);
	const [red = 0, green = 0, blue = 0] = Array.from(
		context.getImageData(0, 0, 1, 1).data,
		(channel) => {
			const value = channel / 255;
			return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
		},
	);
	return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
}

/** WCAG contrast ratio of two opaque colours. */
function contrast(first: string, second: string) {
	const [a, b] = [luminance(first), luminance(second)];
	return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

/** The spinner is decoration, hidden from assistive technology, so no query by role finds it. */
const SPINNER = '[data-slot="spinner"]';

const ITEMS = [
	{ value: "propose", label: "Propose" },
	{ value: "deliver", label: "Deliver" },
] as const;

function ModeSelect({
	pending,
	onValueChange,
}: {
	pending?: boolean;
	onValueChange?: ComponentProps<typeof Select<"propose" | "deliver">>["onValueChange"];
}) {
	return (
		<Select items={ITEMS} defaultValue="propose" onValueChange={onValueChange}>
			<SelectTrigger aria-label="Feedback mode" pending={pending}>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label="Feedback mode">
				<SelectItem value="propose">Propose</SelectItem>
				<SelectItem value="deliver">Deliver</SelectItem>
			</SelectContent>
		</Select>
	);
}

/** `pending` on the trigger shows progress after a second and does not block a new choice. */
const meta = preview.meta({
	component: ModeSelect,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { onValueChange: fn() },
});

export const Default = meta.story();

export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Feedback mode" });
		await waitFor(async () => expect(trigger.querySelector(SPINNER)).toBeVisible(), {
			timeout: 3000,
		});
		await userEvent.click(trigger);
		await expectSettledVisible(await screen.findByRole("option", { name: "Deliver" }));
	},
});

/** A choice made from the keyboard says so: the caller gets UI SDK's change details with the value. */
export const KeyboardChoiceSaysSo = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const { user, keyboardSource } = changeSourceInput(userEvent);
		canvas.getByRole("combobox", { name: "Feedback mode" }).focus();
		await user.keyboard("{Enter}");
		await expectSettledVisible(await screen.findByRole("option", { name: "Deliver" }));
		await user.keyboard("{ArrowDown}{Enter}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"deliver",
			expect.objectContaining({ source: keyboardSource }),
		);
	},
});

/**
 * A keyboard user finds the highlighted option by its outline: the fill alone is too faint.
 * WCAG 1.4.11 asks 3:1 against the list.
 */
export const KeyboardHighlight = meta.story({
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("combobox", { name: "Feedback mode" }).focus();
		await userEvent.keyboard("{Enter}");
		const option = await screen.findByRole("option", { name: "Deliver" });
		await expectSettledVisible(option);
		await userEvent.keyboard("{ArrowDown}");
		await waitFor(async () => expect(option).toHaveAttribute("data-highlighted"));
		const outline = getComputedStyle(option);
		await expect(outline.outlineStyle).toBe("solid");
		const list = screen.getByRole("listbox");
		await expect(
			contrast(outline.outlineColor, getComputedStyle(list).backgroundColor),
		).toBeGreaterThanOrEqual(3);
	},
});

export const KeyboardHighlightDark = meta.story({
	...KeyboardHighlight.input,
	globals: { theme: "dark" },
});
