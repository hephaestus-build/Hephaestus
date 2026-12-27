import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import { cva, type VariantProps } from "class-variance-authority";
import { cn } from "cn";
import type * as React from "react";
import type { ElementProps } from "@/components/ui/element-props";

const markerVariants = cva(
	"group/marker relative flex min-h-5 w-full min-w-0 items-center gap-2 text-start text-sm text-muted-foreground [&_svg:not([class*='size-'])]:size-4 [a]:w-fit [a]:max-w-full [a]:rounded-lg [a]:border [a]:bg-card [a]:px-3 [a]:py-2 [a]:font-medium [a]:text-card-foreground [a]:transition-colors [a]:hover:bg-muted [a]:focus-visible:outline-2 [a]:focus-visible:outline-offset-2 [a]:focus-visible:outline-ring",
	{
		variants: {
			variant: {
				default: "",
				separator:
					"text-xs font-medium before:me-1 before:h-px before:min-w-0 before:flex-1 before:bg-border after:ms-1 after:h-px after:min-w-0 after:flex-1 after:bg-border",
				border: "border-b border-border pb-2",
			},
		},
	},
);

/**
 * **Use it** for a day boundary, attachment or delivery note in a conversation.
 * **Not for** the message itself. Use Message or Bubble.
 *
 * Keep the meaning in the text. MarkerIcon is decorative. Use `render` for a day heading or a link that opens the attachment.
 */
function Marker({
	className,
	variant = "default",
	render,
	...props
}: ElementProps<"div"> & VariantProps<typeof markerVariants>) {
	return renderElement(
		"div",
		mergeProps(
			{
				"data-slot": "marker",
				"data-variant": variant,
				className: cn(markerVariants({ variant, className })),
			},
			props,
		),
		render,
	);
}

/** A decorative icon that leaves the text as the accessible message. */
function MarkerIcon({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			data-slot="marker-icon"
			aria-hidden="true"
			className={cn(
				"size-4 shrink-0 text-muted-foreground [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		/>
	);
}

/** A timestamp, short note or link. A separator centers it between two rules. */
function MarkerContent({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			data-slot="marker-content"
			className={cn(
				"min-w-0 wrap-anywhere group-data-[variant=separator]/marker:shrink group-data-[variant=separator]/marker:text-center *:[a]:font-medium *:[a]:text-foreground *:[a]:underline *:[a]:underline-offset-3 *:[a]:hover:text-highlight *:[a]:focus-visible:outline-2 *:[a]:focus-visible:outline-offset-2 *:[a]:focus-visible:outline-ring",
				className,
			)}
			{...props}
		/>
	);
}

export { Marker, MarkerIcon, MarkerContent, markerVariants };
