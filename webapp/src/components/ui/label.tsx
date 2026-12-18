"use client";

import { Label as LabelPrimitive } from "@ui-sdk/react/label";

import { cn } from "cn";

type LabelProps = Omit<React.ComponentProps<typeof LabelPrimitive>, "className"> & {
	className?: string;
};

/**
 * **Use it** to give a single form control a visible name.
 * **Not for** a set of separate controls, such as several checkboxes. Use a fieldset and legend, or FieldLabel within Field.
 *
 * Do: connect the label with htmlFor and a unique control id, or wrap the control.
 * Don't: replace the label with placeholder text that disappears as someone types.
 *
 * The label names any control, such as a radio group or a slider, and a press on it moves focus into the control.
 * The control owns disabled and invalid states. A label needs text even when the field is empty.
 *
 * [WAI form labels](https://www.w3.org/WAI/tutorials/forms/labels/) · [UI SDK](https://ui-sdk.dev/docs/components/label)
 */
function Label({ className, ...props }: LabelProps) {
	return (
		<LabelPrimitive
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
