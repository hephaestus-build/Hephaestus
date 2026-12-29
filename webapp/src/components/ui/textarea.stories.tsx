import { useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { pageBridge } from "@/lib/page-tools/bridge";
import { toolsOnPage } from "@/lib/page-tools/tools-on-page";
import { expectFocusRing } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";
import { expectInvalidFieldBorder } from "@/test/controls";

/**
 * A native `<textarea>` from UI SDK's `Textarea`. It reads its label, description and error from the
 * `Field` it is in, and grows with its text. It has no ARIA pattern: its contract is the label, the
 * state attributes and the focus ring.
 */
const meta = preview.meta({
	component: Textarea,
	parameters: {
		layout: "padded",
		controls: { include: ["placeholder", "autoResize", "disabled", "readOnly"] },
	},
	args: {
		placeholder: "Explain how this change helps your team.",
		autoResize: true,
		disabled: false,
		readOnly: false,
		onValueChange: fn(),
	},
	render: (args) => (
		<Field className="max-w-lg">
			<FieldLabel>Why it matters</FieldLabel>
			<Textarea {...args} />
		</Field>
	),
});

/** Press Enter to add a line. Turn off `autoResize` to keep the field at its initial height. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Why it matters" });
		await expect(field.tagName).toBe("TEXTAREA");
		await expect(field).toHaveAttribute("data-slot", "textarea");
		await expect(getComputedStyle(field).borderBottomColor).toBe(
			themeColor(field, "control-edge", "border-top-color"),
		);
		await userEvent.tab();
		await expectFocusRing(field);
		await userEvent.keyboard("Ab{Enter}c");
		await expect(field).toHaveValue("Ab\nc");
		await expect(field).toHaveAttribute("data-filled");
		await expect(args.onValueChange).toHaveBeenCalled();
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** `bare` keeps body-size type and draws no edge or ring: its frame draws them. */
export const Bare = meta.story({
	args: { variant: "bare" },
	render: (args) => (
		<Field className="max-w-lg">
			<FieldLabel>Why it matters</FieldLabel>
			<div className="rounded-xl border border-control-edge p-3 focus-within:border-ring focus-within:ring-3 focus-within:ring-focus-halo">
				<Textarea {...args} />
			</div>
		</Field>
	),
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Why it matters" });
		await expect(field).toHaveAttribute("data-variant", "bare");
		await expect(getComputedStyle(field).borderTopWidth).toBe("0px");
		await userEvent.tab();
		await expect(field).toHaveFocus();
		await expect(getComputedStyle(field).outlineStyle).not.toBe("solid");
	},
});

export const InField = meta.story({
	args: { placeholder: "Name the evidence a reviewer should check." },
	render: (args) => (
		<Field>
			<FieldLabel>What to look for</FieldLabel>
			<Textarea {...args} />
			<FieldDescription>Describe the standard in the words a developer would use.</FieldDescription>
		</Field>
	),
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "What to look for" });
		await expect(field).toHaveAccessibleDescription(
			"Describe the standard in the words a developer would use.",
		);
		await userEvent.click(canvas.getByText("What to look for"));
		await expect(field).toHaveFocus();
	},
});

/** The field's error names the textarea's problem, and the textarea reads `aria-invalid`. */
export const WithError = meta.story({
	args: { defaultValue: "Great." },
	render: (args) => (
		<Field invalid>
			<FieldLabel>Review</FieldLabel>
			<Textarea {...args} />
			<FieldError match>Write at least 20 characters.</FieldError>
		</Field>
	),
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Review" });
		await expect(field).toHaveAttribute("aria-invalid", "true");
		await expect(field).toHaveAccessibleDescription("Write at least 20 characters.");
		await expectInvalidFieldBorder(field);
	},
});

export const Disabled = meta.story({
	args: { disabled: true, defaultValue: "Replies are closed for this thread." },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Why it matters" });
		await expect(field).toBeDisabled();
		await userEvent.tab();
		await expect(field).not.toHaveFocus();
		await expect(field).toHaveAttribute("data-disabled");
	},
});

/** Read-only while its text cannot change, as a goal is while it saves: it keeps its tab stop. */
export const ReadOnly = meta.story({
	args: { readOnly: true, defaultValue: "Name each decision in the merge request." },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Why it matters" });
		await expect(field).toHaveAttribute("readonly");
		await expect(field).toHaveAttribute("data-readonly");
		await userEvent.tab();
		await expect(field).toHaveFocus();
		await userEvent.keyboard("x");
		await expect(field).toHaveValue("Name each decision in the merge request.");
	},
});

/** The textarea grows with each line and shrinks back when the text goes. */
export const GrowsWithItsText = meta.story({
	args: { rows: 1 },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Why it matters" });
		const empty = field.getBoundingClientRect().height;
		await userEvent.click(field);
		await userEvent.keyboard("one{Enter}two{Enter}three{Enter}four{Enter}five{Enter}six");
		await waitFor(async () => {
			await expect(field.getBoundingClientRect().height).toBeGreaterThan(empty);
		});
		await userEvent.clear(field);
		await waitFor(async () => {
			await expect(field.getBoundingClientRect().height).toBe(empty);
		});
	},
});

function Controlled(args: React.ComponentProps<typeof Textarea>) {
	const [value, setValue] = useState("");
	return (
		<Field>
			<FieldLabel>Going well</FieldLabel>
			<Textarea {...args} value={value} onChange={(event) => setValue(event.target.value)} />
			<FieldDescription>{value.length} characters</FieldDescription>
		</Field>
	);
}

/** A caller keeps its native `value` and `onChange`. */
export const ControlledByNativeProps = meta.story({
	args: { placeholder: "What helped you this week?" },
	render: (args) => <Controlled {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Going well" }), "Clear");
		await expect(canvas.getByRole("textbox", { name: "Going well" })).toHaveValue("Clear");
		await expect(canvas.getByText("5 characters")).toBeVisible();
	},
});

/** The page tools find the textarea by its kind, with its label, and fill it. */
export const FoundByPageTools = meta.story({
	args: { defaultValue: "Small changes get reviewed sooner." },
	play: async ({ canvas }) => {
		const { agent } = await pageBridge();
		await expect(await toolsOnPage(agent).query({ kind: "textarea" })).toMatchObject([
			{ component: "textarea", label: "Why it matters" },
		]);
		const filled = await agent.act({
			steps: [{ ref: "Why it matters", action: "setValue", args: ["Reviewers keep the context."] }],
		});
		await expect(filled).toMatchObject({ ok: true });
		await waitFor(async () => {
			await expect(canvas.getByRole("textbox", { name: "Why it matters" })).toHaveValue(
				"Reviewers keep the context.",
			);
		});
	},
});
