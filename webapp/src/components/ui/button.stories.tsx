import { SaveIcon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { expectFocusRing } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

/** `pending` and its timing are described on `Button`; `webapp/DESIGN.md` § Loading and errors owns the rule. */
const meta = preview.meta({
	component: Button,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { children: "Save", onClick: fn() },
});

/** The spinner is decoration, hidden from assistive technology, so no query by role finds it. */
const SPINNER = '[data-slot="spinner"]';

/** One button, driven by the controls panel. */
export const Default = meta.story();

export const Destructive = meta.story({
	args: { variant: "destructive", children: "Delete workspace" },
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Delete workspace" });
		// The variant is in the DOM, so the confirm sweep finds each destructive button.
		await expect(button).toHaveAttribute("data-variant", "destructive");
		await expect(getComputedStyle(button).color).toBe(
			themeColor(button, "destructive-foreground", "color"),
		);
		await expect(getComputedStyle(button).backgroundColor).toBe(themeColor(button, "destructive"));
		await userEvent.tab();
		await expectFocusRing(button);
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledOnce();
	},
});

export const DestructiveDark = meta.story({ ...Destructive.input, globals: { theme: "dark" } });

function HelpfulButton({ onClick, ...props }: ComponentProps<typeof Button>) {
	const [pressed, setPressed] = useState(false);
	return (
		<Button
			{...props}
			aria-pressed={pressed}
			onClick={(event) => {
				onClick?.(event);
				setPressed((wasPressed) => !wasPressed);
			}}
		/>
	);
}

export const Pressed = meta.story({
	args: { variant: "outline", pressedTone: "success", children: "Helpful" },
	render: (args) => <HelpfulButton {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Helpful", pressed: false });
		await expect(button).not.toHaveAttribute("data-pressed");
		await expect(getComputedStyle(button).backgroundColor).toBe(
			themeColor(button, "button-outline"),
		);
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(args.onClick).toHaveBeenCalledOnce();
		await expect(button).toHaveAttribute("data-pressed");
		await expect(button).toHaveAttribute("aria-pressed", "true");
		await expect(getComputedStyle(button).backgroundColor).toBe(
			themeColor(button, "success-pressed"),
		);
		await expect(getComputedStyle(button).color).toBe(themeColor(button, "success", "color"));
		await expectFocusRing(button);
	},
});

export const PressedDark = meta.story({ ...Pressed.input, globals: { theme: "dark" } });

/** An action that has taken longer than a second: the spinner stands in for the leading icon. */
export const Pending = meta.story({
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

function SaveOnPress({ onClick }: Pick<ComponentProps<typeof Button>, "onClick">) {
	const [saving, setSaving] = useState(false);
	return (
		<Button
			pending={saving}
			onClick={(event) => {
				onClick?.(event);
				setSaving(true);
			}}
		>
			<SaveIcon aria-hidden />
			{saving ? "Saving…" : "Save"}
		</Button>
	);
}

/**
 * The press that starts the action. At once, the label says "Saving…", a second press does nothing
 * and the focus stays on the button. The spinner follows only after the delay.
 */
export const PendingAfterPress = meta.story({
	render: ({ onClick }) => <SaveOnPress onClick={onClick} />,
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		const button = canvas.getByRole("button", { name: "Saving…" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		// Not the native attribute, which would drop the focus of the reader who pressed it.
		await expect(button).not.toHaveAttribute("disabled");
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
