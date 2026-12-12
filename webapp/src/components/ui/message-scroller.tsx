// A message list on UI SDK's scroll area: it follows the reader's own scrolling, the end button and the
// edge state come from the area, and `message-scroller-engine.ts` places the view on a row.
import {
	createScrollAreaController,
	ScrollArea,
	ScrollAreaContent,
	ScrollAreaScrollToEnd,
	ScrollAreaViewport,
} from "@ui-sdk/react/scroll-area";
import { cn } from "cn";
import { ArrowDownIcon } from "lucide-react";
import {
	type ComponentProps,
	createContext,
	type ReactNode,
	use,
	useLayoutEffect,
	useState,
	useSyncExternalStore,
} from "react";

import { Button } from "@/components/ui/button";

import { createMessageScroller, type MessageScrollerEngine } from "./message-scroller-engine";

const EngineContext = createContext<{
	engine: MessageScrollerEngine;
	controller: ReturnType<typeof createScrollAreaController>;
} | null>(null);

function useScroller() {
	const scroller = use(EngineContext);
	if (scroller === null) {
		throw new Error("A message scroller part needs a MessageScrollerProvider around it.");
	}
	return scroller;
}

/** The keys that scroll a viewport, and so let go of the row the view holds. */
const SCROLL_KEYS = new Set(["ArrowDown", "ArrowUp", "End", "Home", "PageDown", "PageUp", " "]);

function MessageScrollerProvider({
	anchorPeek = 64,
	children,
}: {
	/** How much of the row above an anchor stays in view when the anchor scrolls near the top. */
	anchorPeek?: number;
	children: ReactNode;
}) {
	const [controller] = useState(createScrollAreaController);
	const [engine] = useState(() => createMessageScroller({ peek: anchorPeek, controller }));
	// The parts attach their elements first. Rows that mounted with the scroller place the opening view
	// here, before the first paint.
	useLayoutEffect(() => {
		engine.contentChanged();
	}, [engine]);
	return <EngineContext value={{ engine, controller }}>{children}</EngineContext>;
}

function MessageScroller({
	className,
	...props
}: Omit<ComponentProps<typeof ScrollArea>, "className" | "controller" | "stickToEnd"> & {
	className?: string;
}) {
	const { controller } = useScroller();
	return (
		<ScrollArea
			controller={controller}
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
	onWheel,
	onTouchMove,
	onKeyDown,
	onScroll,
	...props
}: Omit<ComponentProps<typeof ScrollAreaViewport>, "className"> & { className?: string }) {
	const { engine } = useScroller();
	const { attachViewport } = engine;
	return (
		<ScrollAreaViewport
			ref={attachViewport}
			role="region"
			className={cn(
				"size-full min-h-0 min-w-0 scroll-fade-b scrollbar-thin scrollbar-gutter-stable overflow-y-auto overscroll-contain contain-content",
				className,
			)}
			onWheel={(event) => {
				engine.release();
				onWheel?.(event);
			}}
			onTouchMove={(event) => {
				engine.release();
				onTouchMove?.(event);
			}}
			onKeyDown={(event) => {
				if (SCROLL_KEYS.has(event.key)) {
					engine.release();
				}
				onKeyDown?.(event);
			}}
			onScroll={(event) => {
				engine.scrolled();
				onScroll?.(event);
			}}
			{...props}
		>
			<ScrollAreaContent>{children}</ScrollAreaContent>
		</ScrollAreaViewport>
	);
}

/** The log of rows. Its last child is the spacer that the view uses to place an anchor near the top. */
function MessageScrollerContent({ className, children, ...props }: ComponentProps<"div">) {
	const { engine } = useScroller();
	const { attachContent, attachSpacer } = engine;
	return (
		<div
			ref={attachContent}
			role="log"
			aria-relevant="additions"
			data-slot="message-scroller-content"
			className={cn("flex h-max min-h-full flex-col gap-6", className)}
			{...props}
		>
			{children}
			<div ref={attachSpacer} aria-hidden="true" hidden data-message-scroller-spacer="" />
		</div>
	);
}

function MessageScrollerItem({
	className,
	messageId,
	scrollAnchor = false,
	...props
}: ComponentProps<"div"> & {
	messageId: string;
	/** A row that scrolls near the top as it appears, and where the view opens. */
	scrollAnchor?: boolean;
}) {
	const { engine } = useScroller();
	return (
		<div
			data-slot="message-scroller-item"
			data-message-id={messageId}
			data-scroll-anchor={scrollAnchor ? "" : undefined}
			className={cn(
				"min-w-0 shrink-0 [contain-intrinsic-size:auto_10rem] [content-visibility:auto]",
				className,
			)}
			{...props}
			ref={(element) => (element === null ? undefined : engine.registerMessage(messageId, element))}
		/>
	);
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
	const { engine } = useScroller();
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
				engine.leaveAnchor();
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

/** `scrollToEnd` and `scrollToMessage`. */
function useMessageScroller() {
	return useScroller().engine;
}

/** Whether rows reach below the view, read a frame after the view or the rows change. */
function useMessageScrollerScrollable() {
	const { scrollable } = useScroller().engine;
	return useSyncExternalStore(scrollable.subscribe, scrollable.get, scrollable.get);
}

/** The ids of the messages in view, top to bottom. */
function useMessageScrollerVisibility() {
	const { visibility } = useScroller().engine;
	return {
		visibleMessageIds: useSyncExternalStore(visibility.subscribe, visibility.get, visibility.get),
	};
}

export {
	MessageScrollerProvider,
	MessageScroller,
	MessageScrollerViewport,
	MessageScrollerContent,
	MessageScrollerItem,
	MessageScrollerButton,
	useMessageScroller,
	useMessageScrollerScrollable,
	useMessageScrollerVisibility,
};
