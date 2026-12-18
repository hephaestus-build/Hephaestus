import assert from "node:assert/strict";
import { test } from "node:test";

import { cardClick } from "./harness-checks.ts";
import { figmaHost, type Host, type HostOptions, type RootPluginData } from "./harness-host.ts";

/** A widget whose card runs `onClick`, a function written in the bundle's own JavaScript. */
function widgetHost(onClick: string): Host {
	const host = figmaHost({ board: [{ id: "1:1", type: "STICKY" }] });
	host.run(
		`figma.widget.register(() => figma.widget.h(figma.widget.AutoLayout, { onClick: ${onClick} }));`,
	);
	return host;
}

/** A click on the card: the card renders in the click's run, and its handler runs. */
async function click(host: Host): Promise<void> {
	await host.click(() => {
		const onClick = cardClick(host);
		assert.ok(onClick, "the card has an onClick handler");
		return onClick();
	});
}

/** A plugin whose code, written in the bundle's own JavaScript, runs when the host starts. */
function pluginHost(code: string): Host {
	const host = figmaHost({ board: [{ id: "1:1", type: "STICKY" }] });
	host.run(code);
	return host;
}

await test("a click handler that returns no promise ends the widget and its panel when it returns", async () => {
	const host = widgetHost("() => { figma.showUI(__html__); }");
	await click(host);
	assert.equal(host.showUi.length, 1);
	assert.equal(host.panelOpen(), false);
});

await test("a click whose promise is pending keeps the panel open until the person closes it", async () => {
	const host = widgetHost(`() => new Promise(() => {
		figma.showUI(__html__);
		figma.on("close", () => figma.notify("closed"));
	})`);
	const clicked = click(host);
	await host.fire("noop");
	assert.ok(host.panelOpen());
	await host.closePanel();
	await clicked;
	assert.equal(host.panelOpen(), false);
	assert.deepEqual(host.notices, ["closed"]);
});

await test("closePlugin ends a click whose promise is pending", async () => {
	const host = widgetHost(
		"() => new Promise(() => { figma.showUI(__html__); figma.closePlugin(); })",
	);
	await click(host);
	assert.equal(host.panelOpen(), false);
});

await test("after closePlugin, no callback runs, no timer fires, and figma refuses every read", async () => {
	const host = pluginHost(`
		figma.showUI(__html__);
		figma.on("selectionchange", () => figma.notify("selection"));
		setTimeout(() => figma.notify("timer"), 50);
		figma.closePlugin();
	`);
	host.select([host.node("1:1")]);
	await host.fire("noop");
	assert.deepEqual(host.notices, []);
	assert.equal(host.handlers("selectionchange"), 0);
	assert.throws(() => {
		host.run("figma.currentPage");
	}, /the plugin has closed/u);
});

await test("closePlugin shows its message, and a figma function kept from before refuses its call", async () => {
	const host = pluginHost(`
		figma.showUI(__html__);
		const notify = figma.notify;
		figma.closePlugin("Done");
		try {
			notify("late");
		} catch {
			globalThis.refused = true;
		}
	`);
	await host.fire("noop");
	assert.deepEqual(host.notices, ["Done"]);
});

await test("a new click starts a new run without the handlers of the run that ended", async () => {
	const host = widgetHost(`() => new Promise(() => {
		figma.showUI(__html__);
		if (globalThis.clicked === undefined) {
			globalThis.clicked = true;
			figma.on("selectionchange", () => figma.notify("selection"));
		}
	})`);
	const first = click(host);
	await host.fire("noop");
	await host.closePanel();
	await first;
	const second = click(host);
	host.select([host.node("1:1")]);
	await host.fire("noop");
	assert.deepEqual(host.notices, []);
	await host.closePanel();
	await second;
});

await test("a click's run ends with its own promise, not with the promise of an earlier click", async () => {
	const host = widgetHost(`() => new Promise((resolve) => {
		figma.showUI(__html__);
		const earlier = globalThis.finish;
		globalThis.finish = resolve;
		if (earlier !== undefined) {
			setTimeout(earlier, 50);
		}
	})`);
	const first = click(host);
	await host.fire("noop");
	await host.closePanel();
	await first;
	const second = click(host);
	await host.fire("noop");
	assert.ok(host.panelOpen(), "the panel of the second click stays open");
	await host.closePanel();
	await second;
});

