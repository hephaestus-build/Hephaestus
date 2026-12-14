import { Input as InputPrimitive } from "@ui-sdk/react/input";
import type * as React from "react";

import { cn } from "cn";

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

function Input({ className, type, onValueChange, ...props }: InputProps) {
	return (
		<InputPrimitive
			type={type}
			className={cn(
				"h-8 w-full min-w-0 rounded-lg border border-control-edge bg-transparent px-2.5 py-1 text-base transition-colors outline-none file:inline-flex file:h-6 file:border-0 file:bg-transparent file:text-sm file:font-medium file:text-foreground placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo disabled:pointer-events-none disabled:cursor-not-allowed disabled:bg-input/50 disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 md:text-sm dark:bg-input/30 dark:disabled:bg-input/80 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40",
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
