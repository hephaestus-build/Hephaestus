import { createContext, type ReactNode, useContext } from "react";

/**
 * Where a popup at the top of the page renders: into `document.body` through a React portal, as
 * Base UI's did.
 *
 * UI SDK renders a popup in place by default, as a DOM child of the element around its trigger, and
 * lifts it with the top layer. In place, a press inside the popup reaches a clickable table row
 * around it and opens the row, Enter in a field inside it submits a form around it, and it inherits
 * a table cell's `whitespace-nowrap` and a card's font and cursor. The portal keeps the popup out of
 * all of these, and the top layer still stacks it above the page.
 *
 * A popup inside another one gets no container: UI SDK keeps it inside its parent, which a modal
 * parent needs, because it makes everything outside itself inert.
 */
const POPUP_CONTAINER = typeof document === "undefined" ? undefined : document.body;

const InsidePopup = createContext(false);

/** The container for a popup's root: `document.body` at the top of the page, nothing inside a popup. */
export function usePopupContainer() {
	return useContext(InsidePopup) ? undefined : POPUP_CONTAINER;
}

/** Wraps the content of a popup that can hold another one, so the inner one stays inside it. */
export function PopupScope({ children }: { children?: ReactNode }) {
	return <InsidePopup value>{children}</InsidePopup>;
}
