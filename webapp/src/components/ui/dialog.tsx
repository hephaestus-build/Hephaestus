import {
	DialogBackdrop,
	DialogClose as DialogClosePrimitive,
	DialogContent as DialogContentPrimitive,
	DialogDescription as DialogDescriptionPrimitive,
	Dialog as DialogPrimitive,
	DialogTitle as DialogTitlePrimitive,
	DialogTrigger as DialogTriggerPrimitive,
} from "@ui-sdk/react/dialog";
import { mergeProps } from "@ui-sdk/react/primitive";
import { XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { DIALOG_ACTIONS, DIALOG_FRAME, DIALOG_MOTION } from "@/components/ui/popup-motion";
import { useMediaQuery } from "@/hooks/use-media-query";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/*
 * Deliberate choices:
 *
 * 1. Floating dialogs are height-bound and scrollable: upstream's popup is `fixed` with no
 *    `max-height`, and a fixed element taller than the viewport cannot be scrolled back into view
 *    (WCAG 2.2 SC 1.4.10).
 * 2. `DialogBody`, the opt-in scrollable middle, keyboard-focusable for the same reason as
 *    `DrawerBody`: a submitting form disables everything inside it.
 * 3. `DialogForm`, the `display: contents` form wrapper.
 * 4. Docked panels float at the bottom end of the viewport. Inline panels share the page layout.
 *    Both omit the backdrop. A docked panel covers the page below the sm breakpoint, so it
 *    must also keep keyboard focus inside at that width.
 * 5. `DialogContent` opens on the first field inside the body. The body is keyboard-focusable (2), so
 *    it is the first tab stop, and the default would land focus on an unnamed box instead of the
 *    field the reader came to fill in (WCAG 2.2 SC 2.4.3). UI SDK's default focus prefers an element
 *    marked `data-autofocus`, and a touch open still focuses the dialog itself, so no on-screen
 *    keyboard appears. A caller's own `initialFocus` wins.
 */
/**
 * **Use it** for one short task, such as copying a workspace link, without leaving the page.
 * **Not for** a decision that could lose work. Use AlertDialog for that. Give a longer workflow its own route.
 *
 * Trigger opens Content. Header holds the Title and Description that name and describe the dialog.
 * Body scrolls between Header and Footer. Keyboard focus starts on the first field in Body.
 * For a submit action, wrap those three parts in DialogForm.
 *
 * Do: name the task, for example “Copy workspace link”.
 * Don't: hide the corner close button unless another visible button closes the dialog.
 *
 * [APG modal dialog](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/) · [UI SDK](https://ui-sdk.dev/docs/react/components/dialog)
 */
function Dialog(props: React.ComponentProps<typeof DialogPrimitive>) {
	return <DialogPrimitive {...props} />;
}

/** Opens the dialog and receives focus again when it closes. */
function DialogTrigger(props: React.ComponentProps<typeof DialogTriggerPrimitive>) {
	return <DialogTriggerPrimitive {...props} />;
}

/** Closes the dialog without submitting a form. */
function DialogClose(props: React.ComponentProps<typeof DialogClosePrimitive>) {
	return <DialogClosePrimitive {...props} />;
}

const FIRST_FIELD =
	"[data-slot=dialog-body] :is(input:not([type=hidden]), textarea, select, [role=checkbox], [role=radio], [role=switch], [role=combobox]):not(:disabled, [aria-disabled=true], [hidden])";

/** Marks the first field for UI SDK's default focus, which runs after the content commits. */
function markFirstField(content: HTMLDivElement | null) {
	const field = content?.querySelector<HTMLElement>(FIRST_FIELD);
	if (field) {
		field.dataset.autofocus = "";
	}
}

/** Matches the full-screen layout of a docked panel below the sm breakpoint. */
function useDockedDialogModal() {
	return useMediaQuery("(width < 40rem)");
}

/** The docked panel slides up 8 px as it fades; reduced motion keeps the fade alone. */
const DOCKED_MOTION =
	"transition-[opacity,translate] duration-280 ease-enter data-ending-style:translate-y-2 data-ending-style:opacity-0 data-ending-style:duration-200 data-ending-style:ease-exit data-starting-style:translate-y-2 data-starting-style:opacity-0 motion-reduce:data-ending-style:translate-y-0 motion-reduce:data-starting-style:translate-y-0";

/**
 * Displays the dialog over a backdrop by default.
 * Use `useDockedDialogModal()` for a docked panel and `modal={false}` for an inline panel.
 */
function DialogContent({
	className,
	children,
	showCloseButton = true,
	motion = "default",
	placement = "center",
	size = "default",
	...props
}: Omit<Styled<React.ComponentProps<typeof DialogContentPrimitive>>, "children" | "inline"> & {
	children?: React.ReactNode;
	showCloseButton?: boolean;
	motion?: keyof typeof DIALOG_MOTION;
	placement?: "center" | "docked" | "inline";
	/** `panes` for a centered dialog with its own navigation: a fixed size, and the whole screen of a phone. */
	size?: "default" | "panes";
}) {
	return (
		<>
			{placement === "center" && (
				<DialogBackdrop
					className={cn("fixed inset-0 isolate z-50 bg-scrim", DIALOG_MOTION[motion].backdrop)}
				/>
			)}
			<DialogContentPrimitive
				{...mergeProps({ ref: markFirstField }, props)}
				inline={placement === "inline"}
				data-placement={placement}
				className={cn(
					"group/dialog",
					showCloseButton &&
						"[&>[data-slot=dialog-header]]:pe-12 [&>form>[data-slot=dialog-header]]:pe-12",
					placement === "inline" &&
						"relative flex min-h-0 flex-1 flex-col focus-visible:outline-hidden",
					placement === "docked" && [
						"fixed end-4 bottom-4 z-50 flex max-h-[calc(100svh-2rem)] w-[min(28rem,calc(100vw-2rem))] flex-col overflow-hidden rounded-xl bg-popover text-sm text-popover-foreground shadow-lg ring-1 ring-foreground/10 focus-visible:outline-hidden max-sm:inset-0 max-sm:max-h-none max-sm:w-full max-sm:rounded-none max-sm:pt-(--safe-top) max-sm:pb-(--safe-bottom)",
						motion === "default" && DOCKED_MOTION,
					],
					placement === "center" &&
						size === "panes" && [
							"fixed inset-0 z-50 flex flex-col overflow-clip bg-background text-sm text-foreground outline-none before:h-(--safe-top) before:shrink-0 md:inset-auto md:top-1/2 md:left-1/2 md:h-[min(50rem,calc(100svh-4rem))] md:w-[min(64rem,calc(100vw-4rem))] md:-translate-x-1/2 md:-translate-y-1/2 md:rounded-xl md:ring-1 md:ring-foreground/10 md:before:hidden",
							DIALOG_MOTION[motion].panel,
						],
					placement === "center" &&
						size === "default" && [
							"grid",
							DIALOG_FRAME,
							DIALOG_MOTION[motion].panel,
							// The keyboard of a phone covers the bottom edge, so a form takes the whole screen.
							"[--dialog-top:calc(var(--dialog-inset)+var(--safe-top))] max-sm:has-data-[slot=dialog-form]:inset-0 max-sm:has-data-[slot=dialog-form]:max-h-none max-sm:has-data-[slot=dialog-form]:rounded-none max-sm:has-data-[slot=dialog-form]:pt-(--dialog-top)",
							"has-data-[slot=dialog-body]:flex has-data-[slot=dialog-body]:flex-col has-data-[slot=dialog-body]:overflow-hidden",
						],
					className,
				)}
			>
				{children}
				{showCloseButton && (
					<DialogClosePrimitive
						render={
							<Button
								variant="ghost"
								className={cn(
									"absolute end-2",
									size === "panes" && "top-[calc(var(--safe-top)+0.5rem)] md:top-1.5",
									size === "default" &&
										(placement === "center"
											? "end-[calc(var(--dialog-inset)-0.5rem)] top-[calc(var(--dialog-inset)-0.25rem)] max-sm:group-has-data-[slot=dialog-form]/dialog:top-[calc(var(--dialog-inset)-0.25rem+var(--safe-top))]"
											: "top-2"),
								)}
								size="icon-sm"
							/>
						}
					>
						<XIcon />
						<span className="sr-only">Close</span>
					</DialogClosePrimitive>
				)}
			</DialogContentPrimitive>
		</>
	);
}

/** Groups the title and description above the actions. */
function DialogHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		// `shrink-0`: `DialogBody` is `flex-1` off a zero basis, so the header is what would be squashed.
		<div
			data-slot="dialog-header"
			className={cn(
				"flex shrink-0 flex-col gap-1.5 group-data-[placement=docked]/dialog:border-b group-data-[placement=docked]/dialog:px-4 group-data-[placement=docked]/dialog:py-3",
				className,
			)}
			{...props}
		/>
	);
}

