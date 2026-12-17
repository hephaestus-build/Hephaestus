import { Checkbox as CheckboxPrimitive, CheckboxIndicator } from "@ui-sdk/react/checkbox";
import { CheckIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { cn } from "cn";

/*
 * Checked or not: no caller shows a mixed state, so `"indeterminate"` stays out of the props.
 */
/**
 * **Use it** for one independent choice or several choices that can apply together.
 * **Not for** mutually exclusive options. Use RadioGroup for those.
 *
 * Do: name the choice with a visible label that also toggles the box.
 * Don't: use a mixed state. This control accepts only checked and unchecked.
 *
 * A form supplies any error message. A read-only box stays focusable, while a disabled box leaves the tab order.
 *
 * [APG checkbox](https://www.w3.org/WAI/ARIA/apg/patterns/checkbox/) · [UI SDK](https://ui-sdk.dev/docs/components/checkbox)
 */
function Checkbox({
	className,
	onCheckedChange,
	...props
}: Omit<
	ComponentProps<typeof CheckboxPrimitive>,
	"className" | "checked" | "defaultChecked" | "onCheckedChange"
> & {
	className?: string;
	checked?: boolean;
	defaultChecked?: boolean;
	/** `details` is UI SDK's: its `source` says how the change came, and `cancel()` refuses it. */
	onCheckedChange?: (
		checked: boolean,
		details: Parameters<
			NonNullable<ComponentProps<typeof CheckboxPrimitive>["onCheckedChange"]>
		>[1],
	) => void;
}) {
	return (
		<CheckboxPrimitive
			onCheckedChange={
				onCheckedChange && ((checked, details) => onCheckedChange(checked === true, details))
			}
			// `data-disabled:`, not `disabled:`: a group or a disabled `<fieldset>` disables the box too,
			// and only `data-disabled` follows all three.
			// In a choice card the card takes the focus ring, so a valid box drops its own. Not upstream's
			// `group-has-[:focus-visible]/field-label:*`: it loses to `focus-visible:*` on specificity, and
			// it also matches a `FieldLabel` that is no card and draws no ring.
			className={cn(
				"peer relative flex size-4 shrink-0 items-center justify-center rounded-xs border border-control-edge transition-colors outline-none group-has-disabled/field:opacity-50 after:absolute after:-inset-x-3 after:-inset-y-2 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo group-has-[>[data-slot=field]]/field-label:focus-visible:not-aria-invalid:ring-0 group-has-[>[data-slot=field]]/field-label:focus-visible:not-aria-invalid:not-data-checked:border-control-edge aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 aria-invalid:aria-checked:border-primary dark:bg-input/30 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40 data-checked:border-primary data-checked:bg-primary data-checked:text-primary-foreground group-has-[>[data-slot=field]]/field-label:focus-visible:not-aria-invalid:data-checked:border-primary dark:data-checked:bg-primary data-disabled:cursor-not-allowed data-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			<CheckboxIndicator className="grid place-content-center text-current transition-none [&>svg]:size-3.5">
				<CheckIcon />
			</CheckboxIndicator>
		</CheckboxPrimitive>
	);
}

export { Checkbox };
