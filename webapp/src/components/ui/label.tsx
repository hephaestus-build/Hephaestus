"use client";

import type * as React from "react";

import { cn } from "cn";

/**
 * **Use it** to give a single form control a visible name.
 * **Not for** a group of controls. Use a fieldset and legend, or FieldLabel within Field.
 *
 * Do: connect the label with htmlFor and a unique control id, or wrap the control.
 * Don't: replace the label with placeholder text that disappears as someone types.
 *
 * The control owns disabled and invalid states. A label needs text even when the field is empty.
 *
 * [WAI form labels](https://www.w3.org/WAI/tutorials/forms/labels/)
 */
function Label({ className, ...props }: React.ComponentProps<"label">) {
	return (
		// oxlint-disable-next-line jsx-a11y/label-has-associated-control -- The primitive; `settings.jsx-a11y.components` maps `Label` back to `label`, so its call sites are the ones this rule checks.
		<label
			data-slot="label"
			// `peer-aria-disabled:` as well as `peer-disabled:`: a control that stays focusable while it is
			// disabled carries only `aria-disabled`, which `:disabled` cannot match, so a label beside one
			// needs the ARIA hook to dim with it.
			className={cn(
				"flex items-center gap-2 text-sm leading-none font-medium select-none group-data-[disabled=true]:pointer-events-none group-data-[disabled=true]:opacity-50 peer-disabled:cursor-not-allowed peer-disabled:opacity-50 peer-aria-disabled:cursor-not-allowed peer-aria-disabled:opacity-50",
				className,
			)}
			{...props}
		/>
	);
}

export { Label };
