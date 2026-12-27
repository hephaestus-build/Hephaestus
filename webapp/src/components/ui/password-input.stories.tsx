import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { paintedLayers } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";

/**
 * A native password field with a toggle button (APG button) that shows and hides the text. Every
 * story sits in a `Field`, which gives the field its accessible name.
 */
const meta = preview.meta({
	component: PasswordInput,
	subcomponents: { PasswordInputControl, PasswordInputToggle },
	parameters: { layout: "padded", controls: { include: ["disabled", "readOnly", "required"] } },
	args: {
		disabled: false,
		readOnly: false,
		required: false,
		autoComplete: "off",
		defaultValue: "glpat-abc123",
		onValueChange: fn(),
		onVisibleChange: fn(),
	},
	render: (args) => (
		<Field className="max-w-80">
			<FieldLabel>Access token</FieldLabel>
			<PasswordInput {...args}>
				<PasswordInputControl placeholder="glpat-..." />
				<PasswordInputToggle aria-label="Show token" />
			</PasswordInput>
			<FieldDescription>Use a group access token.</FieldDescription>
		</Field>
	),
});

/** The text rests hidden. Space on the toggle shows it, and the toggle keeps its name and its focus. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByLabelText("Access token");
		const toggle = canvas.getByRole("button", { name: "Show token" });
		await expect(field).toHaveAttribute("data-agent-secret");
		await expect(field).toHaveAttribute("type", "password");
		await expect(field).toHaveAccessibleDescription("Use a group access token.");
		await expect(toggle).toHaveAttribute("aria-pressed", "false");

		await userEvent.tab();
		await expect(field).toHaveFocus();
		const box = field.closest('[data-slot="password-input"]') ?? field;
		await expect(paintedLayers(getComputedStyle(box).boxShadow).length).toBeGreaterThan(0);

		await userEvent.tab();
		await expect(toggle).toHaveFocus();
		await userEvent.keyboard("[Space]");
		await expect(field).toHaveAttribute("data-agent-secret");
		await expect(field).toHaveAttribute("type", "text");
		await expect(toggle).toHaveAttribute("aria-pressed", "true");
		await expect(toggle).toHaveFocus();
		await expect(canvas.getByRole("button", { name: "Show token" })).toBe(toggle);
		await expect(args.onVisibleChange).toHaveBeenCalledOnce();
		await expect(args.onVisibleChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "toggle-press" }),
		);
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

/** No text yet: the placeholder shows the shape of the token. */
export const Empty = meta.story({ args: { defaultValue: "" } });

/** Shown, the toggle wears the pressed look and the crossed-out eye. */
export const Shown = meta.story({
	args: { defaultVisible: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Access token" })).toHaveValue("glpat-abc123");
		const toggle = canvas.getByRole("button", { name: "Show token" });
		await expect(getComputedStyle(toggle).backgroundColor).toBe(themeColor(toggle, "muted"));
	},
});

export const ShownDark = meta.story({
	...Shown.input,
	globals: { theme: "dark" },
});

const submit = fn();

/** In a form: an empty submit names the problem and focuses the field. A submit hides a shown text. */
export const InAForm = meta.story({
	args: { defaultValue: "", required: true, name: "token" },
	render: (args) => (
		<form
			className="flex max-w-80 flex-col gap-4"
			onSubmit={(event) => {
				event.preventDefault();
				submit(new FormData(event.currentTarget).get("token"));
			}}
		>
			<Field>
				<FieldLabel>Access token</FieldLabel>
				<PasswordInput {...args}>
					<PasswordInputControl />
					<PasswordInputToggle aria-label="Show token" />
				</PasswordInput>
				<FieldError>Enter an access token</FieldError>
			</Field>
			<Button type="submit">Connect</Button>
		</form>
	),
	play: async ({ canvas, userEvent }) => {
		submit.mockClear();
		const field = canvas.getByLabelText("Access token");
		await userEvent.click(canvas.getByRole("button", { name: "Connect" }));
		await expect(field).toHaveFocus();
		await expect(field).toHaveAccessibleDescription("Enter an access token");
		await expect(submit).not.toHaveBeenCalled();

		await userEvent.keyboard("glpat-abc123");
		await userEvent.click(canvas.getByRole("button", { name: "Show token" }));
		await expect(field).toHaveAttribute("type", "text");
		await userEvent.keyboard("{Enter}");
		await expect(submit).toHaveBeenCalledOnce();
		await expect(submit).toHaveBeenCalledWith("glpat-abc123");
		await expect(field).toHaveAttribute("type", "password");
	},
});

/** An invalid field is marked, and its error is part of its description. */
export const Invalid = meta.story({
	render: (args) => (
		<Field className="max-w-80" invalid>
			<FieldLabel>Access token</FieldLabel>
			<PasswordInput {...args}>
				<PasswordInputControl />
				<PasswordInputToggle aria-label="Show token" />
			</PasswordInput>
			<FieldError match>GitLab refused this token.</FieldError>
		</Field>
	),
	play: async ({ canvas }) => {
		const field = canvas.getByLabelText("Access token");
		await expect(field).toHaveAttribute("aria-invalid", "true");
		await expect(field).toHaveAccessibleDescription("GitLab refused this token.");
		const box = field.closest('[data-slot="password-input"]') ?? field;
		await expect(getComputedStyle(box).borderTopColor).toBe(
			themeColor(box, "destructive", "border-top-color"),
		);
	},
});

/** Disabled, neither the field nor the toggle takes focus. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByLabelText("Access token")).toBeDisabled();
		const toggle = canvas.getByRole("button", { name: "Show token" });
		await expect(toggle).toBeDisabled();
		await userEvent.tab();
		await expect(canvas.getByLabelText("Access token")).not.toHaveFocus();
		await expect(toggle).not.toHaveFocus();
	},
});

/** Read-only, the text cannot change, but a person can still show it. */
export const ReadOnly = meta.story({
	args: { readOnly: true },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByLabelText("Access token");
		await userEvent.type(field, "x");
		await expect(field).toHaveValue("glpat-abc123");
		await userEvent.click(canvas.getByRole("button", { name: "Show token" }));
		await expect(field).toHaveAttribute("type", "text");
	},
});

/** At 320 px a long token scrolls inside the field, and the toggle stays in reach. */
export const Reflow = meta.story({
	args: { defaultValue: `glpat-${"abc123".repeat(20)}`, defaultVisible: true },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Show token" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
