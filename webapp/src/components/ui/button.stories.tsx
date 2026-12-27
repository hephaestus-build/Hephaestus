import { SaveIcon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { changeSourceInput } from "@/stories/change-source-input";
import { expectFocusRing } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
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
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

/**
 * Hover tints the button and focus draws the ring, so a pointer over one button does not look like the
 * focus on it. Only a press or a chosen state fills it.
 */
export const ActionStates = meta.story({
	args: { variant: "action", children: "Track this work" },
	render: (args) => (
		<div className="flex flex-wrap gap-3">
			<Button {...args} />
			<Button {...args} data-pressed="">
				Tracked work
			</Button>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Track this work" });
		const chosen = canvas.getByRole("button", { name: "Tracked work" });
		await expect(getComputedStyle(chosen).backgroundColor).toBe(themeColor(chosen, "primary"));
		await userEvent.tab();
		await expectFocusRing(button);
		await expect(getComputedStyle(button).backgroundColor).toBe(
			themeColor(button, "button-outline"),
		);
	},
});

export const ActionStatesDark = meta.story({
	...ActionStates.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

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
			onClick={(event, details) => {
				onClick?.(event, details);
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
		await expect(button).toHaveAttribute("aria-busy", "true");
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
