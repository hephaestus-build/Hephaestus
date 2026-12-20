import {
	announce,
	type ChangeDetails,
	createChange,
	createRovingFocus,
	definePrimitive,
	selects,
	spatialMove,
} from "@ui-sdk/core";
import { fuzzyScore } from "@ui-sdk/core/text-match";
import { createParts } from "@ui-sdk/react/primitive";

export interface VisualGridItem {
	value: string;
	label: string;
}

interface VisualGridOptions {
	/** Every choice. The grid reads them once, when it mounts. */
	items: readonly VisualGridItem[];
	value: string;
	onValueChange?: (
		value: string,
		details: ChangeDetails<"item-press" | "search-enter" | "imperative">,
	) => void;
}

interface VisualGridState {
	items: readonly VisualGridItem[];
	/** The items that match the search, best first. */
	found: readonly VisualGridItem[];
	value: string;
	query: string;
	stop: string | null;
	focused: string | null;
	hovered: string | null;
}

function findItems(items: readonly VisualGridItem[], query: string) {
	if (!query.trim()) {
		return items;
	}
	return items
		.map((item) => ({ item, score: fuzzyScore(item.label, query) }))
		.filter(({ score }) => score > 0)
		.sort((a, b) => b.score - a.score)
		.map(({ item }) => item);
}

/** The item that Enter in the search chooses. */
function bestMatch(state: VisualGridState) {
	return state.query.trim() ? state.found[0] : undefined;
}

function foundMessage(count: number) {
	if (count === 0) {
		return "No matches";
	}
	return count === 1 ? "1 match" : `${count} matches`;
}

export const visualGrid = definePrimitive({
	name: "visual-grid",
	options: { items: "value", value: "string", onValueChange: "callback" },
	controlled: ["value"],
	state: ({ items, value }: VisualGridOptions): VisualGridState => ({
		items,
		found: items,
		value,
		query: "",
		stop: null,
		focused: null,
		hovered: null,
	}),
	sync: ({ value }) => ({ value }),
	api: (context) => {
		const { store } = context;
		const change = createChange(context);
		const roving = createRovingFocus<VisualGridState, { value: string }>(context, {
			slot: "item",
			key: "stop",
			move: spatialMove(),
			remember: false,
			preferred: (item) => item.key === store.get().value,
			claims: (state, item) => {
				const stop = state.found.find(({ value }) => value === state.value) ?? state.found[0];
				return item.key === stop?.value;
			},
		});
		return {
			roving,
			setValue: (value: string) => change("value", value, { reason: "imperative" }),
			pick: (value: string, reason: "item-press" | "search-enter", event?: Event) => {
				change("value", value, { reason, event });
			},
			search: (query: string) => {
				const found = findItems(store.get().items, query);
				store.set({ query, found });
				announce(foundMessage(found.length));
			},
		};
	},
	agent: { actions: ["setValue"], closed: true },
	slots: (slot) => ({
		root: slot({ role: "group" }),
		name: slot<object, { label: string | undefined }>({
			state: (state) => {
				const shown = state.hovered ?? state.focused ?? bestMatch(state)?.value ?? state.value;
				return { label: state.items.find(({ value }) => value === shown)?.label };
			},
		}),
		search: slot({
			attrs: (state) => ({ type: "search", value: state.query, autocomplete: "off" }),
			on: {
				input: (event, { api }) => {
					if (event.target instanceof HTMLInputElement) {
						api.search(event.target.value);
					}
				},
				keydown: (event, { api, store }) => {
					if (event.key === "ArrowDown") {
						const [first] = store.get().found;
						if (first) {
							event.preventDefault();
							api.roving.focus(first.value);
						}
					} else if (event.key === "Enter") {
						// The grid can sit in a form, which Enter in a text field would submit. So an empty
						// search, which has no best match, does nothing on purpose.
						event.preventDefault();
						const best = bestMatch(store.get());
						if (best) {
							api.pick(best.value, "search-enter", event);
						}
					}
				},
			},
		}),
		items: slot<object, { found: readonly VisualGridItem[]; query: string }>({
			state: ({ found, query }) => ({ found, query }),
			on: { pointerleave: (_event, { store }) => store.set({ hovered: null }) },
		}),
		item: slot<{ value: string }>({
			props: { value: "string" },
			selects: selects({ stop: ({ key }) => [key, null] }),
			attrs: (state, part) => ({
				type: "button",
				tabindex: part.api.roving.tabIndex(state, part),
				"aria-pressed": String(state.value === part.key),
				"data-pressed": state.value === part.key ? "" : undefined,
				"data-highlighted":
					state.focused === null && bestMatch(state)?.value === part.key ? "" : undefined,
			}),
			press: ({ api, key }, event) => api.pick(key, "item-press", event),
			on: {
				keydown: (event, { el, api }) => {
					if (el) {
						api.roving.keydown(event, el);
					}
				},
				pointerenter: (_event, { store, key }) => store.set({ hovered: key }),
				focus: (_event, { store, key }) => store.set({ focused: key }),
				blur: (_event, { store }) => store.set({ focused: null }),
			},
			bind: (el, part) => part.api.roving.bind(el, part),
		}),
	}),
});

/** One choice from a grid of icons or colors, for a picker whose options are told apart by sight. */
export const VisualGrid = createParts(visualGrid, {
	root: "div",
	name: "span",
	search: "input",
	items: "div",
	item: "button",
});
