import assert from "node:assert/strict";
import { test } from "node:test";

import { cardClick } from "./harness-checks.ts";
import { figmaHost, type Host } from "./harness-host.ts";

/** A widget whose card runs `onClick`, a function written in the bundle's own JavaScript. */
function widgetHost(onClick: string): Host {
	const host = figmaHost({ board: [] });
	host.run(
		`figma.widget.register(() => figma.widget.h(figma.widget.AutoLayout, { onClick: ${onClick} }));`,
	);
	return host;
}

async function click(host: Host): Promise<void> {
	const onClick = cardClick(host);
	assert.ok(onClick, "the card has an onClick handler");
	await host.click(onClick);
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
		figma.on("selectionchange", () => figma.notify("selection"));
	})`);
	const clicked = click(host);
	await host.fire("noop");
	assert.ok(host.panelOpen());
	await host.closePanel();
	await clicked;
	assert.equal(host.panelOpen(), false);
	host.select([]);
	await host.fire("noop");
	assert.deepEqual(host.notices, ["closed"]);
});

await test("closePlugin ends a click whose promise is pending", async () => {
	const host = widgetHost(
		"() => new Promise(() => { figma.showUI(__html__); figma.closePlugin(); })",
	);
	await click(host);
	assert.equal(host.panelOpen(), false);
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

await test("a widget that registers twice fails", () => {
	const host = figmaHost({ board: [] });
	assert.throws(() => {
		host.run("figma.widget.register(() => null); figma.widget.register(() => null);");
	}, /registered a second time/u);
});
