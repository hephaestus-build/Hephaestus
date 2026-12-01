import {
	DialogBackdrop,
	DialogClose as DialogClosePrimitive,
	DialogContent as DialogContentPrimitive,
	DialogDescription as DialogDescriptionPrimitive,
	Dialog as DialogPrimitive,
	DialogTitle as DialogTitlePrimitive,
	DialogTrigger as DialogTriggerPrimitive,
} from "@ui-sdk/react/dialog";
import { XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import { Button } from "@/components/ui/button";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * ⚠️ Diverges from the shadcn registry — `shadcn add dialog` drops the following; re-apply them.
 *
 * 1. `DialogContent` is height-bound and scrollable: upstream's popup is `fixed` with no
 *    `max-height`, and a fixed element taller than the viewport cannot be scrolled back into view
 *    (WCAG 2.2 SC 1.4.10).
 * 2. `DialogBody`, the opt-in scrollable middle, keyboard-focusable for the same reason as
 *    `DrawerBody`: a submitting form disables everything inside it.
 * 3. `DialogForm`, the `display: contents` form wrapper.
 * 4. `DialogContent` opens on the first field inside the body. The body is keyboard-focusable (2), so
 *    it is the first tab stop, and the default would land focus on an unnamed box instead of the
 *    field the reader came to fill in (WCAG 2.2 SC 2.4.3). UI SDK's default focus prefers an element
 *    marked `data-autofocus`, and a touch open still focuses the dialog itself, so no on-screen
 *    keyboard appears. A caller's own `initialFocus` wins.
 */
function Dialog(props: React.ComponentProps<typeof DialogPrimitive>) {
	return <DialogPrimitive {...props} />;
}

function DialogTrigger(props: React.ComponentProps<typeof DialogTriggerPrimitive>) {
	return <DialogTriggerPrimitive {...props} />;
}

function DialogClose(props: React.ComponentProps<typeof DialogClosePrimitive>) {
	return <DialogClosePrimitive {...props} />;
}

const FIRST_FIELD =
	"[data-slot=dialog-body] :is(input, textarea, select, [role=checkbox], [role=radio], [role=switch], [role=combobox]):not([disabled])";

/** Marks the first field for UI SDK's default focus, which runs after the content commits. */
function markFirstField(content: HTMLDivElement | null) {
	const field = content?.querySelector<HTMLElement>(FIRST_FIELD);
	if (field) {
		field.dataset.autofocus = "";
	}
}

/** `none` for a dialog the keyboard summons, such as the command palette, which appears at once. */
const DIALOG_MOTION = {
	default: {
		backdrop:
			"transition-opacity duration-150 ease-out data-ending-style:opacity-0 data-starting-style:opacity-0",
		content:
			"transition-[opacity,scale] duration-150 ease-out data-ending-style:opacity-0 data-starting-style:opacity-0 motion-safe:data-ending-style:scale-95 motion-safe:data-starting-style:scale-95",
	},
	none: { backdrop: "", content: "" },
} as const;

function DialogContent({
	className,
	children,
	showCloseButton = true,
	motion = "default",
	...props
}: Omit<Styled<React.ComponentProps<typeof DialogContentPrimitive>>, "children"> & {
	children?: React.ReactNode;
	showCloseButton?: boolean;
	motion?: keyof typeof DIALOG_MOTION;
}) {
	return (
		<>
			<DialogBackdrop
				className={cn(
					"fixed inset-0 isolate z-50 bg-black/10 supports-backdrop-filter:backdrop-blur-xs",
					DIALOG_MOTION[motion].backdrop,
				)}
			/>
			<DialogContentPrimitive
				ref={markFirstField}
				className={cn(
					"fixed top-1/2 left-1/2 z-50 grid w-full max-w-[calc(100%-2rem)] -translate-x-1/2 -translate-y-1/2 gap-4 rounded-xl bg-background p-4 text-sm ring-1 ring-foreground/10 outline-none sm:max-w-sm",
					DIALOG_MOTION[motion].content,
					// `svh`, not `dvh`: mobile browser chrome collapses while scrolling, and `dvh` would
					// resize the dialog under the user's finger.
					"max-h-[calc(100svh-2rem)] overflow-y-auto overscroll-contain",
					"has-data-[slot=dialog-body]:flex has-data-[slot=dialog-body]:flex-col has-data-[slot=dialog-body]:overflow-hidden",
					className,
				)}
				{...props}
			>
				{children}
				{showCloseButton && (
					<DialogClosePrimitive
						render={<Button variant="ghost" className="absolute top-2 right-2" size="icon-sm" />}
					>
						<XIcon />
						<span className="sr-only">Close</span>
					</DialogClosePrimitive>
				)}
			</DialogContentPrimitive>
		</>
	);
}

function DialogHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		// `shrink-0`: `DialogBody` is `flex-1` off a zero basis, so the header is what would be squashed.
		<div
			data-slot="dialog-header"
			className={cn("flex shrink-0 flex-col gap-2", className)}
			{...props}
		/>
	);
}

/**
 * The scrollable middle of a tall dialog; its presence switches {@link DialogContent} to "only the
 * body scrolls". `min-h-0` is load-bearing — a flex item's automatic minimum size is its content,
 * so without it the body refuses to shrink and the popup overflows again.
 */
function DialogBody({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="dialog-body"
			className={cn("-mx-4 min-h-0 flex-1 overflow-y-auto overscroll-contain px-4", className)}
			// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- The scroll region must stay keyboard-reachable when nothing inside it is.
			tabIndex={0}
			{...props}
		/>
	);
}

/**
 * `display: contents` keeps header, body and footer as {@link DialogContent}'s own flex children; a
 * form with a box of its own would defeat the pinned-header/scrolling-body column. `noValidate`
 * because these forms report their own errors: the browser's bubble announces nothing.
 */
function DialogForm({ className, ...props }: React.ComponentProps<"form">) {
	return <form className={cn("contents", className)} noValidate {...props} />;
}

function DialogFooter({
	className,
	showCloseButton = false,
	children,
	...props
}: React.ComponentProps<"div"> & {
	showCloseButton?: boolean;
}) {
	return (
		<div
			data-slot="dialog-footer"
			className={cn(
				"-mx-4 -mb-4 flex shrink-0 flex-col-reverse gap-2 rounded-b-xl border-t bg-muted/50 p-4 sm:flex-row sm:justify-end",
				className,
			)}
			{...props}
		>
			{children}
			{showCloseButton && (
				<DialogClosePrimitive render={<Button variant="outline" />}>Close</DialogClosePrimitive>
			)}
		</div>
	);
}

function DialogTitle({
	className,
	...props
}: Styled<React.ComponentProps<typeof DialogTitlePrimitive>>) {
	return (
		<DialogTitlePrimitive
			className={cn("text-base leading-none font-medium", className)}
			{...props}
		/>
	);
}

function DialogDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof DialogDescriptionPrimitive>>) {
	return (
		<DialogDescriptionPrimitive
			className={cn(
				"text-sm text-muted-foreground *:[a]:underline *:[a]:underline-offset-3 *:[a]:hover:text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

export {
	Dialog,
	DialogBody,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogForm,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
};
