import { Switch as SwitchPrimitive, SwitchThumb } from "@ui-sdk/react/switch";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { Spinner } from "@/components/ui/spinner";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

/**
 * **Use it** for a setting that changes as soon as the person switches it on or off.
 * **Not for** a choice that takes effect on submit. Use Checkbox.
 *
 * Keep the label the same in both states. While a change is pending the switch keeps focus
 * and refuses another change. The spinner appears inside the thumb after a second.
 *
 * A `muted` switch shows its value without the active colour and stays usable. Say in words beside
 * it why its value has no effect now.
 *
 * [APG switch](https://www.w3.org/WAI/ARIA/apg/patterns/switch/) · [UI SDK](https://ui-sdk.dev/docs/react/components/switch)
 */
function Switch({
	className,
	size = "default",
	pending = false,
	muted = false,
	readOnly = false,
	...props
}: Omit<ComponentProps<typeof SwitchPrimitive>, "className"> & {
	className?: string;
	size?: "sm" | "default";
	pending?: boolean;
	muted?: boolean;
}) {
	const showSpinner = usePendingSpinner(pending);
	// Grow only the block axis to keep a 24 px target without covering a label or widening the page.
	return (
		<SwitchPrimitive
			data-size={size}
			className={cn(
				"peer group/switch relative inline-flex shrink-0 items-center rounded-full border-2 border-transparent transition-colors outline-none after:absolute after:inset-x-0 after:-inset-y-1.5 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo group-has-[>[data-slot=field]]/field-label:focus-visible:ring-0 group-has-[>[data-slot=field]]/field-label:focus-visible:not-aria-invalid:border-transparent aria-invalid:border-destructive data-[size=default]:h-5 data-[size=default]:w-9 data-[size=sm]:h-4 data-[size=sm]:w-7 data-unchecked:bg-control-edge data-disabled:cursor-not-allowed data-disabled:opacity-50",
				muted ? "data-checked:bg-muted-foreground" : "data-checked:bg-primary",
				className,
			)}
			readOnly={readOnly || pending}
			aria-busy={pending || undefined}
			{...props}
		>
			<SwitchThumb className="pointer-events-none flex items-center justify-center rounded-full bg-background shadow-xs ring-0 duration-150 ease-out group-data-[size=default]/switch:size-4 group-data-[size=sm]/switch:size-3 motion-safe:transition-transform forced-colors:border-4 data-checked:translate-x-full rtl:data-checked:-translate-x-full dark:data-checked:bg-primary-foreground data-unchecked:translate-x-0 dark:data-unchecked:bg-foreground">
				{/* Inside the thumb, so the switch never moves under the pointer when it shows. */}
				{showSpinner && <Spinner data-slot="spinner" className="size-3" />}
			</SwitchThumb>
		</SwitchPrimitive>
	);
}

export { Switch };
