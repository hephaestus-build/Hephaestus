import { SaveIcon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { changeSourceInput } from "@/stories/change-source-input";
import { expectFocusRing } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";

const meta = preview.meta({
	component: Button,
	parameters: {
		layout: "padded",
	},
	args: {
		children: "Save",
		variant: "default",
		size: "default",
		shape: "default",
		disabled: false,
		focusableWhenDisabled: false,
		pending: false,
		onClick: fn(),
	},
	argTypes: {
		children: { control: "text" },
		variant: {
			control: "select",
			options: [
				"default",
				"secondary",
				"outline",
				"ghost",
				"quiet",
				"link",
				"action",
				"destructive",
				"destructive-outline",
				"warning-outline",
			],
		},
		size: { control: "inline-radio", options: ["xs", "sm", "default", "lg", "inline"] },
		shape: { control: "inline-radio", options: ["default", "pill"] },
		focusableWhenDisabled: { if: { arg: "disabled" } },
	},
});

/** The spinner is decoration, hidden from assistive technology, so no query by role finds it. */
const SPINNER = '[data-slot="spinner"]';

/** A keyboard press passes its source through to the action. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const { user, keyboardSource } = changeSourceInput(userEvent);
		canvas.getByRole("button", { name: "Save" }).focus();
		await user.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledWith(
			expect.anything(),
			expect.objectContaining({ source: keyboardSource }),
		);
	},
});

/** A long action wraps and keeps its whole label inside the focus ring. */
export const LongLabel = meta.story({
	args: { children: "Request another review of the engineering workspace settings" },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button");
		await expectNoPageOverflow();
		await expect(button.scrollHeight).toBeLessThanOrEqual(button.clientHeight);
		await expect(button.scrollWidth).toBeLessThanOrEqual(button.clientWidth);
	},
});

export const Destructive = meta.story({
	args: { variant: "destructive", children: "Delete workspace" },
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Delete workspace" });
		// The variant is in the DOM, so the confirm sweep finds each destructive button.
		await expect(button).toHaveAttribute("data-variant", "destructive");
		await expect(getComputedStyle(button).color).toBe(
			themeColor(button, "destructive-foreground", "color"),
		);
		await expect(getComputedStyle(button).backgroundColor).toBe(
			themeColor(button, "destructive-fill"),
		);
		await userEvent.tab();
		await expectFocusRing(button);
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledOnce();
	},
});

export const DestructiveDark = meta.story({
	...Destructive.input,
	globals: { theme: "dark" },
});

/** Enter activates on keydown. Space and a pointer hold the fill until release. */
export const ActionStates = meta.story({
	args: { variant: "action", children: "Track this work" },
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Track this work" });
		const primary = themeColor(button, "primary");
		const rest = themeColor(button, "button-outline");
		await userEvent.tab();
		await expectFocusRing(button);
		await expect(button).not.toHaveAttribute("aria-pressed");
		await expect(getComputedStyle(button).backgroundColor).toBe(rest);
		const { user, keyboardSource } = changeSourceInput(userEvent);
		await user.keyboard("{Enter>}");
		await expect(args.onClick).toHaveBeenCalledOnce();
		await user.keyboard("{/Enter}");
		await user.keyboard("[Space>]");
		await expect(args.onClick).toHaveBeenCalledOnce();
		// Synthetic keyboard events in the Storybook canvas never set the browser's :active state.
		if (keyboardSource === "keyboard") {
			await waitFor(async () => expect(getComputedStyle(button).backgroundColor).toBe(primary));
		}
		await user.keyboard("[/Space]");
		await expect(args.onClick).toHaveBeenCalledTimes(2);
		await expect(button).toHaveFocus();
		await waitFor(async () => expect(getComputedStyle(button).backgroundColor).toBe(rest));
		await user.click(button);
		await expect(args.onClick).toHaveBeenCalledTimes(3);
		await expect(button.matches(":active")).toBe(false);
	},
});

export const ActionStatesDark = meta.story({
	...ActionStates.input,
	globals: { theme: "dark" },
});

/** Keep an unavailable action in the tab order when focus reveals why it is unavailable. */
export const FocusableWhenDisabled = meta.story({
	args: { disabled: true, focusableWhenDisabled: true },
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Save" });
		await userEvent.tab();
		await expect(button).toHaveFocus();
		await expect(getComputedStyle(button).opacity).toBe("0.5");
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).not.toHaveBeenCalled();
	},
});

/** An action that has taken longer than a second: the spinner stands in for the leading icon. */
export const Pending = meta.story({
	argTypes: { children: { control: false } },
	args: {
		pending: true,
		children: (
			<>
				<SaveIcon aria-hidden />
				Saving…
			</>
		),
	},
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "Saving…" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		await waitFor(async () => expect(button.querySelector(SPINNER)).toBeVisible(), {
			timeout: 3000,
		});
		await expect(button.querySelector("svg.lucide-save")).not.toBeVisible();
	},
});

function SaveOnPress({ onClick, children, ...props }: ComponentProps<typeof Button>) {
	const [saving, setSaving] = useState(false);
	return (
		<Button
			{...props}
			pending={saving}
			onClick={(event, details) => {
				onClick?.(event, details);
				setSaving(true);
			}}
		>
			<SaveIcon aria-hidden />
			{saving ? "Saving…" : typeof children === "string" && children}
		</Button>
	);
}

/**
 * The press that starts the action. At once, the label says "Saving…", a second press does nothing
 * and the focus stays on the button. The spinner follows only after the delay.
 */
export const PendingAfterPress = meta.story({
	parameters: { controls: { include: ["children", "variant", "size", "shape", "disabled"] } },
	render: (args) => <SaveOnPress {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		const button = canvas.getByRole("button", { name: "Saving…" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		// Not the native attribute, which would drop the focus of the reader who pressed it.
		await expect(button).not.toHaveAttribute("disabled");
		await expect(button).toHaveAttribute("aria-busy", "true");
		await expect(getComputedStyle(button).opacity).toBe("1");
		await expect(button).toHaveFocus();
		await expect(button.querySelector(SPINNER)).toBeNull();
		await expect(button.querySelector("svg.lucide-save")).toBeVisible();

		await userEvent.click(button);
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledOnce();

		await waitFor(async () => expect(button.querySelector(SPINNER)).toBeVisible(), {
			timeout: 3000,
		});
	},
});
