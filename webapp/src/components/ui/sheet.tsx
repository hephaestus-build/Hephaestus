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
import { PopupScope, usePopupContainer } from "@/components/ui/popup-container";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

function Sheet(props: React.ComponentProps<typeof DialogPrimitive>) {
	return <DialogPrimitive container={usePopupContainer()} {...props} />;
}

function SheetTrigger(props: React.ComponentProps<typeof DialogTrigger>) {
	return <DialogTrigger {...props} />;
}

function SheetClose(props: React.ComponentProps<typeof DialogClose>) {
	return <DialogClose {...props} />;
}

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
			<DialogBackdrop className="fixed inset-0 z-50 bg-scrim duration-100 data-ending-style:opacity-0 data-starting-style:opacity-0 data-open:animate-in data-open:fade-in-0 data-closed:animate-out data-closed:fade-out-0" />
			<DialogContent
				data-side={side}
				className={cn(
					"fixed z-50 flex flex-col gap-4 bg-background bg-clip-padding text-sm shadow-lg data-[side=bottom]:inset-x-0 data-[side=bottom]:bottom-0 data-[side=bottom]:h-auto data-[side=bottom]:border-t data-[side=left]:inset-y-0 data-[side=left]:left-0 data-[side=left]:h-full data-[side=left]:w-3/4 data-[side=left]:border-r data-[side=right]:inset-y-0 data-[side=right]:right-0 data-[side=right]:h-full data-[side=right]:w-3/4 data-[side=right]:border-l data-[side=top]:inset-x-0 data-[side=top]:top-0 data-[side=top]:h-auto data-[side=top]:border-b data-[side=left]:sm:max-w-sm data-[side=right]:sm:max-w-sm data-open:animate-in data-open:duration-280 data-open:ease-enter data-open:fade-in-0 data-[side=bottom]:data-open:slide-in-from-bottom-10 data-[side=left]:data-open:slide-in-from-left-10 data-[side=right]:data-open:slide-in-from-right-10 data-[side=top]:data-open:slide-in-from-top-10 data-closed:animate-out data-closed:duration-200 data-closed:ease-exit data-closed:fade-out-0 data-[side=bottom]:data-closed:slide-out-to-bottom-10 data-[side=left]:data-closed:slide-out-to-left-10 data-[side=right]:data-closed:slide-out-to-right-10 data-[side=top]:data-closed:slide-out-to-top-10",
					className,
				)}
				{...props}
			>
				<PopupScope>{children}</PopupScope>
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
