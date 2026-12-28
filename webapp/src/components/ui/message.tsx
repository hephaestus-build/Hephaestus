import { cn } from "cn";
import type * as React from "react";

/** Stacks consecutive turns without changing reading order. */
function MessageGroup({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="message-group"
			className={cn("flex min-w-0 flex-col gap-5", className)}
			{...props}
		/>
	);
}

/**
 * **Use it** to keep a speaker, their words and the actions on those words together.
 * **Not for** a day boundary or delivery update. Use Marker.
 *
 * Put MessageAvatar, MessageHeader and MessageContent next to each other in that order.
 * An empty MessageAvatar reserves the same column for a follow-up without repeating the photo.
 */
function Message({
	className,
	align = "start",
	...props
}: React.ComponentProps<"div"> & { align?: "start" | "end" }) {
	return (
		<div
			data-slot="message"
			data-align={align}
			className={cn(
				"group/message relative grid w-full min-w-0 grid-cols-[auto_minmax(0,1fr)_auto] items-start gap-y-1 text-sm",
				className,
			)}
			{...props}
		/>
	);
}

/** A speaker photo beside the message. Hide it when the header already names the speaker. */
function MessageAvatar({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="message-avatar"
			className={cn(
				"col-start-1 row-start-1 me-2.5 flex size-8 items-center justify-center rounded-full bg-muted text-xs font-medium text-muted-foreground select-none group-data-[align=end]/message:col-start-3 group-data-[align=end]/message:ms-2.5 group-data-[align=end]/message:me-0 empty:invisible empty:h-0",
				className,
			)}
			{...props}
		/>
	);
}

/** Groups passages, sources and actions under the byline. */
function MessageContent({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="message-content"
			className={cn(
				"col-start-2 flex min-w-0 flex-col gap-1.5 wrap-anywhere group-data-[align=end]/message:items-end",
				className,
			)}
			{...props}
		/>
	);
}

/** Put the author first and use a time element for the timestamp. */
function MessageHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="message-header"
			className={cn(
				"col-start-2 row-start-1 flex min-w-0 flex-wrap items-center gap-x-2 gap-y-0.5 text-sm font-semibold wrap-anywhere text-foreground group-has-data-[slot=message-avatar]/message:min-h-8 group-data-[align=end]/message:justify-end [&>time]:text-xs [&>time]:font-normal [&>time]:text-muted-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** The timestamp or actions that apply to the whole message. */
function MessageFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="message-footer"
			className={cn(
				"col-start-2 flex max-w-full min-w-0 flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground group-data-[align=end]/message:justify-end",
				className,
			)}
			{...props}
		/>
	);
}

export { MessageGroup, Message, MessageAvatar, MessageContent, MessageFooter, MessageHeader };
