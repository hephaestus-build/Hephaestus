import {
	Toast,
	ToastAction,
	ToastClose,
	ToastDescription,
	ToastRegion,
	ToastTitle,
	type ToastType,
} from "@ui-sdk/react/toast";
import { cn } from "cn";
import { CircleCheckIcon, InfoIcon, OctagonXIcon, TriangleAlertIcon, XIcon } from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";

import { FOCUS_RING } from "@/components/common/focus";
import { buttonVariants } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { toastQueue } from "@/lib/toast";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

import styles from "./ToastHost.module.css";

const icons = {
	success: CircleCheckIcon,
	info: InfoIcon,
	warning: TriangleAlertIcon,
	error: OctagonXIcon,
	default: undefined,
	loading: undefined,
} satisfies Record<ToastType, unknown>;

const actionStyle = cn(
	buttonVariants({ variant: "outline", size: "sm" }),
	"mt-2 aria-disabled:opacity-70",
);
const closeStyle = buttonVariants({ variant: "quiet", size: "icon-xs" });
const toastStyle = cn(
	styles.toast,
	"group/toast flex items-start gap-2.5 rounded-lg border bg-popover p-3 text-sm text-popover-foreground shadow-lg",
	FOCUS_RING,
);
const iconStyle = cn(
	"mt-0.5 size-4 shrink-0 text-muted-foreground",
	"group-data-[type=success]/toast:text-success",
	"group-data-[type=warning]/toast:text-warning",
	"group-data-[type=error]/toast:text-destructive",
);
const workingLabel = "Working…";

/**
 * The step in progress, named for each action label that can be pending. UI SDK's toast action has
 * no field for it. A label missing here shows the generic word, never a guessed verb form.
 */
const pendingLabels: Record<string, string> = { Retry: "Retrying…", Undo: "Undoing…" };

function pendingLabel(label: ReactNode) {
	return (typeof label === "string" ? pendingLabels[label] : undefined) ?? workingLabel;
}

function ToastActionLabel({
	label,
	pending,
	failed,
	onPending,
}: {
	label: ReactNode;
	pending: boolean;
	failed: boolean;
	onPending: (text: string) => void;
}) {
	const showSpinner = usePendingSpinner(pending);
	const pendingText = pendingLabel(label);
	useEffect(() => {
		if (pending) {
			onPending(pendingText);
		}
	}, [pending, pendingText, onPending]);
	let text = label;
	if (pending) {
		text = pendingText;
	} else if (failed) {
		text = "Retry";
	}
	return (
		<>
			{showSpinner && <Spinner data-slot="spinner" className="size-3" />}
			{text}
		</>
	);
}

function ToastHost() {
	// UI SDK takes one announcement for the region: the pending action says what it is doing.
	const [announcement, setAnnouncement] = useState(workingLabel);
	return (
		<ToastRegion
			toaster={toastQueue}
			shortcut="alt+t"
			pendingAnnouncement={announcement}
			expanded
			className={styles.region}
			render={({ children, ...props }, { toasts }) => (
				<section {...props}>{toasts.length > 0 ? children : null}</section>
			)}
		>
			{({ action, dismissible, type }) => {
				const Icon = icons[type];
				return (
					<Toast
						className={toastStyle}
						onKeyDownCapture={(event) => {
							if (event.key !== "Escape") {
								return;
							}
							if (dismissible === false) {
								event.preventDefault();
								event.stopPropagation();
								return;
							}
							// Skip the exit motion so Escape can hand focus straight to the next toast.
							event.currentTarget.dataset.instant = "dismiss";
						}}
						onMouseDownCapture={(event) => {
							const { target } = event;
							// A pointer press leaves focus where the person was. Focused, the button would let
							// UI SDK move focus to the next toast after dismissal, which pauses its timer.
							if (
								target instanceof Element &&
								target.closest('[data-slot="toast-action"], [data-slot="toast-close"]')
							) {
								event.preventDefault();
							}
						}}
					>
						{Icon && <Icon aria-hidden="true" className={iconStyle} />}
						<div className="min-w-0 flex-1 wrap-anywhere">
							<ToastTitle className="font-medium" />
							<ToastDescription className="text-muted-foreground" />
							{action && (
								<ToastAction tabIndex={0} className={actionStyle}>
									{({ pending, error }) => (
										<ToastActionLabel
											label={action.label}
											pending={pending}
											failed={error !== undefined}
											onPending={setAnnouncement}
										/>
									)}
								</ToastAction>
							)}
						</div>
						{dismissible !== false && (
							<ToastClose tabIndex={0} aria-label="Close message" className={closeStyle}>
								<XIcon aria-hidden="true" />
							</ToastClose>
						)}
					</Toast>
				);
			}}
		</ToastRegion>
	);
}

export { ToastHost };
