import assert from "node:assert/strict";
import { test } from "node:test";

import {
	addReviewRelaunch,
	type CapabilityNode,
	inspectNode,
	readSourceKey,
	writeSourceKey,
} from "./node-capabilities.ts";

/** A node as Figma gives it for some FigJam tables and their cells: none of the relaunch or plugin-data methods. */
function bareNode(type: string): CapabilityNode {
	return { type };
}

/** A node that holds relaunch data and records every write. */
function capableNode(): CapabilityNode & { writes: Record<string, string>[] } {
	const writes: Record<string, string>[] = [];
	let data: Record<string, string> = {};
	return {
		type: "SECTION",
		writes,
		getRelaunchData: () => data,
		setRelaunchData: (next) => {
			writes.push(next);
			data = next;
		},
		getPluginDataKeys: () => [],
	};
}

await test("node capability guard: is needed: a table node can lack the method, so an unguarded call would throw", () => {
	// The fixture has no method, as Figma gave it in proof 1 of #5406: an unguarded call would throw a TypeError there.
	const method: unknown = Reflect.get(bareNode("TABLE"), "setRelaunchData");
	assert.equal(method, undefined);
});

await test("node capability guard: inspects a table and its cell without the methods, and reports instead of throwing", () => {
	for (const node of [bareNode("TABLE"), bareNode("TABLE_CELL")]) {
		assert.deepStrictEqual(inspectNode(node), {
			relaunchReadable: false,
			relaunchWritable: false,
			relaunchCommands: [],
			pluginDataKeys: [],
		});
	}
});

await test("node capability guard: writes nothing to a node without the method", () => {
	assert.equal(addReviewRelaunch(bareNode("TABLE_CELL")), false);
});

await test("node capability guard: catches a refused write", () => {
	const node: CapabilityNode = {
		type: "TABLE",
		setRelaunchData: () => {
			throw new Error("refused");
		},
	};
	assert.equal(addReviewRelaunch(node), false);
});

await test("node capability guard: stores only the command, with no description", () => {
	const node = capableNode();
	assert.equal(addReviewRelaunch(node), true);
	assert.deepStrictEqual(node.writes, [{ review: "" }]);
	assert.deepStrictEqual(inspectNode(node).relaunchCommands, ["review"]);
});

/** A node that holds shared plugin data, keyed by namespace and key, as Figma keeps it. */
function sharedNode(): CapabilityNode & { shared: Map<string, string> } {
	const shared = new Map<string, string>();
	return {
		type: "SECTION",
		shared,
		getSharedPluginData: (namespace, key) => shared.get(`${namespace}/${key}`) ?? "",
		setSharedPluginData: (namespace, key, value) => {
			shared.set(`${namespace}/${key}`, value);
		},
	};
}

const first = "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88";
const again = "6a1d3b5c-2e4f-4a8b-9c0d-1e2f3a4b5c6d";

await test("source key: the newest submission's key replaces the one before, and nothing else is written", () => {
	const node = sharedNode();
	assert.equal(readSourceKey(node), undefined);
	assert.equal(writeSourceKey(node, first), true);
	assert.equal(readSourceKey(node), first);
	assert.equal(writeSourceKey(node, again), true);
	assert.equal(readSourceKey(node), again);
	assert.deepStrictEqual([...node.shared], [["hephaestus/source", again]]);
});

await test("source key: a node without the methods, or one that refuses, reads none and writes nothing", () => {
	const table = bareNode("TABLE");
	assert.equal(writeSourceKey(table, first), false);
	assert.equal(readSourceKey(table), undefined);
	const refusing: CapabilityNode = {
		type: "TABLE",
		getSharedPluginData: () => {
			throw new Error("refused");
		},
		setSharedPluginData: () => {
			throw new Error("refused");
		},
	};
	assert.equal(writeSourceKey(refusing, first), false);
	assert.equal(readSourceKey(refusing), undefined);
});

await test("source key: a value that another plugin wrote in another shape is no key", () => {
	const node = sharedNode();
	node.shared.set("hephaestus/source", "workspace/autumn/team/1");
	assert.equal(readSourceKey(node), undefined);
});
