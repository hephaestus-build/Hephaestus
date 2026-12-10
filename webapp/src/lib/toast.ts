import { createToaster, type ToastOptions } from "@ui-sdk/react/toast";
import type { ReactNode } from "react";

export const toastQueue = createToaster({ duration: 4000 });

// A toast after a failed write stays available until the reader closes it (ADR 0027).
const untilClosed = { duration: Number.POSITIVE_INFINITY };
type Options = Omit<ToastOptions<ReactNode>, "type" | "priority" | "title">;

export const toast = {
	success: toastQueue.success,
	info: toastQueue.info,
	warning: (message: string, options?: Options) =>
		toastQueue.warning(message, { ...untilClosed, ...options }),
	error: (message: string, options?: Options) =>
		toastQueue.error(message, { ...untilClosed, ...options }),
	update: (id: string, options: ToastOptions<ReactNode>) =>
		toastQueue.update(
			id,
			(options.type === "error" || options.type === "warning") && options.duration === undefined
				? { ...options, ...untilClosed }
				: options,
		),
	dismiss: (id?: string) => toastQueue.dismiss(id),
};
