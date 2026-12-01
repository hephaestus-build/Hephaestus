import { bindPersistentLayer } from "@ui-sdk/core";
import {
	CircleCheckIcon,
	InfoIcon,
	Loader2Icon,
	OctagonXIcon,
	TriangleAlertIcon,
} from "lucide-react";
import type { MouseEvent } from "react";
import { Toaster as Sonner, type ToasterProps } from "sonner";

import { useTheme } from "@/runtime/theme/ThemeContext";

/**
 * An outline, not a shadow, so the focus also shows in forced colours. Important, because sonner's
 * unlayered `[data-button] { outline: 0 }` beats every rule in Tailwind's utilities layer.
 */
const FOCUS_OUTLINE =
	"focus-visible:outline-2! focus-visible:outline-offset-2! focus-visible:outline-ring!";

/**
 * Every toast announces politely, `toast.error` included: sonner exposes no assertive path.
 *
 * ⚠️ Diverges from the shadcn registry: every toast has a close button, because a failure stays until
 * the reader closes it (`@/lib/toast`). A keyboard press on a toast's button that leaves other toasts
 * open moves focus to their list (`keepFocusAmongToasts`). And a toast's action and cancel buttons draw
 * a focus outline, which sonner's own styles do not (WCAG 2.2 SC 2.4.7). Re-vendoring drops all three.
 */
function Toaster({ ...props }: ToasterProps) {
	const { theme } = useTheme();

	return (
		// A modal popup makes the rest of the page inert and covers it in the top layer, and a toast's
		// Undo has to stay visible and pressable. UI SDK keeps a persistent layer out of `inert`, and
		// shows it again above each popup that opens, which only an open popover can be. A zero-size
		// box: sonner places its list against the viewport itself.
		<div
			popover="manual"
			className="m-0 size-0 overflow-visible border-0 bg-transparent p-0"
			onClickCapture={keepFocusAmongToasts}
			ref={(element) => {
				if (element === null) {
					return;
				}
				element.showPopover();
				return bindPersistentLayer(element);
			}}
		>
			<Sonner
				theme={theme}
				closeButton
				toastOptions={{
					closeButtonAriaLabel: "Close message",
					classNames: { actionButton: FOCUS_OUTLINE, cancelButton: FOCUS_OUTLINE },
				}}
				icons={{
					success: <CircleCheckIcon className="size-4" />,
					info: <InfoIcon className="size-4" />,
					warning: <TriangleAlertIcon className="size-4" />,
					error: <OctagonXIcon className="size-4" />,
					loading: <Loader2Icon className="size-4 animate-spin" />,
				}}
				style={{
					"--normal-bg": "var(--popover)",
					"--normal-text": "var(--popover-foreground)",
					"--normal-border": "var(--border)",
					"--border-radius": "var(--radius)",
				}}
				{...props}
			/>
		</div>
	);
}

/**
 * Sonner removes a closed toast while its button still has focus. The browser then drops focus to the
 * page body, and sonner's own return of focus (to where the reader was before Alt+T) runs only when the
 * focus leaves the list or the last toast closes. So a keyboard press (`detail` 0) that closes one of
 * several toasts moves focus to their list: Tab reaches the next toast, and leaving the list returns
 * the reader to where they were.
 */
function keepFocusAmongToasts(event: MouseEvent<HTMLElement>) {
	const button =
		event.target instanceof Element ? event.target.closest("[data-sonner-toast] button") : null;
	const list = button?.closest("ol");
	if (event.detail === 0 && list && list.querySelectorAll("[data-sonner-toast]").length > 1) {
		list.focus({ preventScroll: true });
	}
}

export { Toaster };
