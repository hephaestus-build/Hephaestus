import { type ComponentProps, type ReactNode, useState } from "react";

import {
	AlertDialog,
	AlertDialogClose,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";

type ConfirmVariant = "destructive" | "default";

interface ConfirmDialogContentProps {
	title: ReactNode;
	description: ReactNode;
	/** Optional block content below the description, such as a list of affected items. */
	children?: ReactNode;
	confirmLabel: string;
	confirmVariant: ConfirmVariant;
	cancelLabel?: string;
	/** Block a repeated action while keeping keyboard focus. */
	pending?: boolean;
	/** Start the request. The caller reports its outcome after the dialog closes. */
	onConfirm: () => void;
	/** Restore focus when the trigger can leave during the request. */
	finalFocus?: ComponentProps<typeof AlertDialogContent>["finalFocus"];
	/** The open dialog, for `useFocusOnLeave` when the action replaces the page under it. */
	ref?: ComponentProps<typeof AlertDialogContent>["ref"];
	/** Hide a sensitive decision from page tools (ADR 0170). */
	agentHidden?: boolean;
}

/**
 * Use inside AlertDialog when the trigger or a switch owns open state.
 * Cancel receives focus first. Both buttons close the dialog immediately.
 * For a form or an error that stays in the dialog, compose the AlertDialog parts directly.
 */
export function ConfirmDialogContent({
	title,
	description,
	children,
	confirmLabel,
	confirmVariant,
	cancelLabel = "Cancel",
	pending = false,
	onConfirm,
	finalFocus,
	ref,
	agentHidden = false,
}: ConfirmDialogContentProps) {
	return (
		<AlertDialogContent
			ref={ref}
			finalFocus={finalFocus}
			data-agent-hidden={agentHidden || undefined}
		>
			<AlertDialogHeader>
				<AlertDialogTitle>{title}</AlertDialogTitle>
				<AlertDialogDescription>{description}</AlertDialogDescription>
			</AlertDialogHeader>
			{children}
			<AlertDialogFooter>
				<AlertDialogCancel>{cancelLabel}</AlertDialogCancel>
				<AlertDialogClose
					render={<Button pending={pending} variant={confirmVariant} />}
					action={() => {
						// A returned promise would keep the dialog open until the request settles (ADR 0027).
						onConfirm();
					}}
				>
					{confirmLabel}
				</AlertDialogClose>
			</AlertDialogFooter>
		</AlertDialogContent>
	);
}

export interface ConfirmDialogProps<T> extends Pick<
	ConfirmDialogContentProps,
	"cancelLabel" | "finalFocus" | "ref" | "agentHidden"
> {
	/** `null` closes the dialog. The dialog never owns this state. */
	subject: T | null;
	/** Wait for the details before enabling confirmation. */
	detailsPending?: boolean;
	title: (subject: T) => ReactNode;
	description: ReactNode | ((subject: T) => ReactNode);
	/**
	 * What the description cannot hold, under it: block content that the person confirms, such as the
	 * exact text a command posts. The description is a paragraph, so a block inside it is invalid.
	 */
	details?: (subject: T) => ReactNode;
	confirmLabel: string | ((subject: T) => string);
	/** Destructive by default. A confirm that only lowers access, and loses nothing, is `default`. */
	confirmVariant?: ConfirmVariant | ((subject: T) => ConfirmVariant);
	onConfirm: (subject: T) => void;
	/** Clears `subject`. Called on dismissal *and* right after `onConfirm`. */
	onClose: () => void;
}

/**
 * Survives `subject` going `null` so a closing dialog still renders what it was describing. Derived
 * during render rather than in an effect, so a new subject lands in the same commit.
 */
function useLastNonNull<T>(subject: T | null): T | null {
	const [shown, setShown] = useState<T | null>(subject);
	if (subject != null && subject !== shown) {
		setShown(subject);
	}
	return shown;
}

/**
 * A question before one action on a selected record: what will happen, Cancel, and the action by its name.
 *
 * **Use it** for an action that is hard to take back or that changes who has access. The parent holds the selected record as `subject` and reports the outcome after the dialog closes.
 * **Not for** an action that the person can undo: run it at once and offer Undo. Not for a form, or an error that must stay in the dialog: compose `AlertDialog`. When a trigger or a switch owns the open state, use `ConfirmDialogContent` inside `AlertDialog`.
 *
 * Cancel has focus first. The confirm button is destructive unless `confirmVariant` says otherwise.
 * While `detailsPending`, the confirm button waits and stays focusable. Clearing `subject` closes the dialog.
 */
export function ConfirmDialog<T>({
	subject,
	title,
	description,
	details,
	detailsPending,
	confirmLabel,
	confirmVariant = "destructive",
	onConfirm,
	onClose,
	...props
}: ConfirmDialogProps<T>) {
	const shown = useLastNonNull(subject);
	return (
		<AlertDialog
			open={subject != null}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			{shown != null && (
				<ConfirmDialogContent
					{...props}
					pending={detailsPending}
					title={title(shown)}
					description={typeof description === "function" ? description(shown) : description}
					confirmLabel={typeof confirmLabel === "function" ? confirmLabel(shown) : confirmLabel}
					confirmVariant={
						typeof confirmVariant === "function" ? confirmVariant(shown) : confirmVariant
					}
					onConfirm={() => {
						// The snapshot can outlive the selected row while the dialog closes.
						if (subject != null) {
							onConfirm(subject);
						}
					}}
				>
					{details !== undefined && <div className="min-w-0">{details(shown)}</div>}
				</ConfirmDialogContent>
			)}
		</AlertDialog>
	);
}
