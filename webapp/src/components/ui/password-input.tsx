import {
	PasswordInput as PasswordInputPrimitive,
	PasswordInputControl as PasswordInputControlPrimitive,
	PasswordInputToggle as PasswordInputTogglePrimitive,
} from "@ui-sdk/react/password-input";
import { EyeIcon, EyeOffIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import { buttonVariants } from "@/components/ui/button";

type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * A password, token or key that a person types or pastes, with a button that shows and hides it.
 *
 * **Use it** for a secret that the person has to check before they send it, such as a pasted access token.
 * **Not for** a one-time code, and not for a secret that is already saved: the server never sends one back.
 *
 * Put `name`, `required`, `disabled`, `readOnly` and `autoComplete` on `PasswordInput`, and `placeholder` or `pattern` on `PasswordInputControl`.
 * `autoComplete` is `current-password` unless you set it. Use `off` for a token, so a password manager does not offer the person's own password.
 *
 * The field hides the text again when its form submits or resets, and when the page is hidden. It can only see a submit of a real `<form>` around it.
 * An agent reads the value as redacted, also while the text is shown.
 *
 * Do: put it in a `Field` for the label, the description and the error. Don't: change the toggle's name with its state. `aria-pressed` says whether the text is shown.
 *
 * [APG button](https://www.w3.org/WAI/ARIA/apg/patterns/button/) · [UI SDK](https://ui-sdk.dev/docs/components/password-input)
 */
function PasswordInput({
	className,
	...props
}: Styled<React.ComponentProps<typeof PasswordInputPrimitive>>) {
	return (
		<PasswordInputPrimitive
			className={cn(
				"flex h-8 w-full min-w-0 items-center rounded-lg border border-control-edge transition-colors has-[input:focus-visible]:border-ring has-[input:focus-visible]:ring-3 has-[input:focus-visible]:ring-focus-halo has-[input[aria-invalid=true]]:border-destructive has-[input[aria-invalid=true]]:ring-3 has-[input[aria-invalid=true]]:ring-destructive/20 dark:bg-input/30 dark:has-[input[aria-invalid=true]]:ring-destructive/40 data-disabled:bg-input/50 data-disabled:opacity-50 dark:data-disabled:bg-input/80",
				className,
			)}
			{...props}
		/>
	);
}

/** The text field of a `PasswordInput`. */
function PasswordInputControl({
	className,
	...props
}: Styled<React.ComponentProps<typeof PasswordInputControlPrimitive>>) {
	return (
		<PasswordInputControlPrimitive
			className={cn(
				"h-full min-w-0 flex-1 bg-transparent py-1 pr-1.5 pl-2.5 text-base outline-none placeholder:text-muted-foreground disabled:cursor-not-allowed md:text-sm",
				className,
			)}
			{...props}
		/>
	);
}

/** Shows and hides the text. Name it by what it shows, such as "Show token", and keep that name. */
function PasswordInputToggle({
	className,
	...props
}: Omit<
	Styled<React.ComponentProps<typeof PasswordInputTogglePrimitive>>,
	"children" | "aria-label"
> & {
	"aria-label": string;
}) {
	return (
		<PasswordInputTogglePrimitive
			className={cn(
				buttonVariants({ variant: "ghost", size: null }),
				"mr-1 size-6 rounded-[calc(var(--radius)-3px)] text-muted-foreground data-visible:bg-muted data-visible:text-foreground",
				className,
			)}
			// Safari's default Tab order skips a native button without it (`button.tsx`, item 10).
			tabIndex={0}
			{...props}
		>
			{({ visible }) =>
				visible ? <EyeOffIcon aria-hidden="true" /> : <EyeIcon aria-hidden="true" />
			}
		</PasswordInputTogglePrimitive>
	);
}

export { PasswordInput, PasswordInputControl, PasswordInputToggle };
