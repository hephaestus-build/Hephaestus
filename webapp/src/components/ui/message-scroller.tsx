// A message list on UI SDK's scroll area: it follows the reader's own scrolling, the end button and the
// edge state come from the area, and the message log (`message-log.ts`) places the view on a row.
import { createParts } from "@ui-sdk/react/primitive";
import {
	createScrollAreaController,
	ScrollArea,
	ScrollAreaContent,
	ScrollAreaScrollToEnd,
	ScrollAreaViewport,
} from "@ui-sdk/react/scroll-area";
import { cn } from "cn";
import { ArrowDownIcon } from "lucide-react";
import { type ComponentProps, createContext, type ReactNode, use, useState } from "react";

import { Button } from "@/components/ui/button";
import { partClass } from "@/components/ui/part-class";
import { SCROLL_VIEWPORT, ScrollBar } from "@/components/ui/scroll-area";

import { createMessageLogController, messageLog } from "./message-log";

const {
	Root: MessageLogRoot,
	List: MessageLogList,
	Row: MessageLogRow,
	Room: MessageLogRoom,
} = createParts(messageLog, { list: "div", row: "div", room: "div" });

const ScrollerContext = createContext<{
	scrollArea: ReturnType<typeof createScrollAreaController>;
	log: ReturnType<typeof createMessageLogController>;
} | null>(null);

function useScroller() {
	const scroller = use(ScrollerContext);
	if (scroller === null) {
		throw new Error("A message scroller part needs a MessageScrollerProvider around it.");
	}
	return scroller;
}

/** Owns the viewport and history controllers for a single conversation. */
function MessageScrollerProvider({
	anchorPeek = 64,
	onStart,
	children,
}: {
	/** How much of the row above an anchor stays in view when the anchor scrolls near the top. */
	anchorPeek?: number;
	/** Runs when the view is at the start of the list, once for each number of rows. */
	onStart?: () => void;
	children: ReactNode;
}) {
	const [scrollArea] = useState(createScrollAreaController);
	const [log] = useState(createMessageLogController);
	return (
		<ScrollerContext value={{ scrollArea, log }}>
			<MessageLogRoot peek={anchorPeek} scrollArea={scrollArea} controller={log} onStart={onStart}>
				{children}
			</MessageLogRoot>
		</ScrollerContext>
	);
}

/**
 * **Use it** for a conversation that opens at a turn and can load older messages above it.
 * **Not for** a plain scrollable panel. Use ScrollArea.
 *
 * Wrap the list in MessageScrollerProvider. Keep each message ID stable when history loads.
 * Mark the start of each turn as a scroll anchor and name the viewport.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/scroll-area)
 */
function MessageScroller({
	className,
	...props
}: Omit<ComponentProps<typeof ScrollArea>, "controller" | "stickToEnd">) {
	const { scrollArea } = useScroller();
	return (
		<ScrollArea
			controller={scrollArea}
			className={partClass(
				"relative flex size-full min-h-0 min-w-0 flex-col overflow-hidden rounded-[inherit]",
				className,
			)}
			{...props}
		/>
	);
}

/** A named region. The SDK adds a tab stop only when the user needs one to scroll. */
function MessageScrollerViewport({
	className,
	children,
	...props
}: ComponentProps<typeof ScrollAreaViewport>) {
	return (
		<>
			<ScrollAreaViewport
				role="region"
				className={partClass(
					cn(SCROLL_VIEWPORT, "min-h-0 scroll-p-2 overscroll-contain contain-content"),
					className,
				)}
				{...props}
			>
				<ScrollAreaContent>{children}</ScrollAreaContent>
			</ScrollAreaViewport>
			<ScrollBar />
		</>
	);
}

/** The log of rows. Its last child is the room that lets an anchor scroll near the top. */
function MessageScrollerContent({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof MessageLogList>, "className" | "children"> & {
	className?: string;
	children: ReactNode;
}) {
	return (
		<MessageLogList className={cn("flex h-max min-h-full flex-col gap-6", className)} {...props}>
			{children}
			<MessageLogRoom className="-mt-(--message-log-gap) h-(--message-log-room)" />
		</MessageLogList>
	);
}

/** One row. Its stable ID lets the reader return to it after earlier messages arrive. */
function MessageScrollerItem({
	className,
	messageId,
	scrollAnchor = false,
	...props
}: Omit<ComponentProps<typeof MessageLogRow>, "className" | "value" | "anchor"> & {
	className?: string;
	/** A stable key for the reader’s position when the list changes. */
	messageId: string;
	/** A row that scrolls near the top as it appears, and where the view opens. */
	scrollAnchor?: boolean;
}) {
	return (
		<MessageLogRow
			value={messageId}
			anchor={scrollAnchor}
			className={cn(
				"min-w-0 shrink-0 [contain-intrinsic-size:auto_10rem] [content-visibility:auto]",
				className,
			)}
			{...props}
		/>
	);
}

/** Returns to the newest message. UI SDK skips the glide when the reader requests reduced motion. */
function MessageScrollerButton({
	className,
	children,
	variant = "secondary",
	size = "icon-sm",
	onClick,
	...props
}: Omit<ComponentProps<typeof ScrollAreaScrollToEnd>, "className" | "render"> &
	Pick<ComponentProps<typeof Button>, "variant" | "size"> & { className?: string }) {
	const { log } = useScroller();
	return (
		<ScrollAreaScrollToEnd
			data-variant={variant}
			data-size={size}
			className={cn(
				"absolute inset-s-1/2 bottom-3 -translate-x-1/2 border-border bg-popover text-popover-foreground shadow-sm transition-[background-color,translate,scale,opacity] duration-150 ease-out not-data-visible:pointer-events-none not-data-visible:opacity-0 hover:bg-secondary motion-safe:not-data-visible:translate-y-1 motion-safe:not-data-visible:scale-95 motion-reduce:transition-none rtl:translate-x-1/2",
				className,
			)}
			render={<Button variant={variant} size={size} shape="pill" />}
			onClick={(event) => {
				onClick?.(event);
				if (!event.defaultPrevented) {
					log.leaveAnchor();
				}
			}}
			{...props}
		>
			{children ?? (
				<>
					<ArrowDownIcon aria-hidden />
					<span className="sr-only">Scroll to end</span>
				</>
			)}
		</ScrollAreaScrollToEnd>
	);
}

/** `scrollToEnd`, `scrollToMessage` and `endWasInView`. */
function useMessageScroller() {
	return useScroller().log;
}

export {
	MessageScrollerProvider,
	MessageScroller,
	MessageScrollerViewport,
	MessageScrollerContent,
	MessageScrollerItem,
	MessageScrollerButton,
	useMessageScroller,
};
