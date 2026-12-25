import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

import type { SelectionDocument } from "./capture.ts";
import type { FakeNode } from "./figma-fake.ts";
import {
	boards,
	hiddenSection,
	journeyMap,
	looseTable,
	nestedSections,
	tableInSection,
} from "./harness-boards.ts";
import { buildFolder, widgetExpected } from "./harness-build.ts";
import { cardClick, countDisagreements, lastPosted, preview } from "./harness-checks.ts";
import { figmaHost, type Host } from "./harness-host.ts";
import { selectionLabel } from "./preview.ts";

const folder = buildFolder();
const plugin = readFileSync(path.join(folder, "code.js"), "utf8");
const widgetPath = path.join(folder, "widget", "code.js");

/** A host with every synthetic board, running the plugin's built main thread. */
function started(): Host {
	const host = figmaHost({ board: boards() });
	host.run(plugin);
	return host;
}

function node(host: Host, id: string): FakeNode {
	const found = host.node(id);
	assert.ok(found, `the board has ${id}`);
	return found;
}

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null;
}

function last(host: Host, type: string): Record<string, unknown> {
	const found = lastPosted(host, type);
	assert.ok(found, `the bundle posted a ${type} message`);
	return found;
}

function isDocument(value: unknown): value is SelectionDocument {
	return isRecord(value) && Array.isArray(value.elements);
}

/** Every test ends here: the bundle read no `figma` member that the harness lacks. */
function noneMissing(host: Host) {
	assert.deepEqual([...host.missing], [], "the bundle read figma members that the harness lacks");
}

function ids(nodes: readonly unknown[]): unknown[] {
	return nodes.map((selected) => (isRecord(selected) ? selected.id : undefined));
}

await test("the built plugin opens its panel and reports the selection", () => {
	const host = started();
	assert.equal(host.showUi.length, 1);
	assert.equal(host.showUi[0]?.html, "<html></html>");
	assert.deepEqual(last(host, "selection").summary, { kind: "EMPTY" });
	assert.equal(host.handlers("selectionchange"), 1);
	noneMissing(host);
});

const SELECTIONS: readonly [string, (host: Host) => readonly unknown[]][] = [
	["a journey map", (host) => [node(host, journeyMap().id)]],
	["a table in a section", (host) => [node(host, tableInSection().id)]],
	["a table on the canvas", (host) => [node(host, looseTable().id)]],
	["nested sections", (host) => [node(host, nestedSections().id)]],
	["a hidden section", (host) => [node(host, hiddenSection().id)]],
	[
		"two sections at once",
		(host) => [node(host, journeyMap().id), node(host, tableInSection().id)],
	],
];

for (const [name, selection] of SELECTIONS) {
	await test(`${name}: the preview captures it without an error`, async () => {
		const host = started();
		const { preview: sent } = await preview(host, selection(host));
		assert.equal(typeof sent, "object", JSON.stringify(sent));
		noneMissing(host);
	});
	await test(`${name}: the panel counts what the preview sends`, async () => {
		const host = started();
		assert.deepEqual(countDisagreements(await preview(host, selection(host))), []);
		noneMissing(host);
	});
}

await test("the preview says whether the selection holds the whole page", async () => {
	const host = started();
	const page = boards();
	const extent = async (selected: readonly string[]) => {
		await preview(
			host,
			selected.map((id) => node(host, id)),
		);
		const { result } = last(host, "preview");
		return isRecord(result) ? result.extent : undefined;
	};
	assert.equal(await extent([journeyMap().id]), "PART_OF_PAGE");
	assert.equal(await extent(page.map(({ id }) => id)), "WHOLE_PAGE");
	noneMissing(host);
});

await test("a selected table cell: Figma gives it with its table as parent, and the preview does not fail", async () => {
	const host = started();
	const table = node(host, looseTable().id);
	host.select([table.cellAt?.(1, 2)]);
	await host.send({ type: "preview", excluded: [], headers: [] });
	assert.equal(last(host, "preview").type, "preview");
	noneMissing(host);
});

await test("Show in file selects the cited notes", async () => {
	const host = started();
	await host.send({ type: "show", id: 7, nodes: ["1:3", "1:4"] });
	assert.deepEqual(last(host, "shown"), { type: "shown", id: 7, result: "shown" });
	assert.deepEqual(ids(host.selection()), ["1:3", "1:4"]);
	noneMissing(host);
});

/** What the panel sends after a review of this node exists. */
function reviewed(section: Pick<FakeNode, "id">) {
	return { type: "reviewed", node: section.id, source: SOURCE };
}

/** The key that Hephaestus stored with the submission. */
const SOURCE = "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88";

const sourceOf = (section: FakeNode) => section.getSharedPluginData("hephaestus", "source");

