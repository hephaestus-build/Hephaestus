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
import { cva, type VariantProps } from "class-variance-authority";
import { type ComponentProps, createContext, type ReactNode, useContext, useState } from "react";

import { cn } from "cn";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/*
 * Deliberate choices:
 *
 * 1. `DrawerContent` takes `size`: `default` is the standard width, `detail` a panel that replaces a
 *    page, `panel` a fixed tool column beside one. Each owns its width and `--peek`.
 * 2. `DrawerContent` takes `dimWhenNested`, documented at its definition.
 * 3. `DrawerBody`, the scrollable middle, keyboard-focusable so a submitting form's disabled
 *    controls do not strand the overflow. `DrawerHeader` and `DrawerFooter` are sized for it: the
 *    footer is bordered and reverses to a row at `sm`, and neither centres on the y axis.
 * 4. The motion of `webapp/DESIGN.md` § Motion: UI SDK moves the panel on a spring, tuned here to
 *    never overshoot and to settle in about the 280 ms a side panel takes. Under reduced motion it
 *    fades instead of travelling.
 * 5. `covered`: a level with another level over it steps back by its `--peek`, so a column of it
 *    stays readable beside the level over it, and dims a little.
 * 6. The backdrop dims (`bg-scrim`: 25% black in light mode, 50% in dark) and never blurs.
 * 7. The panel is `surface-raised bg-background`, not `bg-popover`: the utility repaints the page and
 *    card colours inside the panel, so dark mode lifts the whole level, and a covered level recedes.
 * 8. `DrawerFooter` takes `tone`: `band` lays the footer on the `bg-sidebar` ground, for a footer
 *    whose one action leads off the drawer (`PracticeFocusFooter`).
 * 9. `DrawerBody` is a region named by the level's `DrawerTitle`, so the Tab stop of 3. says where
 *    the reader is. `DrawerTitle` registers its id with its `DrawerContent`.
 */
interface DrawerContextProps {
	modal: ComponentProps<typeof DrawerPrimitive>["modal"];
	showSwipeHandle: boolean;
}

const DrawerContext = createContext<DrawerContextProps>({ modal: true, showSwipeHandle: false });

/** The edge a panel swipes away to, which is the edge it comes from. */
const SIDES = { down: "bottom", up: "top", left: "left", right: "right" } as const;

/** Critically damped, so a panel never overshoots, and about as quick as `--drawer-enter`. */
const PHYSICS = { response: 0.3, dampingRatio: 1 };

/**
 * **Use it** to inspect details or use a tool while keeping the page in view.
 * **Not for** a short task that needs full attention. Use Dialog. Give a destination its own route.
 *
 * Do: keep a visible close action and put long content in DrawerBody.
 * Don't: rely on a swipe as the only way back.
 *
 * [APG modal dialog](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/) · [UI SDK](https://ui-sdk.dev/docs/components/drawer)
 */
