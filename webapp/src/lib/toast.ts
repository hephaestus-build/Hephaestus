import { createToaster, type ToastOptions } from "@ui-sdk/react/toast";
import type { ReactNode } from "react";

export const toastQueue = createToaster({ duration: 4000 });

// A toast after a failed write stays available until the reader closes it (ADR 0027).
const untilClosed = { duration: Number.POSITIVE_INFINITY };
type Message = Omit<ToastOptions<ReactNode>, "dismissible">;
type Options = Omit<Message, "type" | "priority" | "title">;

export const toast = {
	success: (message: string, options?: Options) => toastQueue.success(message, options),
	info: (message: string, options?: Options) => toastQueue.info(message, options),
	warning: (message: string, options?: Options) =>
		toastQueue.warning(message, { ...untilClosed, ...options }),
	error: (message: string, options?: Options) =>
		toastQueue.error(message, { ...untilClosed, ...options }),
	update: (id: string, options: Message) =>
		toastQueue.update(
			id,
			(options.type === "error" || options.type === "warning") && options.duration === undefined
				? { ...options, ...untilClosed }
				: options,
		),
	dismiss: (id?: string) => toastQueue.dismiss(id),
};
