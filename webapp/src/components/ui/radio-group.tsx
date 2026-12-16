import {
	Radio as RadioPrimitive,
	RadioGroup as RadioGroupPrimitive,
	RadioIndicator,
} from "@ui-sdk/react/radio";
import { CircleIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { cn } from "cn";

/* A press always checks a radio, so `onValueChange` never receives the `null` of "none checked". */
/**
 * **Use it** for a short list of choices when only one can apply.
 * **Not for** independent choices. Use Checkbox for those, or Select for a long list.
 *
 * Do: name the group and give each RadioGroupItem a visible label.
 * Don't: use a radio button as a toggle. A press selects it and cannot clear it.
 *
 * A group can start without a selection. The form supplies validation messages and decides what to show when no options exist.
 *
 * [APG radio group](https://www.w3.org/WAI/ARIA/apg/patterns/radio/) · [UI SDK](https://ui-sdk.dev/docs/components/radio)
 */
function RadioGroup<Value extends string>({
	className,
	onValueChange,
	...props
}: Omit<ComponentProps<typeof RadioGroupPrimitive<Value>>, "className" | "onValueChange"> & {
	className?: string;
	onValueChange?: (
		value: Value,
		details: Parameters<
			NonNullable<ComponentProps<typeof RadioGroupPrimitive<Value>>["onValueChange"]>
		>[1],
	) => void;
}) {
	return (
		<RadioGroupPrimitive<Value>
			className={cn("grid w-full gap-2", className)}
			onValueChange={(value, details) => {
				if (value !== null) {
					onValueChange?.(value, details);
				}
			}}
			{...props}
		/>
	);
}

/** Selects one value and clears the previous choice. */
function RadioGroupItem({
	className,
	...props
}: Omit<ComponentProps<typeof RadioPrimitive>, "className"> & { className?: string }) {
	return (
		<RadioPrimitive
			// `data-disabled:`, not `disabled:`: the group or a disabled `<fieldset>` disables the radio
			// too, and only `data-disabled` follows all three.
			// In a choice card the card takes the focus ring, so a valid radio drops its own and returns to
			// its rest border. The resets are spelled as in `checkbox.tsx`, for the reason there. The rest
			// border is `border-control-edge` whether the radio is checked or not, so one class replaces
			// upstream's checked and unchecked pair.
			className={cn(
				"group/radio-group-item peer relative flex aspect-square size-4 shrink-0 rounded-full border border-control-edge text-primary outline-none after:absolute after:-inset-x-3 after:-inset-y-2 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo group-has-[>[data-slot=field]]/field-label:focus-visible:not-aria-invalid:border-control-edge group-has-[>[data-slot=field]]/field-label:focus-visible:not-aria-invalid:ring-0 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 dark:bg-input/30 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40 data-disabled:cursor-not-allowed data-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			<RadioIndicator className="flex size-4 items-center justify-center text-primary group-aria-invalid/radio-group-item:text-destructive">
				<CircleIcon className="absolute top-1/2 left-1/2 size-2 -translate-x-1/2 -translate-y-1/2 fill-current" />
			</RadioIndicator>
		</RadioPrimitive>
	);
}

export { RadioGroup, RadioGroupItem };
