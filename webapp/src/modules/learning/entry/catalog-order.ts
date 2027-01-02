import {
	createReorder,
	createTransfer,
	definePrimitive,
	type ReorderDraft,
	type ReorderMessage,
	type TransferDraft,
	type TransferLists,
	type TransferMessage,
} from "@ui-sdk/core";
import { createParts } from "@ui-sdk/react/primitive";

interface CatalogOrderValue {
	groupOrder: string[];
	entryLists: TransferLists;
}

interface CatalogOrderState extends CatalogOrderValue {
	groupDraft: ReorderDraft | null;
	entryDraft: TransferDraft | null;
}

/** What started a move: the actions menu, a keyboard drop, or a pointer drag. */
export type MoveSource = "menu" | "keyboard" | "pointer";

const sourceOfReason = (reason: "drag" | "move-key" | "imperative"): MoveSource => {
	switch (reason) {
		case "imperative": {
			return "menu";
		}
		case "move-key": {
			return "keyboard";
		}
		case "drag": {
			return "pointer";
		}
	}
};

interface CatalogOrderOptions extends CatalogOrderValue {
	rules: {
		canMoveGroup: (slug: string) => boolean;
		canMoveEntry: (slug: string) => boolean;
		canPickUpEntry: (slug: string) => boolean;
		canReorderEntries: (list: string) => boolean;
		acceptsEntry: (slug: string, list: string) => boolean;
		groupLabel: (slug: string) => string | undefined;
		entryLabel: (slug: string) => string | undefined;
		listLabel: (slug: string) => string | undefined;
		listOrder: string[];
		/**
		 * The count that a screen reader hears for a list that shows rows the primitive does not hold.
		 * It gets the list's key, so a group that shares a display name with another list stays apart.
		 */
		listTotal: (list: string, total: number, key: string) => number;
		onGroupMove: (order: string[], slug: string | undefined, source: MoveSource) => void;
		onEntryMove: (slug: string, list: string, index: number, source: MoveSource) => void;
	};
}

function moveMessage(message: ReorderMessage | TransferMessage, total = message.total) {
	const { type, label, position } = message;
	const place = `position ${position} of ${total}${"list" in message ? ` in ${message.list}` : ""}`;
	switch (type) {
		case "grab": {
			return `Picked up ${label}.`;
		}
		case "move": {
			return `Moving ${label}, ${place}.`;
		}
		case "drop": {
			return `Moved ${label} to ${place}.`;
		}
		case "cancel": {
			return "Move canceled.";
		}
	}
}

function targetList(draft: TransferDraft | null) {
	return draft === null
		? undefined
		: Object.entries(draft.lists).find(([, entries]) => entries.includes(draft.key))?.[0];
}

