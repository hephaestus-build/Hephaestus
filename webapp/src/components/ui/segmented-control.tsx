import {
	SegmentedControl as SegmentedControlPrimitive,
	SegmentedControlIndicator,
	SegmentedControlItem as SegmentedControlItemPrimitive,
} from "@ui-sdk/react/segmented-control";
import type { ComponentProps, ReactNode } from "react";

import { partClass } from "@/components/ui/part-class";

function SegmentedControl<Value extends string>({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof SegmentedControlPrimitive<Value>>, "children"> & {
	children?: ReactNode;
}) {
	return (
		<SegmentedControlPrimitive<Value>
			className={partClass(
				"relative inline-flex min-h-8 w-fit max-w-full items-stretch gap-0.5 rounded-lg bg-muted p-0.5 data-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			{/* Placed by the checked item's own box, so it still fits when a narrow row wraps the labels. */}
			<SegmentedControlIndicator className="absolute top-0 left-0 h-(--segmented-control-indicator-height) w-(--segmented-control-indicator-width) translate-x-(--segmented-control-indicator-left) translate-y-(--segmented-control-indicator-top) rounded-md bg-background shadow-xs ring-1 ring-foreground/10 transition-[translate,width,height] duration-200 ease-out not-data-visible:hidden motion-reduce:transition-none dark:bg-input/50" />
			{children}
		</SegmentedControlPrimitive>
	);
}

function SegmentedControlItem({
	className,
	...props
}: ComponentProps<typeof SegmentedControlItemPrimitive>) {
	return (
		<SegmentedControlItemPrimitive
			className={partClass(
				"relative inline-flex min-h-7 min-w-0 items-center justify-center gap-1 rounded-md px-2.5 py-1 text-center text-sm leading-tight font-medium text-muted-foreground outline-none transition-colors hover:text-foreground focus-visible:ring-3 focus-visible:ring-focus-halo data-checked:text-foreground data-disabled:pointer-events-none [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		/>
	);
}

export { SegmentedControl, SegmentedControlItem };
