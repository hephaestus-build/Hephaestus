import { type ComponentProps, useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	OtpInput,
	OtpInputGroup,
	OtpInputSeparator,
	OtpInputSlot,
} from "@/components/ui/otp-input";
import { paintedLayers } from "@/stories/focus";
import { expectNoOverflowingElement, expectNoPageOverflow } from "@/stories/reflow";
import { expectGenuinelyDisabled, expectInvalidFieldBorder } from "@/test/controls";

function Slots({ from, to }: { from: number; to: number }) {
	return (
		<OtpInputGroup>
			{Array.from({ length: to - from }, (_, offset) => (
				<OtpInputSlot key={from + offset} index={from + offset} />
			))}
		</OtpInputGroup>
	);
}

function SixDigits(args: ComponentProps<typeof OtpInput>) {
	return (
		<OtpInput {...args}>
			<Slots from={0} to={3} />
			<OtpInputSeparator />
			<Slots from={3} to={6} />
		</OtpInput>
	);
}

/** The slots, which are only drawn and so have no role to find them by. */
const slotsOf = (canvasElement: HTMLElement) => [
	...canvasElement.querySelectorAll<HTMLElement>("[data-slot='otp-input-slot']"),
];

const shown = (canvasElement: HTMLElement) =>
	slotsOf(canvasElement).map((slot) => slot.textContent);

/**
 * One text field with a drawing of its characters over it. A screen reader finds one field with the whole code, and the field asks a phone for the code it received.
 */
const meta = preview.meta({
	component: OtpInput,
	subcomponents: { OtpInputGroup, OtpInputSlot, OtpInputSeparator },
	parameters: { layout: "padded", controls: { include: ["disabled", "readOnly", "required"] } },
	args: {
		disabled: false,
		readOnly: false,
		required: false,
		onValueChange: fn(),
		onValueCommit: fn(),
	},
	render: (args) => (
		<Field>
			<FieldLabel>Verification code</FieldLabel>
			<SixDigits {...args} />
			<FieldDescription>We sent six digits to your email.</FieldDescription>
		</Field>
	),
});

/** Typing fills the slots in order and drops a letter, and the last digit reports the whole code. */
export const Default = meta.story({
	play: async ({ args, canvas, canvasElement, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Verification code" });
		await expect(canvas.getAllByRole("textbox")).toHaveLength(1);
		await expect(input).toHaveAccessibleDescription("We sent six digits to your email.");
		await expect(input).toHaveAttribute("autocomplete", "one-time-code");
		await expect(input).toHaveAttribute("inputmode", "numeric");

		await userEvent.click(canvas.getByText("Verification code"));
		await expect(input).toHaveFocus();
		await userEvent.keyboard("4x8");
		await expect(shown(canvasElement)).toEqual(["4", "8", "", "", "", ""]);
		const active = slotsOf(canvasElement).filter((slot) => "fakeCaret" in slot.dataset);
		await expect(active).toEqual([slotsOf(canvasElement)[2]]);
		for (const slot of active) {
			await expect(paintedLayers(getComputedStyle(slot).boxShadow).length).toBeGreaterThan(0);
		}
		await expect(args.onValueCommit).not.toHaveBeenCalled();
		await userEvent.keyboard("2913");
		await expect(args.onValueCommit).toHaveBeenCalledTimes(1);
		await expect(args.onValueCommit).toHaveBeenLastCalledWith(
			"482913",
			expect.objectContaining({ reason: "input-change" }),
		);
	},
});

export const DarkMode = meta.story({
	args: { defaultValue: "4829" },
	globals: { theme: "dark" },
});

/** A pasted code loses its dash and fills every slot at once. */
export const Paste = meta.story({
	play: async ({ args, canvasElement, userEvent }) => {
		await userEvent.tab();
		await userEvent.paste("482-913");
		await expect(shown(canvasElement)).toEqual(["4", "8", "2", "9", "1", "3"]);
		await expect(args.onValueCommit).toHaveBeenLastCalledWith(
			"482913",
			expect.objectContaining({ reason: "paste" }),
		);
	},
});

/** Backspace deletes the last digit. ArrowLeft selects an earlier one, and typing replaces it. */
export const CorrectADigit = meta.story({
	args: { defaultValue: "4829" },
	play: async ({ args, canvasElement, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{End}{Backspace}");
		await expect(shown(canvasElement)).toEqual(["4", "8", "2", "", "", ""]);
		await userEvent.keyboard("{ArrowLeft}7");
		await expect(shown(canvasElement)).toEqual(["4", "8", "7", "", "", ""]);
		await expect(args.onValueChange).toHaveBeenLastCalledWith("487", expect.anything());
	},
});

/** `pattern` accepts letters too, and the keyboard of a phone follows it. */
export const RecoveryCode = meta.story({
	args: { maxLength: 8, pattern: "alphanumeric", defaultValue: "k7m2x9qd" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Field>
			<FieldLabel>Recovery code</FieldLabel>
			<OtpInput {...args}>
				<Slots from={0} to={4} />
				<OtpInputSeparator />
				<Slots from={4} to={8} />
			</OtpInput>
		</Field>
	),
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("textbox", { name: "Recovery code" })).toHaveAttribute(
			"inputmode",
			"text",
		);
		await expect(shown(canvasElement)).toEqual(["k", "7", "m", "2", "x", "9", "q", "d"]);
		await expectNoOverflowingElement(canvasElement);
		await expectNoPageOverflow();
	},
});

