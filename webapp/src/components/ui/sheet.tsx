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

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

function Sheet(props: React.ComponentProps<typeof DialogPrimitive>) {
	return <DialogPrimitive {...props} />;
}

function SheetTrigger(props: React.ComponentProps<typeof DialogTrigger>) {
	return <DialogTrigger {...props} />;
}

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

/**
 * ⚠️ Diverges from the shadcn registry:
 *
 * 1. The registry blurs the page behind a sheet; here the backdrop is the detail drawer's own,
 *    `bg-scrim` and never blurred (`ui/drawer.tsx`, point 6). A sheet is a side panel like a detail
 *    level, and the page beside it stays as readable as it does beside one.
 * 2. The panel takes the side panel timings of `webapp/DESIGN.md` § Motion, not `ease-in-out`.
 */
function SheetContent({
	className,
	children,
	side = "right",
	showCloseButton = true,
	...props
}: Omit<Styled<React.ComponentProps<typeof DialogContent>>, "children"> & {
	children?: React.ReactNode;
	side?: "top" | "right" | "bottom" | "left";
	showCloseButton?: boolean;
}) {
	return (
		<>
			<DialogBackdrop className={cn("fixed inset-0 z-50 bg-scrim", SHEET_MOTION.backdrop)} />
			<DialogContent
				data-side={side}
				className={cn(
					"fixed z-50 flex flex-col gap-4 bg-background bg-clip-padding text-sm shadow-lg data-[side=bottom]:inset-x-0 data-[side=bottom]:bottom-0 data-[side=bottom]:h-auto data-[side=bottom]:border-t data-[side=left]:inset-y-0 data-[side=left]:left-0 data-[side=left]:h-full data-[side=left]:w-3/4 data-[side=left]:border-r data-[side=right]:inset-y-0 data-[side=right]:right-0 data-[side=right]:h-full data-[side=right]:w-3/4 data-[side=right]:border-l data-[side=top]:inset-x-0 data-[side=top]:top-0 data-[side=top]:h-auto data-[side=top]:border-b data-[side=left]:sm:max-w-sm data-[side=right]:sm:max-w-sm",
					SHEET_MOTION.panel,
					className,
				)}
				{...props}
			>
				{children}
				{showCloseButton && (
					<DialogClose
						render={<Button variant="ghost" className="absolute top-3 right-3" size="icon-sm" />}
					>
						<XIcon />
						<span className="sr-only">Close</span>
					</DialogClose>
				)}
			</DialogContent>
		</>
	);
}

function SheetHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sheet-header"
			className={cn("flex flex-col gap-0.5 p-4", className)}
			{...props}
		/>
	);
}

function SheetFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sheet-footer"
			className={cn("mt-auto flex flex-col gap-2 p-4", className)}
			{...props}
		/>
	);
}

function SheetTitle({ className, ...props }: Styled<React.ComponentProps<typeof DialogTitle>>) {
	return (
		<DialogTitle className={cn("text-base font-medium text-foreground", className)} {...props} />
	);
}

function SheetDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof DialogDescription>>) {
	return (
		<DialogDescription className={cn("text-sm text-muted-foreground", className)} {...props} />
	);
}

export {
	Sheet,
	SheetClose,
	SheetContent,
	SheetDescription,
	SheetFooter,
	SheetHeader,
	SheetTitle,
	SheetTrigger,
};
