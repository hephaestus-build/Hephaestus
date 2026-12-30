import {
	DrawerBackdrop,
	DrawerClose as DrawerClosePrimitive,
	DrawerContent as DrawerContentPrimitive,
	DrawerDescription as DrawerDescriptionPrimitive,
	DrawerHandle,
	Drawer as DrawerPrimitive,
	DrawerTitle as DrawerTitlePrimitive,
	DrawerTrigger as DrawerTriggerPrimitive,
} from "@ui-sdk/react/drawer";
import { mergeProps } from "@ui-sdk/react/primitive";
import { cva, type VariantProps } from "class-variance-authority";
import { type ComponentProps, createContext, type ReactNode, useContext, useState } from "react";

import { cn } from "cn";
import { SCROLL_EDGES } from "@/components/ui/scroll-edges";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

interface DrawerContextProps {
	modal: ComponentProps<typeof DrawerPrimitive>["modal"];
	showSwipeHandle: boolean;
	resizable: boolean;
	direction: keyof typeof SIDES;
}

const DrawerContext = createContext<DrawerContextProps>({
	modal: true,
	showSwipeHandle: false,
	resizable: false,
	direction: "down",
});

/** The edge a panel swipes away to, which is the edge it comes from. */
const SIDES = { down: "bottom", up: "top", left: "left", right: "right" } as const;

// The panel ends at its attached edge. Rubber-banding past the last stop exposes the page.
const PHYSICS = { response: 0.3, dampingRatio: 1, rubberBand: 0 };

/**
 * **Use it** to inspect details or use a tool while keeping the page in view.
 * **Not for** a short task that needs full attention. Use Dialog. Give a destination its own route.
 *
 * Put the close action in DrawerHeader. Add DrawerFooter only for persistent actions.
 * Use DetailDrawerStack for linked levels, as in the Practice profile.
 * Don't: rely on a swipe as the only way back.
 *
 * [APG modal dialog](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/) · [UI SDK](https://ui-sdk.dev/docs/react/components/drawer)
 */
function Drawer({
	modal = true,
	showSwipeHandle = false,
	swipeDirection = "down",
	...props
}: Omit<ComponentProps<typeof DrawerPrimitive>, "side"> & {
	/** Show a grip at the exposed edge. With multiple snap points it also resizes by keyboard. */
	showSwipeHandle?: boolean;
	swipeDirection?: keyof typeof SIDES;
}) {
	return (
		<DrawerContext
			value={{
				modal,
				showSwipeHandle,
				direction: swipeDirection,
				resizable: (props.snapPoints?.length ?? 0) > 1,
			}}
		>
			<DrawerPrimitive modal={modal} side={SIDES[swipeDirection]} physics={PHYSICS} {...props} />
		</DrawerContext>
	);
}

/** Opens the drawer and receives focus when it closes. */
function DrawerTrigger(props: ComponentProps<typeof DrawerTriggerPrimitive>) {
	return <DrawerTriggerPrimitive {...props} />;
}

/** Closes the current level. */
function DrawerClose(props: ComponentProps<typeof DrawerClosePrimitive>) {
	return <DrawerClosePrimitive {...props} />;
}

// Leave room for three exposed levels and a way to dismiss the stack from the page.
// Round to device-independent pixels so text stays sharp on a panel at rest.
const drawerContentVariants = cva("", {
	variants: {
		size: {
			default:
				"data-[side=left]:w-full data-[side=left]:max-w-sm data-[side=right]:w-full data-[side=right]:max-w-sm",
			detail: [
				"will-change-auto [--peek:0px] sm:[--peek:clamp(1.5rem,round(down,calc((100vw_-_100%_-_2rem)/3),1px),6rem)]",
				"data-[side=left]:w-full data-[side=right]:w-full data-[side=left]:sm:w-[min(60rem,calc(100vw-6.5rem))] data-[side=right]:sm:w-[min(60rem,calc(100vw-6.5rem))] data-[side=left]:xl:w-[round(75vw,1px)] data-[side=right]:xl:w-[round(75vw,1px)]",
				// The SDK drives the fractional stack depth through the same spring as the front panel.
				// A URL change can remove a level without an exit. Cap the last sample at the mounted depth.
				"[--offset:calc(var(--peek)*min(var(--drawer-stack,0),var(--levels-above,var(--drawer-stack,0))))] data-[side=left]:[transform:translateX(var(--offset))] data-[side=right]:[transform:translateX(calc(-1*var(--offset)))]",
			],
			// The app's navigation on a phone: flush with the edge, and the page beside it stays in sight.
			navigation:
				"data-[side=left]:w-[min(18rem,calc(100vw-3.5rem))] data-[side=right]:w-[min(18rem,calc(100vw-3.5rem))] sm:my-0 sm:rounded-none sm:border-0 data-[side=left]:sm:ml-0 data-[side=left]:sm:h-dvh data-[side=right]:sm:mr-0 data-[side=right]:sm:h-dvh",
			panel:
				"data-[side=left]:w-full data-[side=right]:w-full data-[side=left]:sm:w-[28rem] data-[side=right]:sm:w-[28rem]",
		},
	},
	defaultVariants: { size: "default" },
});

