// A message list on UI SDK's scroll area: it follows the reader's own scrolling, the end button and the
// edge state come from the area, and the message log (`message-log.ts`) places the view on a row.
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

import { createMessageLogController } from "./message-log";
import {
	MessageLogList,
	MessageLogRoom,
	MessageLogRoot,
	MessageLogRow,
	MessageLogStart,
} from "./message-log-parts";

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

function MessageScrollerProvider({
	anchorPeek = 64,
	children,
}: {
	/** How much of the row above an anchor stays in view when the anchor scrolls near the top. */
	anchorPeek?: number;
	children: ReactNode;
}) {
	const [scrollArea] = useState(createScrollAreaController);
	const [log] = useState(createMessageLogController);
	return (
		<ScrollerContext value={{ scrollArea, log }}>
			<MessageLogRoot peek={anchorPeek} scrollArea={scrollArea} controller={log}>
				{children}
			</MessageLogRoot>
		</ScrollerContext>
	);
}

function MessageScroller({
	className,
	...props
}: Omit<ComponentProps<typeof ScrollArea>, "className" | "controller" | "stickToEnd"> & {
	className?: string;
}) {
	const { scrollArea } = useScroller();
	return (
		<ScrollArea
			controller={scrollArea}
			className={cn(
				"group/message-scroller relative flex size-full min-h-0 flex-col overflow-hidden",
				className,
			)}
			{...props}
		/>
	);
}

function MessageScrollerViewport({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof ScrollAreaViewport>, "className"> & { className?: string }) {
	return (
		<ScrollAreaViewport
			role="region"
			className={cn(
				"size-full min-h-0 min-w-0 scroll-fade-b scrollbar-thin scrollbar-gutter-stable overflow-y-auto overscroll-contain contain-content",
				className,
			)}
			{...props}
		>
			<ScrollAreaContent>{children}</ScrollAreaContent>
		</ScrollAreaViewport>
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

function MessageScrollerItem({
	className,
	messageId,
	scrollAnchor = false,
	...props
}: Omit<ComponentProps<typeof MessageLogRow>, "className" | "value" | "anchor"> & {
	className?: string;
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

/** Above the rows: gives its children whether the view is at the start of the list. */
function MessageScrollerStart({
	className,
	...props
}: Omit<ComponentProps<typeof MessageLogStart>, "className"> & { className?: string }) {
	return <MessageLogStart className={cn("contents", className)} {...props} />;
}

/**
 * Takes the reader to the end. Under reduced motion it jumps and only fades (`webapp/DESIGN.md`
 * § Motion): UI SDK reads the preference, so the glide is its own.
 */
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
				"absolute inset-s-1/2 bottom-4 -translate-x-1/2 border-border bg-background text-foreground transition-[translate,scale,opacity] duration-200 not-data-visible:pointer-events-none not-data-visible:translate-y-full not-data-visible:scale-95 not-data-visible:opacity-0 not-data-visible:duration-400 not-data-visible:ease-[cubic-bezier(0.7,0,0.84,0)] hover:bg-muted hover:text-foreground data-visible:translate-y-0 data-visible:scale-100 data-visible:opacity-100 data-visible:ease-[cubic-bezier(0.23,1,0.32,1)] motion-reduce:transition-opacity rtl:translate-x-1/2",
				className,
			)}
			render={<Button variant={variant} size={size} />}
			onClick={(event) => {
				log.leaveAnchor();
				onClick?.(event);
			}}
			{...props}
		>
			{children ?? (
				<>
					<ArrowDownIcon />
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
	MessageScrollerStart,
	MessageScrollerButton,
	useMessageScroller,
};
