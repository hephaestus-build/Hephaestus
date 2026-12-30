import { Input as InputPrimitive } from "@ui-sdk/react/input";
import type * as React from "react";

import { cn } from "cn";
import { entryControl } from "@/components/ui/part-class";

type InputProps = Omit<React.ComponentProps<typeof InputPrimitive>, "className"> & {
	className?: string;
};

/** Whether a field of this type keeps `value`: a date, time or number field empties text that it cannot hold. */
function holds(type: string | undefined, value: string) {
	if (type === undefined || type === "text") {
		return true;
	}
	const probe = document.createElement("input");
	probe.type = type;
	probe.value = value;
	return probe.value === value;
}

/**
 * **Use it** for one line of text, such as a name or repository URL.
 * **Not for** several lines of text. Use Textarea. Use NumberInput for a quantity.
 *
 * For controlled text, pass `value={search}` and `onValueChange={setSearch}`. The callback receives
 * the next string and change details. Call `details.cancel()` to reject a change.
 *
 * Use FieldLabel for the name and FieldDescription for the format. A placeholder disappears on input.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/input)
 */
function Input({ className, type, onValueChange, ...props }: InputProps) {
	return (
		<InputPrimitive
			type={type}
			className={cn(
				entryControl,
				"h-9 py-1 file:inline-flex file:h-6 file:border-0 file:bg-transparent file:text-sm file:font-medium file:text-foreground disabled:pointer-events-none",
				className,
			)}
			onValueChange={(value, details) => {
				// The browser would empty the field and leave the caller's value behind, so a controller or
				// a page tool that asks for such text hears a refusal instead.
				if (!holds(type, value)) {
					details.cancel();
					return;
				}
				onValueChange?.(value, details);
			}}
			{...props}
		/>
	);
}

export { Input };
