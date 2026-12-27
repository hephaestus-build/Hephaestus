import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import { cva, type VariantProps } from "class-variance-authority";

import { cn } from "cn";
import type { ElementProps } from "@/components/ui/element-props";
import { Separator } from "@/components/ui/separator";

const buttonGroupVariants = cva(
	"flex w-fit max-w-full items-stretch has-[>[data-slot=button-group]]:gap-2 [&>*]:min-w-0 [&>*]:shrink [&>*]:focus-visible:relative [&>*]:focus-visible:z-10 has-[select[aria-hidden=true]:last-child]:[&>[data-slot=select-trigger]:last-of-type]:rounded-e-lg [&>[data-slot=select-trigger]:not([class*='w-'])]:w-fit [&>input]:flex-1",
	{
		variants: {
			orientation: {
				horizontal:
					"[&>[data-slot]]:rounded-e-none [&>[data-slot]:not(:has(~[data-slot]))]:rounded-e-md! [&>[data-slot]~[data-slot]]:rounded-s-none [&>[data-slot]~[data-slot]]:border-s-0",
				vertical:
					"flex-col [&>[data-slot]]:rounded-b-none [&>[data-slot]:not(:has(~[data-slot]))]:rounded-b-md! [&>[data-slot]~[data-slot]]:rounded-t-none [&>[data-slot]~[data-slot]]:border-t-0",
			},
		},
		defaultVariants: {
			orientation: "horizontal",
		},
	},
);

/**
 * **Use it** to join related commands such as Previous and Next. Name the group.
 * **Not for** choices that stay selected. Use ToggleGroup or SegmentedControl.
 *
 * Each action keeps its own tab stop. Set orientation to vertical for a narrow column.
 * [APG button](https://www.w3.org/WAI/ARIA/apg/patterns/button/)
 */
function ButtonGroup({
	className,
	orientation = "horizontal",
	...props
}: React.ComponentProps<"div"> & VariantProps<typeof buttonGroupVariants>) {
	return (
		<div
			role="group"
			data-slot="button-group"
			data-orientation={orientation}
			className={cn(buttonGroupVariants({ orientation }), className)}
			{...props}
		/>
	);
}

/**
 * Displays context between actions, such as a page number. It adds no tab stop.
 */
function ButtonGroupText({ className, render, ...props }: ElementProps<"div">) {
	return renderElement(
		"div",
		mergeProps(
			{
				"data-slot": "button-group-text",
				className: cn(
					"flex items-center gap-2 rounded-md border bg-muted px-2.5 text-sm font-medium [&_svg]:pointer-events-none [&_svg:not([class*='size-'])]:size-4",
					className,
				),
			},
			props,
		),
		render,
	);
}

/**
 * Separates groups of actions. Use a horizontal separator in a vertical group.
 */
function ButtonGroupSeparator({
	className,
	orientation = "vertical",
	...props
}: React.ComponentProps<typeof Separator>) {
	return (
		<Separator
			orientation={orientation}
			className={cn(
				"relative self-stretch bg-input data-[orientation=horizontal]:mx-px data-[orientation=horizontal]:w-auto data-[orientation=vertical]:my-px data-[orientation=vertical]:h-auto",
				className,
			)}
			{...props}
		/>
	);
}

export { ButtonGroup, ButtonGroupSeparator, ButtonGroupText, buttonGroupVariants };