const catalog = definePrimitive({
	name: "catalog-order",
	options: { groupOrder: "value", entryLists: "value", rules: "value" },
	controlled: ["groupOrder", "entryLists"],
	state: ({ groupOrder, entryLists }: CatalogOrderOptions): CatalogOrderState => ({
		groupOrder,
		entryLists,
		groupDraft: null,
		entryDraft: null,
	}),
	sync: ({ groupOrder, entryLists }) => ({ groupOrder, entryLists }),
	api: (context) => {
		const { options, store } = context;
		let menuGroup: string | undefined;
		let menuList: string | undefined;
		const reorder = createReorder<CatalogOrderState, { value: string }>(context, {
			slot: "group",
			key: "groupOrder",
			draft: "groupDraft",
			preview: true,
			disabled: ({ key }) => !options().rules.canMoveGroup(key) || store.get().entryDraft !== null,
			label: (key) => options().rules.groupLabel(key),
			message: (message) => moveMessage(message),
			set: (order, { reason }) => {
				const draft = store.get().groupDraft;
				if (draft && !options().rules.canMoveGroup(draft.key)) {
					return false;
				}
				options().rules.onGroupMove(order, draft?.key ?? menuGroup, sourceOfReason(reason));
				return true;
			},
		});
		const transfer = createTransfer<CatalogOrderState>(context, {
			key: "entryLists",
			draft: "entryDraft",
			disabled: (key) => !options().rules.canPickUpEntry(key) || store.get().groupDraft !== null,
			accepts: (key, list) => options().rules.acceptsEntry(key, list),
			order: () => options().rules.listOrder,
			label: (key) => options().rules.entryLabel(key),
			listLabel: (list) => options().rules.listLabel(list),
			// The message names its list by display name only. A draft shows the list that holds the
			// row, and a menu move is announced before any draft exists, so `moveEntry` records its list.
			message: (message) => {
				const list = menuList ?? targetList(store.get().entryDraft);
				return moveMessage(
					message,
					list === undefined
						? message.total
						: options().rules.listTotal(list, message.total, message.key),
				);
			},
			set: (_lists, { reason, key, from, to, index }) => {
				const { rules } = options();
				if (
					!rules.canMoveEntry(key) ||
					(from === to ? !rules.canReorderEntries(from) : !rules.acceptsEntry(key, to))
				) {
					return false;
				}
				rules.onEntryMove(key, to, index, sourceOfReason(reason));
				return true;
			},
		});
		return {
			reorder,
			transfer,
			moveGroup: (slug: string, index: number) => {
				if (
					!store.get().groupDraft &&
					!store.get().entryDraft &&
					options().rules.canMoveGroup(slug)
				) {
					menuGroup = slug;
					try {
						reorder.move(slug, index);
					} finally {
						menuGroup = undefined;
					}
				}
			},
			moveEntry: (slug: string, list: string, index: number) => {
				if (!store.get().groupDraft && !store.get().entryDraft) {
					menuList = list;
					try {
						transfer.move(slug, list, index);
					} finally {
						menuList = undefined;
					}
				}
			},
		};
	},
	slots: (slot) => ({
		root: slot({
			state: (state, { api }) => ({
				order: api.reorder.order(state),
				lists: api.transfer.lists(state),
				openingGroup: state.entryDraft?.pointer === true ? null : targetList(state.entryDraft),
				moveGroup: api.moveGroup,
				moveEntry: api.moveEntry,
			}),
		}),
		group: slot<{ value: string }>({
			props: { value: "string" },
			attrs: (state, { api, key }) => ({
				"data-moving": api.reorder.moving(state, key) ? "" : undefined,
				"data-dragging": api.reorder.dragging(state, key) ? "" : undefined,
				"data-receiving": targetList(state.entryDraft) === key ? "" : undefined,
			}),
			bind: (el, part) => {
				const unbindGroup = part.api.reorder.bind(el, part);
				const unbindList = part.api.transfer.bindList(el, part.key);
				return () => {
					unbindGroup();
					unbindList();
				};
			},
		}),
		list: slot<{ value: string }>({
			props: { value: "string" },
			attrs: (state, { key }) => ({
				"data-receiving": targetList(state.entryDraft) === key ? "" : undefined,
			}),
			bind: (el, { api, key }) => api.transfer.bindList(el, key),
		}),
		entry: slot<{ value: string }>({
			props: { value: "string" },
			attrs: (state, { api, key }) => ({
				"data-moving": api.transfer.moving(state, key) ? "" : undefined,
				"data-dragging": api.transfer.dragging(state, key) ? "" : undefined,
			}),
			bind: (el, { api, key }) => api.transfer.bindItem(el, key),
		}),
		"group-handle": slot<{ value: string }>({
			props: { value: "string" },
			on: {
				keydown: (event, { api, key }) => {
					api.reorder.keydown(event, key);
				},
				pointerdown: (event, { api, key }) => api.reorder.pointerdown(event, key),
			},
		}),
		"entry-handle": slot<{ value: string }>({
			props: { value: "string" },
			on: {
				keydown: (event, { api, key }) => {
					api.transfer.keydown(event, key);
				},
				pointerdown: (event, { api, key }) => api.transfer.pointerdown(event, key),
			},
		}),
	}),
});

export const catalogOrder = createParts(catalog, {
	root: "div",
	group: "div",
	list: "div",
	entry: "div",
	"group-handle": "button",
	"entry-handle": "button",
});

export function byPosition<T extends { position: number; name: string }>(a: T, b: T) {
	return a.position - b.position || a.name.localeCompare(b.name);
}
