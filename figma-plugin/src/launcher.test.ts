import assert from "node:assert/strict";
import { test } from "node:test";

import { enclosingSection, launcherCard, type LauncherApi } from "./launcher.ts";

interface FakeNode {
	readonly name: string;
	readonly type: string;
	readonly parent: FakeNode | null;
}

function node(name: string, type: string, parent: FakeNode | null): FakeNode {
	return { name, type, parent };
}

await test("the card finds the nearest section that holds it", () => {
	const page = node("Page", "PAGE", null);
	const outer = node("Outer", "SECTION", page);
	const inner = node("Inner", "SECTION", outer);
	const group = node("Group", "GROUP", inner);
	assert.equal(enclosingSection(node("Card", "WIDGET", group))?.name, "Inner");
	assert.equal(enclosingSection(node("Card", "WIDGET", outer))?.name, "Outer");
});

await test("a card outside every section finds none, and never counts itself", () => {
	const page = node("Page", "PAGE", null);
	assert.equal(enclosingSection(node("Card", "WIDGET", page)), undefined);
	assert.equal(enclosingSection(node("Section", "SECTION", page)), undefined);
});

interface Element {
	type: unknown;
	props: Record<string, unknown> | null;
	children: unknown[];
}

/** A widget API that records each member the card reads, so a synced-state hook would show up. */
function recordingApi(widgetId: string) {
	const read = new Set<string>();
	const api = {
		h: (type: unknown, props: Record<string, unknown> | null, ...children: unknown[]): Element => ({
			type,
			props,
			children,
		}),
		AutoLayout: "AutoLayout",
		Image: "Image",
		Text: "Text",
		useWidgetId: () => widgetId,
		useSyncedState: () => assert.fail("The card keeps no synced state."),
		useSyncedMap: () => assert.fail("The card keeps no synced map."),
	};
	const proxy = new Proxy(api, {
		get(target, key, receiver) {
			read.add(String(key));
			const value: unknown = Reflect.get(target, key, receiver);
			return value;
		},
	}) satisfies LauncherApi<Element>;
	return { api: proxy, read };
}

function texts(child: unknown): string[] {
	if (typeof child === "string") {
		return [child];
	}
	if (typeof child === "object" && child !== null && "children" in child) {
		return Array.isArray(child.children) ? child.children.flatMap(texts) : [];
	}
	return [];
}

await test("the card says what it does and keeps no state on the board", async () => {
	const { api, read } = recordingApi("12:34");
	const opened: string[] = [];
	const render = launcherCard(api, "data:image/png;base64,", async (id) => {
		opened.push(id);
	});

	const card = render();

	assert.deepEqual(texts(card), [
		"Get feedback from Hephaestus",
		"Opens Hephaestus for this section",
	]);
	assert.deepEqual(read, new Set(["h", "AutoLayout", "Image", "Text", "useWidgetId"]));
	const onClick: unknown = card.props?.onClick;
	assert.ok(typeof onClick === "function");
	await Reflect.apply(onClick, undefined, []);
	assert.deepEqual(opened, ["12:34"]);
});
