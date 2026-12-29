import {
	DialogBackdrop,
	DialogClose,
	DialogContent,
	DialogDescription,
	Dialog as DialogPrimitive,
	DialogTitle,
	DialogTrigger,
} from "@ui-sdk/react/dialog";
import { XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { SCROLL_EDGES } from "@/components/ui/scroll-edges";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * **Use it** to inspect a single record beside the page. Put long content in SheetBody so the title and actions stay in reach.
 * **Not for** a panel that people drag between positions. Use Drawer.
 *
 * **Do** give the panel a title and an obvious way to close it.
 * **Don't** hide the close button without providing another close action.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/dialog) · [ARIA pattern](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/)
 */
function Sheet(props: React.ComponentProps<typeof DialogPrimitive>) {
	return <DialogPrimitive {...props} />;
}

/** Opens the panel and regains focus when the panel closes. */
function SheetTrigger(props: React.ComponentProps<typeof DialogTrigger>) {
	return <DialogTrigger {...props} />;
}

/** Dismisses the panel from a caller-supplied action. */
function SheetClose(props: React.ComponentProps<typeof DialogClose>) {
	return <DialogClose {...props} />;
}

/**
 * Enters over 280 ms and leaves over 200 ms (`webapp/DESIGN.md` § Motion). The panel slides 2.5rem
 * from its side as it fades, and only fades under reduced motion.
 */
const SHEET_MOTION = {
	backdrop:
		"transition-opacity duration-200 ease-exit data-open:duration-280 data-open:ease-enter data-ending-style:opacity-0 data-starting-style:opacity-0",
	panel:
		"transition-[opacity,translate] duration-200 ease-exit data-open:duration-280 data-open:ease-enter data-ending-style:opacity-0 data-starting-style:opacity-0 motion-safe:data-[side=bottom]:data-ending-style:translate-y-10 motion-safe:data-[side=bottom]:data-starting-style:translate-y-10 motion-safe:data-[side=left]:data-ending-style:-translate-x-10 motion-safe:data-[side=left]:data-starting-style:-translate-x-10 motion-safe:data-[side=right]:data-ending-style:translate-x-10 motion-safe:data-[side=right]:data-starting-style:translate-x-10 motion-safe:data-[side=top]:data-ending-style:-translate-y-10 motion-safe:data-[side=top]:data-starting-style:-translate-y-10",
} as const;

const sheetSides = {
	left: "inset-y-0 left-0 h-dvh w-full pt-(--safe-top) pb-(--safe-bottom) pl-(--safe-left) sm:max-w-sm sm:border-r",
	right:
		"inset-y-0 right-0 h-dvh w-full pt-(--safe-top) pr-(--safe-right) pb-(--safe-bottom) sm:max-w-sm sm:border-l",
	top: "inset-x-0 top-0 border-b pt-(--safe-top)",
	bottom: "inset-x-0 bottom-0 border-t pb-(--safe-bottom)",
};

/** Positions the panel at the chosen edge and supplies a close button by default. */
function SheetContent({
	className,
	children,
	side = "right",
	showCloseButton = true,
	...props
}: Omit<Styled<React.ComponentProps<typeof DialogContent>>, "children"> & {
	children?: React.ReactNode;
	side?: keyof typeof sheetSides;
	showCloseButton?: boolean;
}) {
	return (
		<>
			<DialogBackdrop className={cn("fixed inset-0 z-50 bg-scrim", SHEET_MOTION.backdrop)} />
			<DialogContent
				data-side={side}
				initialFocus={showCloseButton ? "content" : "auto"}
				className={cn(
					"fixed z-50 flex max-h-dvh min-w-0 flex-col overflow-y-auto overscroll-contain bg-background bg-clip-padding text-sm text-popover-foreground shadow-lg surface-raised [--sheet-inset:--spacing(4)] focus-visible:outline-hidden sm:[--sheet-inset:--spacing(6)]",
					sheetSides[side],
					SHEET_MOTION.panel,
					showCloseButton && "[&>[data-slot=sheet-header]]:pe-12",
					className,
				)}
				{...props}
			>
				{children}
				{showCloseButton && (
					<DialogClose
						render={
							<Button
								variant="ghost"
								className={cn(
									"absolute end-[calc(var(--sheet-inset)-0.5rem)] top-[calc(var(--sheet-inset)-0.25rem)]",
									side !== "bottom" && "top-[calc(var(--sheet-inset)-0.25rem+var(--safe-top))]",
								)}
								size="icon-sm"
							/>
						}
					>
						<XIcon />
						<span className="sr-only">Close</span>
					</DialogClose>
				)}
			</DialogContent>
		</>
	);
}

/** Groups the title and description. */
function SheetHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sheet-header"
			className={cn(
				"flex shrink-0 flex-col gap-1.5 px-(--sheet-inset) pt-(--sheet-inset) pb-4",
				className,
			)}
			{...props}
		/>
	);
}

/** Keeps a long record keyboard-scrollable between the title and actions. Name the region for its contents. */
function SheetBody({
	className,
	tabIndex = 0,
	...props
}: React.ComponentProps<"div"> & { "aria-label": string }) {
	return (
		<div
			data-slot="sheet-body"
			role="region"
			tabIndex={tabIndex}
			className={cn(
				SCROLL_EDGES,
				"min-h-12 flex-1 overflow-y-auto overscroll-contain px-(--sheet-inset) pt-1 pb-(--sheet-inset) wrap-anywhere focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
				className,
			)}
			{...props}
		/>
	);
}

/** Groups actions at the end of the panel. */
function SheetFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sheet-footer"
			className={cn("mt-auto flex shrink-0 flex-col gap-2 px-(--sheet-inset) py-4", className)}
			{...props}
		/>
	);
}

/** Gives the dialog its accessible name. */
function SheetTitle({ className, ...props }: Styled<React.ComponentProps<typeof DialogTitle>>) {
	return (
		<DialogTitle
			className={cn("text-base font-semibold wrap-anywhere text-foreground", className)}
			{...props}
		/>
	);
}

/** Explains the purpose of the panel. */
function SheetDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof DialogDescription>>) {
	return (
		<DialogDescription
			className={cn("text-sm wrap-anywhere text-muted-foreground", className)}
			{...props}
		/>
	);
}

export {
	Sheet,
	SheetBody,
	SheetClose,
	SheetContent,
	SheetDescription,
	SheetFooter,
	SheetHeader,
	SheetTitle,
	SheetTrigger,
};