function CheckedCode(args: ComponentProps<typeof OtpInput>) {
	const [state, setState] = useState<"entry" | "checking" | "wrong">("entry");
	return (
		<Field invalid={state === "wrong"}>
			<FieldLabel>Verification code</FieldLabel>
			<SixDigits
				{...args}
				readOnly={args.readOnly === true || state === "checking"}
				aria-busy={state === "checking"}
				onValueChange={(code, details) => {
					args.onValueChange?.(code, details);
					setState("entry");
				}}
				onValueCommit={(code, details) => {
					args.onValueCommit?.(code, details);
					setState("checking");
				}}
			/>
			{state === "wrong" ? (
				<FieldError match>That code has expired. Request a new one.</FieldError>
			) : (
				<FieldDescription aria-live="polite">
					{state === "checking" ? "Checking the code…" : "We sent six digits to your email."}
				</FieldDescription>
			)}
			<Button
				className="self-start"
				variant="outline"
				size="sm"
				disabled={state !== "checking"}
				focusableWhenDisabled
				onClick={() => setState("wrong")}
			>
				Simulate an expired code
			</Button>
		</Field>
	);
}

/** Enter six digits, then simulate an expired code. The digits stay visible for comparison. */
export const CheckOnComplete = meta.story({
	render: (args) => <CheckedCode {...args} />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Verification code" });
		await userEvent.tab();
		await userEvent.keyboard("482913");
		await expect(canvas.getByText("Checking the code…")).toBeVisible();
		await expect(input).toHaveAttribute("aria-busy", "true");
		await expect(input).toHaveFocus();
		await userEvent.keyboard("{Backspace}");
		await expect(shown(canvasElement)).toEqual(["4", "8", "2", "9", "1", "3"]);

		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Simulate an expired code" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(input).toHaveAccessibleDescription("That code has expired. Request a new one.");
		await userEvent.tab({ shift: true });
		await userEvent.keyboard("{End}{Backspace}");
		await expect(shown(canvasElement)).toEqual(["4", "8", "2", "9", "1", ""]);
		await expect(input).not.toHaveAttribute("aria-invalid", "true");
	},
});

/** Every slot shows the error edge, and the field reports the message. */
export const Invalid = meta.story({
	args: { defaultValue: "482913" },
	render: (args) => (
		<Field invalid>
			<FieldLabel>Verification code</FieldLabel>
			<SixDigits {...args} />
			<FieldError match>That code has expired. Request a new one.</FieldError>
		</Field>
	),
	play: async ({ canvas, canvasElement }) => {
		const input = canvas.getByRole("textbox", { name: "Verification code" });
		await expect(input).toHaveAttribute("aria-invalid", "true");
		await expect(input).toHaveAccessibleDescription("That code has expired. Request a new one.");
		for (const slot of slotsOf(canvasElement)) {
			await expectInvalidFieldBorder(slot);
		}
	},
});

export const Disabled = meta.story({
	args: { disabled: true, defaultValue: "482913" },
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(canvas.getByRole("textbox", { name: "Verification code" }));
	},
});

/** On a right-to-left page the field starts on the right, and the code still reads from left to right. */
export const RightToLeft = meta.story({
	args: { defaultValue: "482913" },
	render: (args) => (
		<div dir="rtl">
			<Field className="max-w-96">
				<FieldLabel>Verification code</FieldLabel>
				<SixDigits {...args} />
			</Field>
		</div>
	),
	play: async ({ canvas, canvasElement }) => {
		const lefts = slotsOf(canvasElement).map((slot) => slot.getBoundingClientRect().left);
		for (const [index, left] of lefts.slice(1).entries()) {
			await expect(left).toBeGreaterThan(lefts[index] ?? Infinity);
		}
		const label = canvas.getByText("Verification code").getBoundingClientRect();
		const last = slotsOf(canvasElement).at(-1)?.getBoundingClientRect();
		await expect(last?.right).toBeCloseTo(label.right, 0);
	},
});