function Drawer({
	modal = true,
	showSwipeHandle = false,
	swipeDirection = "down",
	...props
}: Omit<ComponentProps<typeof DrawerPrimitive>, "side"> & {
	showSwipeHandle?: boolean;
	swipeDirection?: keyof typeof SIDES;
}) {
	return (
		<DrawerContext value={{ modal, showSwipeHandle }}>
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

/** The `detail` preset's classes, documented at the variant. */
const DETAIL_PANEL =
	"will-change-auto [--peek:6rem] data-[side=left]:w-full data-[side=right]:w-full data-[side=left]:sm:w-[round(min(60rem,92vw),1px)] data-[side=right]:sm:w-[round(min(60rem,92vw),1px)] data-[side=left]:xl:w-[round(75vw,1px)] data-[side=right]:xl:w-[round(75vw,1px)]";

const drawerContentVariants = cva("", {
	variants: {
		size: {
			default:
				"[--peek:1rem] data-[side=left]:w-3/4 data-[side=right]:w-3/4 data-[side=left]:sm:w-96 data-[side=right]:sm:w-96",
			/**
			 * A panel that replaces a page, so it has to hold what that page held: every level of every
			 * detail stack, one width for all of them, so a level over another always covers it to the
			 * same depth and leaves the same `--peek` of it showing. Full width below `sm`, where a
			 * partial cover is unreadable; 60rem from `sm`, 75vw from `xl`.
			 *
			 * Both widths are rounded to a whole pixel, and `will-change-auto` replaces any
			 * `will-change-transform`: at these widths the panel edge is rarely on a whole pixel, and a
			 * panel kept on a GPU layer at rest rasterises its text soft.
			 */
			detail: DETAIL_PANEL,
			/** A tool beside the page rather than a page over it: one fixed column, the page keeps the rest. */
			panel:
				"[--peek:1rem] data-[side=left]:w-full data-[side=right]:w-full data-[side=left]:sm:w-[28rem] data-[side=right]:sm:w-[28rem]",
		},
	},
	defaultVariants: { size: "default" },
});

/** The id of the level's title, once one is mounted, so the body can take it as its name. */
const DrawerTitleContext = createContext<{
	titleId: string | undefined;
	setTitleId: (id: string | undefined) => void;
} | null>(null);

/* A covered bottom sheet shows only a sliver. Keep the exposed column of a wide side panel readable with dimWhenNested={false}. */
/** Holds the panel and determines how much of a covered level stays visible. */
function DrawerContent({
	className,
	children,
	dimWhenNested = true,
	covered = false,
	size,
	...props
}: Omit<Styled<ComponentProps<typeof DrawerContentPrimitive>>, "children"> &
	VariantProps<typeof drawerContentVariants> & {
		dimWhenNested?: boolean;
		/** Whether another level is open over this one. */
		covered?: boolean;
		children?: ReactNode;
	}) {
	const { modal, showSwipeHandle } = useContext(DrawerContext);
	const [titleId, setTitleId] = useState<string>();

	return (
		<>
			{modal === true && (
				// Dimmed but never blurred. A side panel earns its place over a page transition because
				// the page behind stays legible; blurring it removes the only advantage. The outermost
				// level dims the page once: a nested level renders inside the one under it, and its
				// backdrop only takes the press.
				<DrawerBackdrop className="fixed inset-0 bg-scrim select-none in-data-[slot=drawer-content]:bg-transparent" />
			)}
			<DrawerContentPrimitive
				data-covered={covered ? "" : undefined}
				className={cn(
					"group/drawer-popup flex max-h-dvh min-h-0 flex-col overflow-hidden overscroll-contain bg-background text-popover-foreground surface-raised select-text",
					// A covered level steps back by its peek and dims a little. `transform`, not Tailwind's
					// `translate-x-*`: UI SDK moves the panel with an inline `translate`, which would win.
					"transition-[transform,filter] duration-(--drawer-enter) ease-enter [--drawer-enter:280ms] data-covered:[transform:translateX(calc(var(--peek)*-1))] data-covered:brightness-95 motion-reduce:[--peek:0px]",
					"data-[side=bottom]:max-h-[calc(100dvh-6rem)] data-[side=bottom]:rounded-t-xl data-[side=bottom]:border-t data-[side=top]:rounded-b-xl data-[side=top]:border-b",
					"data-[side=left]:h-dvh data-[side=left]:rounded-r-xl data-[side=left]:border-r data-[side=right]:h-dvh data-[side=right]:rounded-l-xl data-[side=right]:border-l",
					drawerContentVariants({ size }),
					className,
				)}
				{...props}
			>
				{showSwipeHandle && (
					<DrawerHandle
						aria-label="Resize"
						className="relative z-10 flex h-5 shrink-0 cursor-grab items-center justify-center before:h-1 before:w-10 before:rounded-full before:bg-border"
					/>
				)}
				<div
					className={cn(
						"flex min-h-0 flex-1 flex-col overflow-hidden rounded-[inherit] transition-opacity",
						dimWhenNested && covered && "opacity-0",
					)}
				>
					<DrawerTitleContext value={{ titleId, setTitleId }}>{children}</DrawerTitleContext>
				</div>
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
			className={cn("flex shrink-0 flex-col gap-1 px-6 pt-5 pb-4", className)}
			{...props}
		/>
	);
}

/*
 * The scrollable middle of a drawer. `min-h-0` is load-bearing — a flex item's automatic minimum
 * size is its content, so without it the body refuses to shrink and the panel overflows.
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
			className={cn("min-h-0 flex-1 overflow-y-auto overscroll-contain px-6 pb-6", className)}
			// A form disables every control while it submits, and then nothing in here is focusable —
			// but the panel's overflow still has to be readable to the end. Same call as `ui/table`.
			tabIndex={tabIndex}
			{...props}
		/>
	);
}

const drawerFooterVariants = cva(
	"mt-auto flex shrink-0 flex-col-reverse gap-2 border-t px-6 py-4 sm:flex-row sm:justify-end",
	{
		variants: {
			// `band`: a gray ground, for a footer whose one action leads off the drawer and must be seen.
			tone: { default: "", band: "bg-sidebar" },
		},
		defaultVariants: { tone: "default" },
	},
);

/** Keeps actions in reach below the body. */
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
	return (
		<DrawerTitlePrimitive
			// UI SDK owns the title's id, which also names the panel; the body reads it from here.
			ref={(title) => {
				setTitleId?.(title?.id);
				return () => setTitleId?.(undefined);
			}}
			className={cn(
				"text-foreground",
				size === "lg" ? "type-display text-2xl break-words" : "text-base font-medium",
				className,
			)}
			{...props}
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
			className={cn("text-sm text-muted-foreground", className)}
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
