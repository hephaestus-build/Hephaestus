import {
	TimelineConnector as TimelineConnectorPrimitive,
	TimelineItem as TimelineItemPrimitive,
	TimelineDescription as TimelineDescriptionPrimitive,
	TimelineMarker as TimelineMarkerPrimitive,
	Timeline as TimelinePrimitive,
	TimelineTime as TimelineTimePrimitive,
	TimelineTitle as TimelineTitlePrimitive,
} from "@ui-sdk/react/timeline";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { partClass } from "@/components/ui/part-class";

/**
 * **Use it** to follow a history or a schedule. Arrow keys move between events.
 * **Not for** a task that someone completes in steps. Use a numbered list. Use Waterfall to compare durations and overlapping calls.
 *
 * Put TimelineMarker, TimelineConnector, TimelineTitle, TimelineTime and TimelineDescription directly inside each TimelineItem.
 * Set `status="current"` on one milestone to start keyboard navigation there. State the outcome in words as well as an icon.
 * Use `feed` for a growing history and `busy` while more events load.
 *
 * [APG feed](https://www.w3.org/WAI/ARIA/apg/patterns/feed/) · [UI SDK](https://ui-sdk.dev/docs/react/components/timeline)
 */
function Timeline({ className, ...props }: ComponentProps<typeof TimelinePrimitive>) {
	return (
		<TimelinePrimitive
			className={partClass(
				"has-[>[data-slot=timeline-item]>[data-slot=timeline-marker]]:@container/timeline isolate flex min-w-0 data-[orientation=horizontal]:flex-row data-[orientation=vertical]:flex-col",
				className,
			)}
			{...props}
		/>
	);
}

// A direct marker opts into the standard layout. The Practice profile supplies its own rail around the marker.
const eventLayout = cn(
	"relative min-w-0 rounded-lg focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring has-[>[data-slot=timeline-marker]]:focus-visible:ring-0 has-[>[data-slot=timeline-marker]]:focus-visible:outline-hidden",
	"has-[>[data-slot=timeline-marker]]:grid has-[>[data-slot=timeline-marker]]:content-start has-[>[data-slot=timeline-marker]]:gap-y-1 has-[>[data-slot=timeline-marker]]:text-sm",
	"data-[orientation=vertical]:has-[>[data-slot=timeline-marker]]:grid-cols-[minmax(0,1fr)] data-[orientation=vertical]:has-[>[data-slot=timeline-marker]]:ps-10 data-[orientation=vertical]:has-[>[data-slot=timeline-marker]]:not-last:pb-6 @sm/timeline:data-[orientation=vertical]:has-[>[data-slot=timeline-marker]]:gap-x-3 @sm/timeline:data-[orientation=vertical]:has-[>[data-slot=timeline-marker]]:has-[>[data-slot=timeline-time]]:grid-cols-[minmax(0,1fr)_auto]",
	"data-[orientation=horizontal]:has-[>[data-slot=timeline-marker]]:flex-1 data-[orientation=horizontal]:has-[>[data-slot=timeline-marker]]:justify-items-center data-[orientation=horizontal]:has-[>[data-slot=timeline-marker]]:px-1 data-[orientation=horizontal]:has-[>[data-slot=timeline-marker]]:pt-9 data-[orientation=horizontal]:has-[>[data-slot=timeline-marker]]:text-center",
	"[&>[data-slot=timeline-title]]:text-sm [&>[data-slot=timeline-title]]:leading-6 [&>[data-slot=timeline-title]]:font-medium",
);

/** Give one milestone the current status to make it the first tab stop. */
function TimelineItem({ className, ...props }: ComponentProps<typeof TimelineItemPrimitive>) {
	return <TimelineItemPrimitive className={partClass(eventLayout, className)} {...props} />;
}

