import { cn } from "cn";
import { ChevronRightIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

/**
 * **Use it** to show a keyboard shortcut beside the command it runs.
 * **Not for** handling shortcuts. Register the command on the owning control or page.
 *
 * Group keys in one chord with KbdGroup. Put `aria-keyshortcuts` on the control that runs the action.
 */
function Kbd({
	className,
	...props
}: Omit<ComponentProps<"kbd">, "children"> & {
	/** The key's label, such as `⌘K` or `Esc`. */
	children: ReactNode;
}) {
	return (
		<kbd
			data-slot="kbd"
			className={cn(
				"pointer-events-none inline-flex h-5 w-fit min-w-5 shrink-0 items-center justify-center gap-1 rounded-sm border border-b-2 border-input bg-background px-1 font-sans text-xs leading-none font-medium whitespace-nowrap text-muted-foreground select-none empty:hidden in-data-[slot=tooltip-content]:border-0 in-data-[slot=tooltip-content]:bg-background/20 in-data-[slot=tooltip-content]:text-background dark:in-data-[slot=tooltip-content]:bg-background/10 [&_svg:not([class*='size-'])]:size-3",
				className,
			)}
			{...props}
		/>
	);
}

/** Keeps the keys in a chord together in one keyboard input element. */
function KbdGroup({ className, ...props }: ComponentProps<"kbd">) {
	return (
		<kbd
			data-slot="kbd-group"
			className={cn("inline-flex flex-wrap items-center gap-1", className)}
			{...props}
		/>
	);
}

/** Two successive presses. Use KbdGroup instead when the keys are held together. */
function KbdSequence({ first, second }: { first: string; second: string }) {
	return (
		<span className="inline-flex items-center gap-1 text-muted-foreground" dir="ltr">
			<Kbd>{first}</Kbd>
			<ChevronRightIcon aria-hidden className="size-3" />
			<span className="sr-only"> then </span>
			<Kbd>{second}</Kbd>
		</span>
	);
}

export { Kbd, KbdGroup, KbdSequence };