await test("figma.once calls its callback the first time only", async () => {
	const host = pluginHost(`
		figma.showUI(__html__);
		figma.once("selectionchange", () => figma.notify("once"));
	`);
	host.select([host.node("1:1")]);
	await host.fire("noop");
	host.select([]);
	await host.fire("noop");
	assert.deepEqual(host.notices, ["once"]);
});

await test("a selection that the code sets fires selectionchange asynchronously", async () => {
	const host = pluginHost(`
		figma.showUI(__html__);
		figma.on("selectionchange", () => figma.notify("selection"));
		figma.currentPage.selection = [figma.currentPage.children[0]];
		figma.notify("set");
	`);
	assert.deepEqual(host.notices, ["set"]);
	await host.fire("noop");
	assert.deepEqual(host.notices, ["set", "selection"]);
});

await test("after figma.ui.close, no message goes to the panel or comes from it", async () => {
	const host = pluginHost(`
		figma.showUI(__html__);
		figma.ui.on("message", () => figma.notify("message"));
		figma.ui.close();
		figma.ui.postMessage({ type: "late" });
	`);
	await host.send({ type: "late" });
	assert.deepEqual(host.posted, []);
	assert.deepEqual(host.notices, []);
});

await test("a second showUI closes the panel that is open", async () => {
	const host = widgetHost(
		"() => new Promise(() => { figma.showUI(__html__); figma.showUI(__html__); })",
	);
	const clicked = click(host);
	await host.fire("noop");
	assert.deepEqual(host.calls, ["ui.replaced"]);
	assert.ok(host.panelOpen());
	await host.closePanel();
	await clicked;
});

await test("a test aid stricter than Figma's docs: a widget that registers twice fails", () => {
	const host = figmaHost({ board: [] });
	assert.throws(() => {
		host.run("figma.widget.register(() => null); figma.widget.register(() => null);");
	}, /a test aid refuses a second register/u);
});

/** What a plugin started with these options reads from the root: the data of "id", and its keys. */
function readRootData(options: HostOptions): string[] {
	const host = figmaHost(options);
	host.run(
		`figma.notify(JSON.stringify([figma.root.getPluginData("id"), figma.root.getPluginDataKeys()]));`,
	);
	return host.notices;
}

await test("root plugin data belongs to one file and one plugin ID", () => {
	const file: RootPluginData = new Map();
	const write = figmaHost({ board: [], rootPluginData: file });
	write.run(`figma.root.setPluginData("id", "a"); figma.root.setPluginData("gone", "b");
		figma.root.setPluginData("gone", "");`);
	assert.deepEqual(readRootData({ board: [], rootPluginData: file }), ['["a",["id"]]']);
	assert.deepEqual(readRootData({ board: [], rootPluginData: file, pluginId: "widget" }), [
		'["",[]]',
	]);
	assert.deepEqual(readRootData({ board: [] }), ['["",[]]']);
});

await test("a set selection drops a node whose ancestor is selected too", async () => {
	const host = figmaHost({
		board: [{ id: "1:1", type: "SECTION", children: [{ id: "1:2", type: "STICKY" }] }],
	});
	host.run(`figma.showUI(__html__);
		figma.currentPage.selection = [figma.currentPage.children[0], figma.currentPage.children[0].children[0]];`);
	await host.fire("noop");
	assert.deepEqual(
		host
			.selection()
			.map((node) => (typeof node === "object" && node !== null && "id" in node ? node.id : node)),
		["1:1"],
	);
});

await test("two hosts given one clientStorage run on one device", async () => {
	const device = new Map<string, unknown>();
	const first = figmaHost({ board: [], clientStorage: device });
	first.run(`figma.clientStorage.setAsync("link", "a");`);
	await first.fire("noop");
	const second = figmaHost({ board: [], clientStorage: device });
	second.run(`figma.clientStorage.getAsync("link").then((link) => figma.notify(String(link)));`);
	await second.fire("noop");
	assert.deepEqual(second.notices, ["a"]);
});
