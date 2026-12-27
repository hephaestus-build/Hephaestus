"use client";

import { definePrimitive } from "@ui-sdk/core";
import { createParts } from "@ui-sdk/react/primitive";

interface CurrentListOptions {
	/** ID of the item in view. Omit it when the list has no current item. */
	currentId?: string;
	/** Use step for a sequence, page or location for navigation, and true for a record. */
	kind?: "step" | "page" | "location" | "true";
}

function readCurrent({ currentId, kind = "true" }: CurrentListOptions) {
	return { currentId, kind };
}

export const currentList = definePrimitive({
	name: "current-list",
	options: { currentId: "string", kind: "string" },
	state: readCurrent,
	sync: readCurrent,
	api: () => ({}),
	slots: (slot) => ({
		root: slot({}),
		item: slot<{ itemId: string }, { current: boolean }>({
			props: { itemId: "string" },
			state: ({ currentId }, { props }) => ({ current: currentId === props.itemId }),
			attrs: ({ currentId, kind }, { props }) => ({
				"aria-current": currentId === props.itemId ? kind : undefined,
				"data-current": currentId === props.itemId ? "" : undefined,
			}),
		}),
	}),
	agent: { actions: [] },
});

const parts = createParts(currentList, { root: "ul", item: "li" });

/**
 * **Use it** to mark the record in view or the current step in a sequence.
 * Pass `render={<ol />}` and `kind="step"` for ordered steps. Links and buttons
 * inside an item keep their native keyboard behavior. The list adds no tab stops.
 * For a table, render the list as TableBody and each item as TableRow.
 *
 * **Not for** choosing a value or switching panels. Use RadioGroup or Stepper.
 *
 * [WAI-ARIA current item](https://www.w3.org/TR/wai-aria-1.2/#aria-current)
 */
export const CurrentList = parts.Root;

/** Give each sibling a unique itemId. Style with data-current or read current in a child function. */
export const CurrentListItem = parts.Item;
