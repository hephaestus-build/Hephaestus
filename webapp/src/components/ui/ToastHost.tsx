import {
	Toast,
	ToastAction,
	ToastClose,
	ToastDescription,
	ToastRegion,
	ToastTitle,
	type ToastType,
} from "@ui-sdk/react/toast";
import { CircleCheckIcon, InfoIcon, OctagonXIcon, TriangleAlertIcon, XIcon } from "lucide-react";
import type { ReactNode } from "react";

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

const actionStyle = buttonVariants({ variant: "outline", size: "sm" });
const closeStyle = buttonVariants({ variant: "quiet", size: "icon-xs" });
const workingLabel = "Working…";

function ToastActionLabel({
	label,
	pending,
	failed,
}: {
	label: ReactNode;
	pending: boolean;
	failed: boolean;
}) {
	const showSpinner = usePendingSpinner(pending);
	let text = label;
	if (pending) {
		text = workingLabel;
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
	return (
		<ToastRegion
			toaster={toastQueue}
			shortcut="alt+t"
			pendingAnnouncement={workingLabel}
			expanded
			className={styles.region}
		>
			{({ action, dismissible, type }) => {
				const Icon = icons[type];
				return (
					<Toast
						className={styles.toast}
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
						onClickCapture={(event) => {
							const { target } = event;
							if (
								event.detail === 0 ||
								!(target instanceof Element) ||
								!target.closest('[data-slot="toast-action"], [data-slot="toast-close"]')
							) {
								return;
							}
							const { activeElement } = event.currentTarget.ownerDocument;
							if (
								activeElement instanceof HTMLElement &&
								event.currentTarget.contains(activeElement)
							) {
								// UI SDK would move focus to another toast and pause its timer.
								activeElement.blur();
							}
						}}
					>
						{Icon && <Icon aria-hidden="true" className={styles.icon} />}
						<div className={styles.content}>
							<ToastTitle />
							<ToastDescription />
							{action && (
								<ToastAction tabIndex={0} className={actionStyle}>
									{({ pending, error }) => (
										<ToastActionLabel
											label={action.label}
											pending={pending}
											failed={error !== undefined}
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
