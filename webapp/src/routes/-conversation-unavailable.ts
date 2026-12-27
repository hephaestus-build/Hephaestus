import { toast } from "@/lib/toast";

function reloadPage() {
	window.location.reload();
}

/** Retry a render failure once. A failed import stays cached until the page reloads. */
export function showConversationUnavailable({
	retry,
	again,
}: {
	retry?: () => void;
	again: boolean;
}) {
	const id = toast.error(
		again ? "Ask Hephaestus still could not open." : "We could not open Ask Hephaestus.",
		{
			action: retry
				? { label: "Retry", onAction: retry, dismiss: false }
				: { label: "Reload page", onAction: reloadPage, dismiss: false },
		},
	);
	return () => toast.dismiss(id);
}
