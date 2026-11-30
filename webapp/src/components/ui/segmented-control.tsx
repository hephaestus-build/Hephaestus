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
				"relative inline-flex h-8 w-fit items-center gap-0.5 rounded-lg bg-muted p-0.5 data-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			<SegmentedControlIndicator className="absolute top-0.5 left-0 h-7 w-(--segmented-control-indicator-width) translate-x-(--segmented-control-indicator-left) rounded-md bg-background shadow-xs ring-1 ring-foreground/10 transition-[translate,width] duration-200 ease-out not-data-visible:hidden motion-reduce:transition-none dark:bg-input/50" />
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
				"relative inline-flex h-7 min-w-0 items-center justify-center gap-1 rounded-md px-2.5 text-sm font-medium whitespace-nowrap text-muted-foreground outline-none transition-colors hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 data-checked:text-foreground data-disabled:pointer-events-none [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		/>
	);
}

export { SegmentedControl, SegmentedControlItem };