const timelineMarkerVariants = cva(
	[
		"relative flex shrink-0 items-center justify-center rounded-full [[data-slot=timeline-item]:focus-visible>&]:outline-2 [[data-slot=timeline-item]:focus-visible>&]:outline-offset-2 [[data-slot=timeline-item]:focus-visible>&]:outline-ring",
		"[[data-slot=timeline-item]>&]:absolute [[data-slot=timeline-item]>&]:top-3 [[data-slot=timeline-item]>&]:z-1 [[data-slot=timeline-item]>&]:-translate-x-1/2 [[data-slot=timeline-item]>&]:-translate-y-1/2 data-[orientation=horizontal]:[[data-slot=timeline-item]>&]:start-1/2 data-[orientation=vertical]:[[data-slot=timeline-item]>&]:start-3 rtl:[[data-slot=timeline-item]>&]:translate-x-1/2",
		"data-current:bg-primary data-current:text-primary-foreground data-current:ring-3 data-current:ring-focus-halo",
	],
	{
		variants: {
			variant: {
				dot: "size-2.5 border-2 border-background bg-muted-foreground data-complete:bg-success data-upcoming:border-control-edge data-upcoming:bg-background",
				icon: "data-complete:bg-background data-complete:bg-linear-to-r data-complete:from-success-wash data-complete:to-success-wash data-complete:text-success [&_svg:not([class*='size-'])]:size-3.5 [[data-slot=timeline-item]>&]:size-6 [[data-slot=timeline-item]>&]:not-data-current:not-data-complete:bg-muted [[data-slot=timeline-item]>&]:not-data-current:not-data-complete:text-muted-foreground",
			},
		},
		defaultVariants: { variant: "dot" },
	},
);

/** The dot or icon on the line. UI SDK hides it from assistive technology, so it carries no control. */
function TimelineMarker({
	className,
	variant,
	...props
}: ComponentProps<typeof TimelineMarkerPrimitive> & VariantProps<typeof timelineMarkerVariants>) {
	return (
		<TimelineMarkerPrimitive
			className={partClass(timelineMarkerVariants({ variant }), className)}
			{...props}
		/>
	);
}

const timelineConnectorVariants = cva(
	[
		"data-[orientation=horizontal]:h-px data-[orientation=vertical]:w-px",
		"data-[orientation=vertical]:[[data-slot=timeline-item]:last-child>&]:bottom-0 [[data-slot=timeline-item]>&]:absolute data-[orientation=vertical]:[[data-slot=timeline-item]>&]:start-3 data-[orientation=vertical]:[[data-slot=timeline-item]>&]:top-3 data-[orientation=vertical]:[[data-slot=timeline-item]>&]:-bottom-3",
		"data-[orientation=horizontal]:[[data-slot=timeline-item]:last-child>&]:w-1/2 data-[orientation=horizontal]:[[data-slot=timeline-item]>&]:start-1/2 data-[orientation=horizontal]:[[data-slot=timeline-item]>&]:top-3 data-[orientation=horizontal]:[[data-slot=timeline-item]>&]:w-full",
	],
	{
		variants: {
			edge: {
				solid: "bg-border [[data-slot=timeline-item]:last-child>&]:hidden",
				// A dashed line needs a border: a background strip cannot dash.
				dashed:
					"border-dashed border-muted-foreground/50 data-[orientation=horizontal]:border-t data-[orientation=horizontal]:bg-transparent data-[orientation=vertical]:w-0 data-[orientation=vertical]:border-s",
			},
		},
		defaultVariants: { edge: "solid" },
	},
);

/** A solid line stops at the last event. Use a dashed tail to indicate more history below. */
function TimelineConnector({
	className,
	edge,
	...props
}: ComponentProps<typeof TimelineConnectorPrimitive> &
	VariantProps<typeof timelineConnectorVariants>) {
	return (
		<TimelineConnectorPrimitive
			className={partClass(timelineConnectorVariants({ edge }), className)}
			{...props}
		/>
	);
}

/** The event's name for a screen reader: the element that labels it. */
function TimelineTitle({ className, ...props }: ComponentProps<typeof TimelineTitlePrimitive>) {
	return (
		<TimelineTitlePrimitive className={partClass("min-w-0 wrap-anywhere", className)} {...props} />
	);
}

/**
 * The event's date. Pass `dateTime` so a machine reads it exactly, whatever the text says.
 * A screen reader hears it as the event's description.
 */
function TimelineTime({ className, ...props }: ComponentProps<typeof TimelineTimePrimitive>) {
	return (
		<TimelineTimePrimitive
			className={partClass(
				"text-xs text-muted-foreground tabular-nums @sm/timeline:data-[orientation=vertical]:col-start-2 @sm/timeline:data-[orientation=vertical]:row-start-1 @sm/timeline:data-[orientation=vertical]:leading-6",
				className,
			)}
			{...props}
		/>
	);
}

/** An optional detail announced with the event time when focus enters the item. */
function TimelineDescription({
	className,
	...props
}: ComponentProps<typeof TimelineDescriptionPrimitive>) {
	return (
		<TimelineDescriptionPrimitive
			className={partClass(
				"col-span-full max-w-prose text-sm leading-relaxed wrap-anywhere text-muted-foreground",
				className,
			)}
			{...props}
		/>
	);
}

export {
	Timeline,
	TimelineConnector,
	TimelineDescription,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
};
