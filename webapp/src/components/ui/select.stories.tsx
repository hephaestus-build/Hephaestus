import type { ComponentProps } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Select,
	SelectContent,
	SelectGroup,
	SelectLabel,
	SelectSeparator,
	SelectItem,
	SelectItems,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { changeSourceInput } from "@/stories/change-source-input";
import { contrastRatio } from "@/stories/contrast";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { expectClosedSelectShows } from "@/test/controls";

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

const REPOSITORY = {
	value: "course",
	label: "The organization’s repository for the introductory programming course",
};

function selectExample(
	args: ComponentProps<typeof Select>,
	label: string,
	trigger?: Pick<ComponentProps<typeof SelectTrigger>, "pending" | "className">,
) {
	return (
		<Select {...(args.multiple === true ? args : { defaultValue: args.items[0]?.value, ...args })}>
			<SelectTrigger aria-label={label} {...trigger}>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label={label} />
		</Select>
	);
}

const meta = preview.meta({
	component: Select,
	subcomponents: {
		SelectTrigger,
		SelectValue,
		SelectContent,
		SelectGroup,
		SelectLabel,
		SelectItem,
		SelectItems,
		SelectSeparator,
	},
	parameters: {
		layout: "padded",
		controls: { include: ["presentation", "loop", "virtualFocus", "disabled", "readOnly"] },
	},
	args: {
		items: ITEMS,
		multiple: false,
		presentation: "popover",
		loop: true,
		virtualFocus: false,
		disabled: false,
		readOnly: false,
		onValueChange: fn(),
	},
	argTypes: { presentation: { control: "inline-radio", options: ["popover", "sheet", "auto"] } },
	render: (args) => selectExample(args, "Feedback mode"),
});

/** The trigger shows the label before the list has ever opened. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expectClosedSelectShows(canvas, "Feedback mode", "Propose");
	},
});

/** Disabled options stay visible. Arrow keys move to the next available choice. */
export const UnavailableOption = meta.story({
	args: { items: [ITEMS[0], { value: "hold", label: "Hold", disabled: true }, ITEMS[1]] },
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("combobox", { name: "Feedback mode" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		await expect(await screen.findByRole("option", { name: "Hold" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith("deliver", expect.anything());
	},
});

/** A pending choice still lets the person pick a different value. */
export const Pending = meta.story({
	render: (args) => selectExample(args, "Feedback mode", { pending: true }),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Feedback mode" });
		await expect(trigger).toHaveAttribute("aria-busy", "true");
		await waitFor(async () => expect(trigger.querySelector(SPINNER)).toBeVisible(), {
			timeout: 3000,
		});
		await userEvent.click(trigger);
		await expectSettledVisible(await screen.findByRole("option", { name: "Deliver" }));
	},
});

/** A plain text option longer than the list ends in "…" inside its row, clear of its check mark. */
export const LongOption = meta.story({
	args: { items: [REPOSITORY] },
	render: (args) => selectExample(args, "Repository", { className: "w-56" }),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Repository" }));
		const option = await screen.findByRole("option");
		const text = within(option).getByText(REPOSITORY.label);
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

/** A long selection leaves the chevron in view even without a width on the trigger. */
export const LongSelection = meta.story({
	args: { items: [REPOSITORY] },
	render: (args) => selectExample(args, "Repository"),
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox");
		await expectNoPageOverflow();
		await expect(trigger.scrollWidth).toBeLessThanOrEqual(trigger.clientWidth);
	},
});
