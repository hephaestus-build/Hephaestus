/**
 * Where every popup renders: into `document.body` through a React portal, as Base UI's did.
 *
 * UI SDK renders a popup in place by default, as a DOM child of the element around its trigger, and
 * lifts it with the top layer. In place, a press inside the popup reaches a clickable table row
 * around it and opens the row, Enter in a field inside it submits a form around it, and it inherits
 * a table cell's `whitespace-nowrap` and a card's font and cursor. The portal keeps the popup out of
 * all of these, and the top layer still stacks it above the page. A nested popup follows its parent.
 */
export const POPUP_CONTAINER = typeof document === "undefined" ? undefined : document.body;
