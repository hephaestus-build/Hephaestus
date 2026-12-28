import {
	AlertDialogBackdrop,
	AlertDialogClose as AlertDialogClosePrimitive,
	AlertDialogContent as AlertDialogContentPrimitive,
	AlertDialogDescription as AlertDialogDescriptionPrimitive,
	AlertDialog as AlertDialogPrimitive,
	AlertDialogTitle as AlertDialogTitlePrimitive,
	AlertDialogTrigger as AlertDialogTriggerPrimitive,
} from "@ui-sdk/react/alert-dialog";
import type * as React from "react";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { DIALOG_MOTION } from "@/components/ui/popup-motion";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/*
 * Deliberate choices:
 *
 * 1. `AlertDialogContent` gets a gutter (upstream's `w-full` runs edge to edge at exactly 320 px,
 *    where `max-w-xs` stops clamping) and the height bound `DialogContent` carries, for the same
 *    reason (WCAG 2.2 SC 1.4.10).
 * 2. `AlertDialogClose` is exported, for callers needing a dismiss outside the Cancel/Action pair.
 * 3. The column tracks cannot grow past the dialog, and the title and description carry `max-w-full`.
 *    In JSX such as `“{name}”`, WebKit makes a grid item as wide as a long name, even with
 *    `wrap-anywhere`.
 */
/**
 * **Use it** before someone loses work or changes access.
 * **Not for** a reversible change. Offer Undo instead. For a form, use Dialog.
 *
 * Trigger opens Content over a backdrop. Header groups optional Media with the Title and Description
 * that name and describe the decision. Put Cancel first in Footer so keyboard focus starts on the safe choice.
 * Action is a button. The caller closes the dialog when the action succeeds.
 *
 * Do: pair “Keep editing” with “Discard” and say what will be lost.
 * Don't: ask “Are you sure?” with “Yes” and “No”.
 *
 * [APG alert dialog](https://www.w3.org/WAI/ARIA/apg/patterns/alertdialog/) · [UI SDK](https://ui-sdk.dev/docs/react/components/alert-dialog)
 */
function AlertDialog(props: React.ComponentProps<typeof AlertDialogPrimitive>) {
	return <AlertDialogPrimitive {...props} />;
}

/** Opens the dialog and receives focus again when it closes. */
function AlertDialogTrigger(props: React.ComponentProps<typeof AlertDialogTriggerPrimitive>) {
	return <AlertDialogTriggerPrimitive {...props} />;
}

/** Displays the dialog over a backdrop and bounds its height to the viewport. */
function AlertDialogContent({
	className,
	size = "default",
	children,
	...props
}: Styled<React.ComponentProps<typeof AlertDialogContentPrimitive>> & {
	size?: "default" | "sm";
}) {
	return (
		<>
			<AlertDialogBackdrop
				className={cn("fixed inset-0 isolate z-50 bg-scrim", DIALOG_MOTION.default.backdrop)}
			/>
			<AlertDialogContentPrimitive
				data-size={size}
				className={cn(
					"group/alert-dialog-content fixed top-1/2 left-1/2 z-50 grid -translate-x-1/2 -translate-y-1/2 grid-cols-1 gap-4 rounded-xl bg-background p-4 ring-1 ring-foreground/10 outline-none data-[size=default]:max-w-xs data-[size=sm]:max-w-xs data-[size=default]:sm:max-w-sm",
					DIALOG_MOTION.default.content,
					"max-h-[calc(100svh-2rem)] w-[calc(100%-2rem)] scroll-py-1 overflow-y-auto overscroll-contain",
					className,
				)}
				{...props}
			>
				{children}
			</AlertDialogContentPrimitive>
		</>
	);
}

/** Groups the title and description above the actions. */
function AlertDialogHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-dialog-header"
			className={cn(
				"grid grid-cols-1 grid-rows-[auto_1fr] place-items-center gap-1.5 text-center has-data-[slot=alert-dialog-media]:grid-rows-[auto_auto_1fr] has-data-[slot=alert-dialog-media]:gap-x-4 sm:group-data-[size=default]/alert-dialog-content:place-items-start sm:group-data-[size=default]/alert-dialog-content:text-start sm:group-data-[size=default]/alert-dialog-content:has-data-[slot=alert-dialog-media]:grid-cols-[auto_minmax(0,1fr)] sm:group-data-[size=default]/alert-dialog-content:has-data-[slot=alert-dialog-media]:grid-rows-[auto_1fr]",
				className,
			)}
			{...props}
		/>
	);
}

/** Groups the actions below the dialog body. */
function AlertDialogFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-dialog-footer"
			className={cn(
				"-mx-4 -mb-4 flex flex-col-reverse gap-2 rounded-b-xl border-t bg-muted/50 p-4 group-data-[size=sm]/alert-dialog-content:grid group-data-[size=sm]/alert-dialog-content:grid-cols-2 sm:flex-row sm:justify-end",
				className,
			)}
			{...props}
		/>
	);
}

/** Places an optional illustration beside the decision. */
function AlertDialogMedia({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-dialog-media"
			className={cn(
				"mb-2 inline-flex size-10 items-center justify-center rounded-md bg-muted sm:group-data-[size=default]/alert-dialog-content:row-span-2 *:[svg:not([class*='size-'])]:size-6",
				className,
			)}
			{...props}
		/>
	);
}

/** Gives the dialog its accessible name. */
function AlertDialogTitle({
	className,
	...props
}: Styled<React.ComponentProps<typeof AlertDialogTitlePrimitive>>) {
	return (
		<AlertDialogTitlePrimitive
			className={cn(
				"max-w-full text-base leading-snug font-semibold wrap-anywhere sm:group-data-[size=default]/alert-dialog-content:group-has-data-[slot=alert-dialog-media]/alert-dialog-content:col-start-2",
				className,
			)}
			{...props}
		/>
	);
}

/** Explains the task or consequence to readers and screen readers. */
function AlertDialogDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof AlertDialogDescriptionPrimitive>>) {
	return (
		<AlertDialogDescriptionPrimitive
			className={cn(
				"max-w-full text-sm leading-relaxed text-balance wrap-anywhere text-muted-foreground md:text-pretty *:[a]:underline *:[a]:underline-offset-3 *:[a]:hover:text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** Runs the proposed action. The caller decides when to close the dialog. */
function AlertDialogAction({ className, ...props }: React.ComponentProps<typeof Button>) {
	return <Button className={cn(className)} {...props} />;
}

/** Closes the dialog without taking the proposed action. */
function AlertDialogCancel({
	className,
	variant = "outline",
	size = "default",
	...props
}: Styled<React.ComponentProps<typeof AlertDialogClosePrimitive>> &
	Pick<React.ComponentProps<typeof Button>, "variant" | "size">) {
	return (
		<AlertDialogClosePrimitive
			className={cn(className)}
			render={<Button variant={variant} size={size} />}
			{...props}
		/>
	);
}

/** Closes the dialog without submitting a form. */
function AlertDialogClose({
	className,
	variant = "default",
	size = "default",
	...props
}: Styled<React.ComponentProps<typeof AlertDialogClosePrimitive>> &
	Pick<React.ComponentProps<typeof Button>, "variant" | "size">) {
	return (
		<AlertDialogClosePrimitive
			className={cn(className)}
			render={<Button variant={variant} size={size} />}
			{...props}
		/>
	);
}

export {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogClose,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogMedia,
	AlertDialogTitle,
	AlertDialogTrigger,
};