/*
 * The scrollable middle of a tall dialog; its presence switches {@link DialogContent} to "only the
 * body scrolls". `min-h-0` is load-bearing — a flex item's automatic minimum size is its content,
 * so without it the body refuses to shrink and the popup overflows again.
 */
/** Keeps long content scrollable by keyboard while the header and footer stay in view. */
function DialogBody({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="dialog-body"
			// A scrollport clips the ring on the first and last field. Borrow 4 px from each gap.
			className={cn(
				"-mx-(--dialog-inset) -my-1 min-h-0 flex-1 scroll-py-1 overflow-y-auto overscroll-contain px-(--dialog-inset) py-1 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
				"group-data-[placement=docked]/dialog:m-0 group-data-[placement=docked]/dialog:px-4 group-data-[placement=docked]/dialog:py-4",
				className,
			)}
			// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- The scroll region must stay keyboard-reachable when nothing inside it is.
			tabIndex={0}
			{...props}
		/>
	);
}

/*
 * `display: contents` keeps header, body and footer as {@link DialogContent}'s own flex children; a
 * form with a box of its own would defeat the pinned-header/scrolling-body column. `noValidate`
 * because these forms report their own errors: the browser's bubble announces nothing.
 */
/** Connects fields and submit actions without adding a box to the dialog layout. */
function DialogForm({ className, ...props }: React.ComponentProps<"form">) {
	return (
		<form data-slot="dialog-form" className={cn("contents", className)} noValidate {...props} />
	);
}

/** Groups the actions below the dialog body. */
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
				DIALOG_ACTIONS,
				// The body scrolls under the actions, so a line marks where it ends.
				"group-has-data-[slot=dialog-body]/dialog:-mx-(--dialog-inset) group-has-data-[slot=dialog-body]/dialog:border-t group-has-data-[slot=dialog-body]/dialog:px-(--dialog-inset) group-has-data-[slot=dialog-body]/dialog:pt-4",
				"group-data-[placement=docked]/dialog:m-0 group-data-[placement=docked]/dialog:p-4",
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

/** Gives the dialog its accessible name. */
function DialogTitle({
	className,
	...props
}: Styled<React.ComponentProps<typeof DialogTitlePrimitive>>) {
	return (
		<DialogTitlePrimitive
			className={cn("text-base font-semibold wrap-anywhere", className)}
			{...props}
		/>
	);
}

/** Explains the task or consequence to readers and screen readers. */
function DialogDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof DialogDescriptionPrimitive>>) {
	return (
		<DialogDescriptionPrimitive
			className={cn(
				"text-sm wrap-anywhere text-muted-foreground *:[a]:underline *:[a]:underline-offset-3 *:[a]:hover:text-foreground",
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
	useDockedDialogModal,
};
