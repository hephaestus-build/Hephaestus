import { Textarea as TextareaPrimitive } from "@ui-sdk/react/textarea";
import type * as React from "react";

import { cn } from "cn";
import { entryControl } from "@/components/ui/part-class";

type TextareaProps = Omit<React.ComponentProps<typeof TextareaPrimitive>, "className"> & {
	className?: string;
	/** `bare` strips the field chrome, for a textarea inside a frame that draws its own edge and focus ring. */
	variant?: "default" | "bare";
};

/**
 * **Use it** for several lines of text, such as a practice description.
 * **Not for** a single line. Use Input.
 *
 * The field grows with the text. Use the bare variant only inside a frame that shows focus.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/textarea)
 */
function Textarea({ className, variant = "default", ...props }: TextareaProps) {
	return (
		<TextareaPrimitive
			autoResize
			data-variant={variant}
			className={cn(
				entryControl,
				"flex min-h-16 py-2",
				variant === "bare" &&
					"border-0 bg-transparent p-0 shadow-none outline-none focus-visible:ring-0 pointer-fine:text-base",
				className,
			)}
			{...props}
		/>
	);
}

export { Textarea };
