import {
	OTPInputGroup as OtpInputGroupPrimitive,
	OTPInput as OtpInputPrimitive,
	OTPInputSeparator as OtpInputSeparatorPrimitive,
	OTPInputSlot as OtpInputSlotPrimitive,
} from "@ui-sdk/react/otp-input";
import type { ComponentProps } from "react";

import { partClass } from "@/components/ui/part-class";

/**
 * A short one-time code. The boxes only draw it: one text field holds the whole code, so paste, undo and the code that a phone offers work.
 *
 * **Use it** for a code of 4 to 8 characters that someone copies from a message or an authenticator app.
 * **Not for** a password or an access token: use `PasswordInput`. Not for a number that means a quantity: use `NumberInput`.
 *
 * Set `maxLength` to the length of the code and render one `OtpInputSlot` for each index. Split six or more characters into two groups.
 * `pattern` accepts digits, letters or both, and drops everything else, such as the dash in a pasted `123-456`.
 *
 * `onValueCommit` runs when the last slot fills, so the form can check the code without another press.
 * While it checks, pass `readOnly` and `aria-busy`, not `disabled`: focus then stays in the field for a second try.
 *
 * Do: say where the code was sent and offer a new one. Don't: clear a wrong code. Leave it, so the person can compare it.
 *
 * [Accessible authentication](https://www.w3.org/WAI/WCAG22/Understanding/accessible-authentication-minimum.html) · [UI SDK](https://ui-sdk.dev/docs/react/components/otp-input)
 */
function OtpInput({ className, ...props }: ComponentProps<typeof OtpInputPrimitive>) {
	return (
		<OtpInputPrimitive
			// The code reads in the order it was sent on a right-to-left page too.
			dir="ltr"
			className={partClass(
				"group/otp-input flex w-fit max-w-full items-center gap-2 data-disabled:cursor-not-allowed data-disabled:opacity-50 rtl:justify-end [&_input]:forced-color-adjust-none",
				className,
			)}
			{...props}
		/>
	);
}

/** Joins the slots of one part of the code. */
function OtpInputGroup({ className, ...props }: ComponentProps<typeof OtpInputGroupPrimitive>) {
	return (
		<OtpInputGroupPrimitive
			className={partClass("flex min-w-0 rounded-lg dark:bg-input/30", className)}
			{...props}
		/>
	);
}

/** Shows the character at its zero-based `index`. The slot that takes the next character has the focus ring. */
function OtpInputSlot({ className, ...props }: ComponentProps<typeof OtpInputSlotPrimitive>) {
	return (
		<OtpInputSlotPrimitive
			className={partClass(
				"relative flex h-10 w-9 min-w-0 items-center justify-center field-surface rounded-none text-base font-medium tabular-nums transition-colors not-first:-ms-px first:rounded-s-lg last:rounded-e-lg data-active:z-10 data-active:border-ring data-active:ring-2 data-active:ring-focus-halo forced-colors:data-active:outline-2 data-active:data-[filled]:bg-muted data-[fake-caret]:after:h-5 data-[fake-caret]:after:w-px data-[fake-caret]:after:bg-foreground group-has-[[aria-invalid=true]]/otp-input:border-destructive",
				className,
			)}
			{...props}
		/>
	);
}

/** A short dash between two groups. Pass children to draw something else. */
function OtpInputSeparator({
	className,
	children,
	...props
}: ComponentProps<typeof OtpInputSeparatorPrimitive>) {
	return (
		<OtpInputSeparatorPrimitive
			className={partClass("flex shrink-0 items-center", className)}
			{...props}
		>
			{children ?? <span className="h-px w-2 bg-control-edge" />}
		</OtpInputSeparatorPrimitive>
	);
}

export { OtpInput, OtpInputGroup, OtpInputSeparator, OtpInputSlot };
