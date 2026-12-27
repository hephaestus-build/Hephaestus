import { cn } from "cn";

/**
 * **Use it** on the first load of a region whose final layout is known.
 * **Not for** a refresh of visible data. Keep the existing rows in place and mark the region busy.
 *
 * Match the height of each row. Hide the shapes from screen readers and set `aria-busy` on the region.
 * With reduced motion the placeholders stay still.
 */
function Skeleton({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="skeleton"
			className={cn("animate-pulse rounded-md bg-muted motion-reduce:animate-none", className)}
			{...props}
		/>
	);
}

export { Skeleton };
