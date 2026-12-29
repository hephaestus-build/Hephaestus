import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import { cva, type VariantProps } from "class-variance-authority";

import { cn } from "cn";
import type { ElementProps } from "@/components/ui/element-props";

const badgeVariants = cva(
	"group/badge inline-flex h-5 w-fit max-w-full shrink-0 items-center justify-center gap-1 overflow-hidden rounded-md border border-transparent px-1.5 text-xs leading-none font-medium whitespace-nowrap transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring aria-invalid:border-destructive [&>svg]:pointer-events-none [&>svg]:size-3! [&>svg]:shrink-0",
	{
		variants: {
			variant: {
				default: "bg-foreground text-background [a]:hover:bg-foreground/90",
				secondary: "bg-secondary text-secondary-foreground [a]:hover:bg-secondary-hover",
				destructive:
					"border-destructive/15 bg-badge-destructive text-destructive [a]:hover:underline",
				success: "border-success/15 bg-badge-success text-success [a]:hover:underline",
				warning: "border-warning/15 bg-badge-warning text-warning [a]:hover:underline",
				outline: "border-border text-foreground [a]:hover:bg-muted [a]:hover:text-muted-foreground",
				muted: "bg-muted text-muted-foreground [a]:hover:text-foreground",
				highlight: "border-brand/20 bg-highlight-wash text-highlight",
				label: "border-(--label) bg-(--label) text-(--label-foreground)",
				ghost: "text-muted-foreground [a]:hover:bg-muted [a]:hover:text-foreground",
				link: "text-highlight underline-offset-3 [a]:hover:underline",
			},
			size: {
				default: "",
				xs: "h-4 rounded-sm px-1 text-2xs [&>svg]:size-2.5!",
				lg: "h-auto gap-1.5 px-2 py-1 text-sm leading-5 wrap-anywhere whitespace-normal [&>svg]:size-4!",
			},
			/** Lets a label whose words are the whole message take a second line instead of being cut. */
			wrap: {
				true: "h-auto min-h-5 min-w-0 shrink py-0.5 leading-4 wrap-break-word whitespace-normal",
				false: "",
			},
		},
		defaultVariants: {
			variant: "default",
			size: "default",
			wrap: false,
		},
	},
);

/**
 * **Use it** for a short status, count or category next to the thing it describes.
 * **Not for** a command. Use Button, or Toggle for an on/off choice.
 *
 * Pair a status with an icon and a short label. Keep plain counts and categories quiet.
 * Use `wrap` for a label that needs a second line. Use `render={<a href="…" />}` for a link.
 */
function Badge({
	className,
	variant = "default",
	size = "default",
	wrap = false,
	render,
	...props
}: ElementProps<"span"> & VariantProps<typeof badgeVariants>) {
	return renderElement(
		"span",
		mergeProps(
			{
				"data-slot": "badge",
				"data-variant": variant,
				className: cn(badgeVariants({ className, variant, size, wrap })),
			},
			props,
		),
		render,
	);
}

export { Badge, badgeVariants };