const drawerGrip = cva(
	"absolute z-10 flex touch-none items-center justify-center rounded-full before:rounded-full before:bg-control-edge",
	{
		variants: {
			direction: {
				down: "top-0 left-1/2 h-6 w-20 -translate-x-1/2 before:h-1 before:w-12",
				up: "bottom-0 left-1/2 h-6 w-20 -translate-x-1/2 before:h-1 before:w-12",
				left: "top-1/2 right-0 h-20 w-6 -translate-y-1/2 before:h-12 before:w-1",
				right: "top-1/2 left-0 h-20 w-6 -translate-y-1/2 before:h-12 before:w-1",
			},
		},
	},
);

/** The id of the level's title, once one is mounted, so the body can take it as its name. */
const DrawerTitleContext = createContext<{
	titleId: string | undefined;
	setTitleId: (id: string | undefined) => void;
} | null>(null);

/** Use detail for a stack, panel for a tool column and the default for a short task. */
function DrawerContent({
	className,
	children,
	size,
	...props
}: Omit<Styled<ComponentProps<typeof DrawerContentPrimitive>>, "children"> &
	VariantProps<typeof drawerContentVariants> & { children?: ReactNode }) {
	const { modal, showSwipeHandle, resizable, direction } = useContext(DrawerContext);
	const [titleId, setTitleId] = useState<string>();

	return (
		<>
			{modal === true && (
				// Dim the page once. Nested backdrops only catch outside presses.
				<DrawerBackdrop className="fixed inset-0 bg-scrim select-none in-data-[slot=drawer-content]:bg-transparent" />
			)}
			<DrawerContentPrimitive
				className={cn(
					"group/drawer relative flex max-h-dvh min-h-0 flex-col overflow-hidden overscroll-contain bg-background text-sm text-popover-foreground shadow-lg surface-raised select-text focus-visible:outline-hidden",
					"transition-[filter] duration-200 ease-enter after:pointer-events-none after:absolute after:inset-0 after:bg-background/50 after:opacity-0 after:transition-opacity data-covered:brightness-95 data-covered:after:opacity-100 motion-reduce:transition-none motion-reduce:after:transition-none",
					showSwipeHandle &&
						"data-[side=bottom]:pt-3 data-[side=left]:pr-3 data-[side=right]:pl-3 data-[side=top]:pb-3",
					"data-[side=bottom]:mx-auto data-[side=bottom]:max-h-[calc(100dvh-2rem)] data-[side=bottom]:w-full data-[side=bottom]:max-w-2xl data-[side=bottom]:rounded-t-xl data-[side=bottom]:border-t data-[side=top]:mx-auto data-[side=top]:max-h-[calc(100dvh-2rem)] data-[side=top]:w-full data-[side=top]:max-w-2xl data-[side=top]:rounded-b-xl data-[side=top]:border-b data-[side=bottom]:sm:w-[calc(100%-1rem)] data-[side=top]:sm:w-[calc(100%-1rem)]",
					"data-[side=bottom]:pb-(--safe-bottom) data-[side=left]:h-dvh data-[side=left]:pt-(--safe-top) data-[side=left]:pb-(--safe-bottom) data-[side=left]:pl-(--safe-left) data-[side=right]:h-dvh data-[side=right]:pt-(--safe-top) data-[side=right]:pr-(--safe-right) data-[side=right]:pb-(--safe-bottom) data-[side=top]:pt-(--safe-top) sm:my-2 sm:rounded-2xl sm:border data-[side=left]:sm:ml-2 data-[side=left]:sm:h-[calc(100dvh-1rem)] data-[side=right]:sm:mr-2 data-[side=right]:sm:h-[calc(100dvh-1rem)]",
					// The regions read their padding from here, so one class on a region replaces it at every width.
					"[--drawer-inset:--spacing(4)] [--drawer-top:--spacing(4)] sm:[--drawer-inset:--spacing(6)] sm:[--drawer-top:--spacing(5)]",
					drawerContentVariants({ size }),
					className,
				)}
				{...props}
			>
				{showSwipeHandle &&
					(resizable ? (
						<DrawerHandle
							aria-label="Resize"
							className={cn(
								drawerGrip({ direction }),
								"cursor-grab outline-none before:transition-colors hover:before:bg-foreground focus-visible:before:bg-ring focus-visible:before:ring-3 focus-visible:before:ring-focus-halo active:cursor-grabbing active:before:bg-ring",
							)}
						/>
					) : (
						<div aria-hidden className={cn(drawerGrip({ direction }), "pointer-events-none")} />
					))}
				<DrawerTitleContext value={{ titleId, setTitleId }}>{children}</DrawerTitleContext>
			</DrawerContentPrimitive>
		</>
	);
}

