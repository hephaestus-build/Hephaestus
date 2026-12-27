import { Loader2Icon } from "lucide-react";

import { cn } from "cn";

/**
 * **Use it** beside a short description of ongoing work with no measurable end point.
 * **Not for** a page of rows. Use Skeleton. For an action, set `pending` on the control.
 *
 * A spinner is decorative by default. Name a standalone indicator when there is no adjacent text.
 * Avoid naming a spinner inside a button because the name would become part of the button label.
 */
function Spinner({ className, ...props }: React.ComponentProps<"svg">) {
	const announces =
		props.role !== undefined ||
		props["aria-label"] !== undefined ||
		props["aria-labelledby"] !== undefined;
	return (
		<Loader2Icon
			aria-hidden={announces ? undefined : true}
			className={cn("size-4 shrink-0 animate-spin motion-reduce:animate-none", className)}
			{...props}
		/>
	);
}

export { Spinner };
