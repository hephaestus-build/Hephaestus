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
 * Keep the author before the message in reading order. Hide a redundant avatar when the name is visible.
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
				"group/message relative flex w-full min-w-0 items-start gap-2.5 text-sm data-[align=end]:flex-row-reverse",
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
				"flex size-8 shrink-0 items-center justify-center rounded-full bg-muted text-xs font-medium text-muted-foreground select-none",
				className,
			)}
			{...props}
		/>
	);
}

/** Groups the header, one or more passages and any footer. */
function MessageContent({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="message-content"
			className={cn(
				"flex w-full min-w-0 flex-col gap-1.5 wrap-anywhere group-data-[align=end]/message:items-end",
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
				"flex max-w-full min-w-0 flex-wrap items-center gap-x-2 gap-y-1 text-sm font-medium text-foreground group-has-data-[slot=message-avatar]/message:min-h-8 group-data-[align=end]/message:justify-end *:[time]:text-xs *:[time]:font-normal *:[time]:text-muted-foreground",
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
				"flex max-w-full min-w-0 flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground group-data-[align=end]/message:justify-end",
				className,
			)}
			{...props}
		/>
	);
}

export { MessageGroup, Message, MessageAvatar, MessageContent, MessageFooter, MessageHeader };