/** Keeps the title and description above the scrolling body. */
function DrawerHeader({ className, ...props }: ComponentProps<"div">) {
	return (
		// `shrink-0`: `DrawerBody` is `flex-1` off a zero basis, so the header is what would be squashed.
		<div
			data-slot="drawer-header"
			className={cn(
				"@container/drawer-heading flex shrink-0 flex-col gap-1 px-(--drawer-inset) pt-(--drawer-top) pb-4",
				className,
			)}
			{...props}
		/>
	);
}

/*
 * The scrollable middle of a drawer. `min-h-0` is load-bearing — a flex item's automatic minimum
 * size is its content, so without it the body refuses to shrink and the panel overflows.
 *
 * `*:shrink-0` is load-bearing too. A caller may make the body a flex column to space its blocks.
 * The automatic minimum size of a block that hides its overflow is zero, so in a body taller than
 * the window that block would shrink in place of the body scrolling. A child that fills the body
 * with `flex-1` and scrolls itself does not need to shrink: it grows from zero.
 */
/** Provides a keyboard-accessible scroll region named by the title. */
function DrawerBody({ className, tabIndex = 0, ...props }: ComponentProps<"div">) {
	const titleId = useContext(DrawerTitleContext)?.titleId;
	// Only a Tab stop needs a name. A body that its caller takes out of the Tab order, such as a
	// conversation that names its own landmark, would otherwise repeat that landmark.
	const named = titleId !== undefined && tabIndex >= 0;
	return (
		<div
			data-slot="drawer-body"
			role={named ? "region" : undefined}
			aria-labelledby={named ? titleId : undefined}
			className={cn(
				SCROLL_EDGES,
				"min-h-0 flex-1 overflow-y-auto overscroll-contain px-(--drawer-inset) pt-1 pb-(--drawer-inset) *:shrink-0 group-data-[driver=scroll-snap]/drawer:overscroll-auto focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
				className,
			)}
			// A form disables every control while it submits, and then nothing in here is focusable —
			// but the panel's overflow still has to be readable to the end. Same call as `ui/table`.
			tabIndex={tabIndex}
			{...props}
		/>
	);
}

const drawerFooterVariants = cva(
	"mt-auto flex shrink-0 flex-col-reverse gap-2 border-t px-(--drawer-inset) py-4 sm:flex-row sm:justify-end",
	{
		variants: {
			// `band`: a gray ground, for a footer whose one action leads off the drawer and must be seen.
			tone: { default: "", band: "bg-sidebar" },
		},
		defaultVariants: { tone: "default" },
	},
);

/** Keeps actions in reach below the body. Omit it when the header alone handles dismissal. */
function DrawerFooter({
	className,
	tone,
	...props
}: ComponentProps<"div"> & VariantProps<typeof drawerFooterVariants>) {
	return (
		// Bordered, unlike the header: body content scrolls under it.
		<div
			data-slot="drawer-footer"
			className={cn(drawerFooterVariants({ tone }), className)}
			{...props}
		/>
	);
}

/** Names the panel and its scrollable body. */
function DrawerTitle({
	className,
	size = "default",
	...props
}: Styled<ComponentProps<typeof DrawerTitlePrimitive>> & {
	/** `lg` names a record's level, as an `h1` names a page. */
	size?: "default" | "lg";
}) {
	const setTitleId = useContext(DrawerTitleContext)?.setTitleId;
	// The body takes its accessible name from the id UI SDK assigns to the title.
	function registerTitle(title: HTMLElement | null) {
		setTitleId?.(title?.id);
		return () => setTitleId?.(undefined);
	}
	return (
		<DrawerTitlePrimitive
			{...mergeProps({ ref: registerTitle }, props)}
			className={cn(
				"text-foreground",
				size === "lg"
					? "text-lg type-display wrap-anywhere @md/drawer-heading:text-xl"
					: "text-base font-semibold wrap-anywhere",
				className,
			)}
		/>
	);
}

/** Describes the panel to readers and screen readers. */
function DrawerDescription({
	className,
	...props
}: Styled<ComponentProps<typeof DrawerDescriptionPrimitive>>) {
	return (
		<DrawerDescriptionPrimitive
			className={cn("text-sm wrap-anywhere text-muted-foreground", className)}
			{...props}
		/>
	);
}

export {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerContent,
	DrawerDescription,
	DrawerFooter,
	DrawerHeader,
	DrawerTitle,
	DrawerTrigger,
};
