import { type ComponentProps, type ReactNode, useState } from "react";

import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";

type ConfirmVariant = "destructive" | "default";

export interface ConfirmDialogProps<T> {
	/** `null` closes the dialog. The dialog never owns this state. */
	subject: T | null;
	title: (subject: T) => ReactNode;
	description: ReactNode | ((subject: T) => ReactNode);
	/**
	 * What the description cannot hold, under it: block content that the person confirms, such as the
	 * exact text a command posts. The description is a paragraph, so a block inside it is invalid.
	 */
	details?: (subject: T) => ReactNode;
	confirmLabel: string | ((subject: T) => string);
	/** Refuses the confirm, and keeps it focusable, while `details` still loads what the person confirms. */
	detailsPending?: boolean;
	/** Destructive by default. A confirm that only lowers access, and loses nothing, is `default`. */
	confirmVariant?: ConfirmVariant | ((subject: T) => ConfirmVariant);
	cancelLabel?: string;
	onConfirm: (subject: T) => void;
	/** Clears `subject`. Called on dismissal *and* right after `onConfirm`. */
	onClose: () => void;
	/**
	 * Where focus goes once the dialog closes. Give the control that opened it when the dialog has no
	 * trigger and that control was not focused, such as a select whose list was open.
	 */
	finalFocus?: ComponentProps<typeof AlertDialogContent>["finalFocus"];
	/**
	 * Keeps page tools out of the dialog when it names another person or confirms a change of access
	 * (ADR 0170 decision 4).
	 */
	agentHidden?: boolean;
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
 * Confirming closes the dialog before the request it starts has settled — the row that owns the
 * request reports the outcome instead. Derived in
 * `docs/decisions/0027-dialog-lifetime-and-where-a-write-outcome-lands.md`.
 */
export function ConfirmDialog<T>({
	subject,
	title,
	description,
	details,
	detailsPending = false,
	confirmLabel,
	confirmVariant = "destructive",
	cancelLabel = "Cancel",
	onConfirm,
	onClose,
	finalFocus,
	agentHidden = false,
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
			<AlertDialogContent finalFocus={finalFocus} data-agent-hidden={agentHidden || undefined}>
				{shown != null && (
					<>
						<AlertDialogHeader>
							<AlertDialogTitle className="wrap-anywhere">{title(shown)}</AlertDialogTitle>
							<AlertDialogDescription>
								{typeof description === "function" ? description(shown) : description}
							</AlertDialogDescription>
						</AlertDialogHeader>
						{details !== undefined && <div className="min-w-0">{details(shown)}</div>}
						<AlertDialogFooter>
							<AlertDialogCancel>{cancelLabel}</AlertDialogCancel>
							<AlertDialogAction
								variant={
									typeof confirmVariant === "function" ? confirmVariant(shown) : confirmVariant
								}
								pending={detailsPending}
								onClick={() => {
									// `subject`, not `shown`: `shown` outlives a row the caller has already let go of.
									if (subject == null) {
										return;
									}
									onConfirm(subject);
									onClose();
								}}
							>
								{typeof confirmLabel === "function" ? confirmLabel(shown) : confirmLabel}
							</AlertDialogAction>
						</AlertDialogFooter>
					</>
				)}
			</AlertDialogContent>
		</AlertDialog>
	);
}
