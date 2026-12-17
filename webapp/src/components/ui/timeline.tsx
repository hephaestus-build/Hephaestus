import {
	TimelineConnector as TimelineConnectorPrimitive,
	TimelineItem as TimelineItemPrimitive,
	TimelineMarker as TimelineMarkerPrimitive,
	Timeline as TimelinePrimitive,
	TimelineTime as TimelineTimePrimitive,
	TimelineTitle as TimelineTitlePrimitive,
} from "@ui-sdk/react/timeline";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps } from "react";

import { cn } from "cn";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * A list of dated events with one tab stop and arrow keys. The root only fixes the direction: each
 * caller lays its events out, because a rail beside a card and a line of places share no grid.
 */
function Timeline({ className, ...props }: Styled<ComponentProps<typeof TimelinePrimitive>>) {
	return (
		<TimelinePrimitive
			className={cn(
				"flex min-w-0 data-[orientation=horizontal]:flex-row data-[orientation=vertical]:flex-col",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * An event is a tab stop, so it shows focus: the half-transparent ring and a solid 1 px outline in
 * the ring colour, as the other composite parts do (WCAG 2.2 SC 2.4.7).
 */
function TimelineItem({
	className,
	...props
}: Styled<ComponentProps<typeof TimelineItemPrimitive>>) {
	return (
		<TimelineItemPrimitive
			className={cn(
				"relative min-w-0 rounded-lg focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring",
				className,
			)}
			{...props}
		/>
	);
}

const timelineMarkerVariants = cva("relative flex shrink-0 items-center justify-center", {
	variants: {
		variant: {
			/** A dot on the line. */
			dot: "size-2.5 rounded-full border-2 border-background bg-muted-foreground",
			/** The caller's own icon, which brings its size and tone. */
			icon: "",
		},
	},
	defaultVariants: { variant: "dot" },
});

/** The dot or icon on the line. UI SDK hides it from assistive technology, so it carries no control. */
function TimelineMarker({
	className,
	variant,
	...props
}: Styled<ComponentProps<typeof TimelineMarkerPrimitive>> &
	VariantProps<typeof timelineMarkerVariants>) {
	return (
		<TimelineMarkerPrimitive
			className={cn(timelineMarkerVariants({ variant }), className)}
			{...props}
		/>
	);
}

const timelineConnectorVariants = cva(
	"data-[orientation=horizontal]:h-px data-[orientation=vertical]:w-px",
	{
		variants: {
			edge: {
				solid: "bg-border",
				// A dashed line needs a border: a background strip cannot dash.
				dashed:
					"border-dashed border-muted-foreground/50 data-[orientation=horizontal]:border-t data-[orientation=horizontal]:bg-transparent data-[orientation=vertical]:w-0 data-[orientation=vertical]:border-l",
			},
		},
		defaultVariants: { edge: "solid" },
	},
);

/** The line from an event to the next one. UI SDK hides it from assistive technology. */
function TimelineConnector({
	className,
	edge,
	...props
}: Styled<ComponentProps<typeof TimelineConnectorPrimitive>> &
	VariantProps<typeof timelineConnectorVariants>) {
	return (
		<TimelineConnectorPrimitive
			className={cn(timelineConnectorVariants({ edge }), className)}
			{...props}
		/>
	);
}

/** The event's name for a screen reader: the element that labels it. */
function TimelineTitle({
	className,
	...props
}: Styled<ComponentProps<typeof TimelineTitlePrimitive>>) {
	return <TimelineTitlePrimitive className={cn("min-w-0", className)} {...props} />;
}

/**
 * The event's date. Pass `dateTime` so a machine reads it exactly, whatever the text says.
 * A screen reader hears it as the event's description.
 */
function TimelineTime({
	className,
	...props
}: Styled<ComponentProps<typeof TimelineTimePrimitive>>) {
	return (
		<TimelineTimePrimitive className={cn("text-xs text-muted-foreground", className)} {...props} />
	);
}

export { Timeline, TimelineConnector, TimelineItem, TimelineMarker, TimelineTime, TimelineTitle };
