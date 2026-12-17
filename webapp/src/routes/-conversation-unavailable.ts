import { toast } from "@/lib/toast";

let currentToast: string | undefined;

function reloadPage() {
	window.location.reload();
}

/**
 * Says that Hephaestus is missing from the page and how to get it back. It stays until the panel renders
 * again, and the reader cannot close it: closed, nothing would say where Hephaestus went.
 *
 * `retry` is for the first failure of a loaded panel. Without it, as after a retry that failed too or
 * for panel code that did not load, the way back is a page load.
 */
export function showConversationUnavailable({
	retry,
	again,
}: {
	retry?: () => void;
	again: boolean;
}) {
	dismissConversationUnavailable();
	currentToast = toast.error(
		again ? "Ask Hephaestus still could not open." : "We could not open Ask Hephaestus.",
		{
			dismissible: false,
			action: retry
				? { label: "Retry", onAction: retry, dismiss: false }
				: { label: "Reload page", onAction: reloadPage, dismiss: false },
		},
	);
}

export function dismissConversationUnavailable() {
	if (currentToast !== undefined) {
		toast.dismiss(currentToast);
		currentToast = undefined;
	}
}