await test("a review gives the reviewed section the review button, and the panel can remove it", async () => {
	const host = started();
	const section = node(host, tableInSection().id);
	host.select([section]);
	await host.fire("noop");
	assert.equal(last(host, "selection").relaunch, false);
	assert.deepEqual(section.getRelaunchData(), {});

	await host.send(reviewed(section));
	assert.deepEqual(last(host, "marked"), { type: "marked", added: true });
	assert.deepEqual(Object.keys(section.getRelaunchData()), ["review"]);
	assert.equal(sourceOf(section), SOURCE);
	host.select([section]);
	await host.fire("noop");
	assert.equal(last(host, "selection").relaunch, true);

	await host.send({ type: "remove-relaunch" });
	assert.deepEqual(section.getRelaunchData(), {});
	assert.equal(sourceOf(section), "");
	assert.equal(last(host, "selection").relaunch, false);
	assert.equal(lastPosted(host, "relaunch-refused"), undefined);
	noneMissing(host);
});

/** What a fresh host asks after the button of a section that holds this shared data opened the plugin. */
async function relaunchedWith(sharedPluginData?: Record<string, Record<string, string>>) {
	const section = { ...tableInSection(), relaunchData: { review: "" }, sharedPluginData };
	const host = figmaHost({ board: [section], command: "review" });
	host.select([node(host, section.id)]);
	host.run(plugin);
	await host.fire("noop");
	noneMissing(host);
	return lastPosted(host, "relaunched");
}

await test("the review button asks for the feedback of the section's key on any device, and a copy without the key asks nothing", async () => {
	assert.deepEqual(await relaunchedWith({ hephaestus: { source: SOURCE } }), {
		type: "relaunched",
		source: SOURCE,
	});
	assert.equal(await relaunchedWith(), undefined);
});

await test("when the reviewed section is gone, the panel hears that it has no button", async () => {
	const host = started();
	await host.send(reviewed({ id: "8:999" }));
	assert.deepEqual(last(host, "marked"), { type: "marked", added: false });
	noneMissing(host);
});

await test("the preview names a section's table by its grid", async () => {
	const host = started();
	await preview(host, [node(host, tableInSection().id)]);
	const { result } = last(host, "preview");
	assert.ok(isRecord(result) && isDocument(result.document), "the preview has a document");
	assert.equal(
		selectionLabel(result.document),
		"Table in a section · Table, 2 rows × 2 columns · 2 notes",
	);
	noneMissing(host);
});

await test("in a Figma Design file the built plugin says at once that it reads only FigJam", () => {
	const host = figmaHost({ board: [], editorType: "figma" });
	host.run(plugin);
	assert.deepEqual(last(host, "selection").summary, { kind: "NOT_FIGJAM" });
	noneMissing(host);
});

for (const [name, selected] of [
	["no node", []],
	["two nodes", [tableInSection().id, journeyMap().id]],
] as const) {
	await test(`with ${name} selected, the panel cannot remove the review button`, async () => {
		const host = started();
		const section = node(host, tableInSection().id);
		await host.send(reviewed(section));
		host.select(selected.map((id) => node(host, id)));
		await host.send({ type: "remove-relaunch" });
		assert.deepEqual(last(host, "relaunch-refused"), { type: "relaunch-refused", by: "selection" });
		assert.equal(last(host, "selection").relaunch, false);
		assert.deepEqual(Object.keys(section.getRelaunchData()), ["review"]);
		noneMissing(host);
	});
}

await test(
	"the built widget registers one card, and a click selects its section and opens the panel",
	{
		skip: widgetExpected(folder) ? false : "this checkout has no widget",
	},
	async () => {
		const card = { id: "9:1", type: "WIDGET" };
		const host = figmaHost({
			board: [{ ...journeyMap(), children: [...(journeyMap().children ?? []), card] }],
		});
		host.run(readFileSync(widgetPath, "utf8"));
		assert.equal(host.registered.length, 1);
		const clicked = host.click(() => {
			const onClick = cardClick(host);
			assert.ok(onClick, "the card has an onClick handler");
			return onClick();
		});
		await host.fire("noop");
		assert.deepEqual(ids(host.selection()), ["1:1"]);
		assert.equal(host.showUi.length, 1);
		assert.ok(host.panelOpen(), "the panel stays open after the click handler returns");
		await host.closePanel();
		await clicked;
		assert.equal(host.panelOpen(), false);
		noneMissing(host);
	},
);

await test(
	"a second click on the card keeps the open panel, with one set of handlers",
	{
		skip: widgetExpected(folder) ? false : "this checkout has no widget",
	},
	async () => {
		const card = { id: "9:1", type: "WIDGET" };
		const host = figmaHost({
			board: [{ ...journeyMap(), children: [...(journeyMap().children ?? []), card] }],
		});
		host.run(readFileSync(widgetPath, "utf8"));
		let ended = 0;
		const click = async () => {
			await host.click(() => {
				const onClick = cardClick(host);
				assert.ok(onClick, "the card has an onClick handler");
				return onClick();
			});
			ended += 1;
		};
		const first = click();
		await host.fire("noop");
		const second = click();
		await host.fire("noop");
		assert.equal(host.showUi.length, 1, "the second click opens no second window");
		assert.ok(host.panelOpen(), "the panel stays open");
		assert.equal(ended, 0, "no click ends while its panel is open");
		assert.equal(host.handlers("selectionchange"), 1);
		assert.equal(host.handlers("message"), 1);
		await host.closePanel();
		await Promise.all([first, second]);
		assert.equal(ended, 2);
		noneMissing(host);
	},
);
