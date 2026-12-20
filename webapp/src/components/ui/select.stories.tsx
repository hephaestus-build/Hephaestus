import type { ComponentProps } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { changeSourceInput } from "@/stories/change-source-input";
import { contrastRatio } from "@/stories/contrast";
import { expectSettledVisible } from "@/stories/overlay";

/** The first painted background behind `element`: the colour its outline is seen against. */
function groundOf(element: Element) {
	for (let node = element.parentElement; node !== null; node = node.parentElement) {
		const color = getComputedStyle(node).backgroundColor;
		if (color !== "transparent" && color !== "rgba(0, 0, 0, 0)") {
			return color;
		}
	}
	throw new Error("Nothing behind the element has a background.");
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
	onValueChange?: Extract<
		ComponentProps<typeof Select<"propose" | "deliver">>,
		{ multiple?: false }
	>["onValueChange"];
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

/** A plain text option longer than the list ends in "…" inside its row, clear of its check mark. */
export const LongOption = meta.story({
	render: () => {
		const name = "The organization's repository for the introductory programming course";
		return (
			<Select items={[{ value: "course", label: name }]} defaultValue="course">
				<SelectTrigger aria-label="Repository" className="w-56">
					<SelectValue />
				</SelectTrigger>
				<SelectContent aria-label="Repositories">
					<SelectItem value="course">{name}</SelectItem>
				</SelectContent>
			</Select>
		);
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Repository" }));
		const option = await screen.findByRole("option");
		const text = within(option).getByText(/^The organization's repository/u);
		const check = option.querySelector("[data-slot='select-item-indicator']");
		await expect(text.getBoundingClientRect().right).toBeLessThanOrEqual(
			check?.getBoundingClientRect().left ?? Number.NaN,
		);
		await expect(text.scrollWidth).toBeGreaterThan(text.clientWidth);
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
		await expect(contrastRatio(outline.outlineColor, groundOf(option))).toBeGreaterThanOrEqual(3);
	},
});

export const KeyboardHighlightDark = meta.story({
	...KeyboardHighlight.input,
	globals: { theme: "dark" },
});
