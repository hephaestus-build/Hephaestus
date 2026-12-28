import assert from "node:assert/strict";
import { test } from "node:test";

import {
	addReviewRelaunch,
	answerBoard,
	type CapabilityNode,
	claimBoardKey,
	hasReviewRelaunch,
	inspectNode,
	readBoard,
	removeReviewRelaunch,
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

await test("node capability guard: stores the command with a static description and no data", () => {
	const node = capableNode();
	assert.equal(addReviewRelaunch(node), true);
	assert.deepStrictEqual(node.writes, [{ review: "Opens Hephaestus on the selected work" }]);
	assert.deepStrictEqual(inspectNode(node).relaunchCommands, ["review"]);
});

await test("node capability guard: sees whether the node carries the button, and never throws", () => {
	const node = capableNode();
	assert.equal(hasReviewRelaunch(node), false);
	addReviewRelaunch(node);
	assert.equal(hasReviewRelaunch(node), true);
	assert.equal(hasReviewRelaunch(bareNode("TABLE_CELL")), false);
	assert.equal(
		hasReviewRelaunch({
			type: "TABLE",
			getRelaunchData: () => {
				throw new Error("refused");
			},
		}),
		false,
	);
	// Another plugin's command is not ours: Figma shows each plugin only its own, but the name still has to match.
	assert.equal(
		hasReviewRelaunch({ type: "SECTION", getRelaunchData: () => ({ other: "" }) }),
		false,
	);
});

await test("node capability guard: removes the button with an empty object", () => {
	const node = capableNode();
	addReviewRelaunch(node);
	assert.equal(removeReviewRelaunch(node), true);
	assert.deepStrictEqual(node.writes.at(-1), {});
	assert.equal(hasReviewRelaunch(node), false);
});

await test("node capability guard: a node without the method or a refused removal reports instead of throwing", () => {
	assert.equal(removeReviewRelaunch(bareNode("TABLE_CELL")), false);
	assert.equal(
		removeReviewRelaunch({
			type: "TABLE",
			setRelaunchData: () => {
				throw new Error("refused");
			},
		}),
		false,
	);
});

/** A page that holds shared plugin data, keyed by namespace and key, as Figma keeps it. */
function page(id: string, shared = new Map<string, string>()) {
	return {
		type: "PAGE",
		id,
		shared,
		getSharedPluginData: (namespace: string, key: string) =>
			shared.get(`${namespace}/${key}`) ?? "",
		setSharedPluginData: (namespace: string, key: string, value: string) => {
			shared.set(`${namespace}/${key}`, value);
		},
	};
}

const first = "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88";
const second = "6a1d3b5c-2e4f-4a8b-9c0d-1e2f3a4b5c6d";

const FILE = "Riverside Loop · journey map";

await test("board key: a page keeps the first key it gets", () => {
	const board = page("0:1");
	assert.equal(readBoard(board, FILE), undefined);
	assert.equal(claimBoardKey(board, FILE, first), first);
	assert.equal(claimBoardKey(board, FILE, second), first);
	assert.deepEqual(readBoard(board, FILE), { key: first });
	assert.equal(board.shared.size, 1);
});

await test("board key: a duplicate of the page does not read the feedback of the original", () => {
	const board = page("0:1");
	claimBoardKey(board, FILE, first);
	const duplicate = page("7:1", new Map(board.shared));
	assert.equal(readBoard(duplicate, FILE), undefined);
	assert.equal(claimBoardKey(duplicate, FILE, second), second);
	assert.deepEqual(readBoard(board, FILE), { key: first });
});

await test("board key: a page that refuses, or a value of another shape, has none", () => {
	const refusing = {
		type: "PAGE",
		id: "0:1",
		getSharedPluginData: () => "",
		setSharedPluginData: () => {
			throw new Error("refused");
		},
	};
	assert.equal(claimBoardKey(refusing, FILE, first), undefined);
	assert.equal(claimBoardKey({ type: "PAGE", id: "0:1" }, FILE, first), undefined);
	const foreign = page("0:1", new Map([["hephaestus/board", `workspace/autumn 0:1 ${FILE}`]]));
	assert.equal(readBoard(foreign, FILE), undefined);
});

await test("board key: a file with another name gives no key until a person says what it is", () => {
	const board = page("0:1");
	claimBoardKey(board, FILE, first);
	const copy = page("0:1", new Map(board.shared));
	const name = `${FILE} (Copy)`;
	assert.deepEqual(readBoard(copy, name), { copyOf: FILE });
	assert.equal(claimBoardKey(copy, name, second), undefined);
	assert.deepEqual(readBoard(copy, name), { copyOf: FILE });
	answerBoard(copy, name, first, second);
	assert.deepEqual(readBoard(copy, name), { copyOf: FILE });
	answerBoard(copy, name, FILE, second);
	assert.deepEqual(readBoard(copy, name), { key: second });
	assert.deepEqual(readBoard(board, FILE), { key: first });
	answerBoard(board, "Riverside Loop 2027", FILE);
	assert.deepEqual(readBoard(board, "Riverside Loop 2027"), { key: first });
});

await test("board key: a second answer to the same question leaves the first in place", () => {
	const copy = page("0:1", new Map([["hephaestus/board", `${first} 0:1 ${FILE}`]]));
	const name = `${FILE} (Copy)`;
	answerBoard(copy, name, FILE, second);
	const late = "9b8c7d6e-5f4a-4b3c-8d2e-1f0a9b8c7d6e";
	answerBoard(copy, name, FILE, late);
	assert.deepEqual(readBoard(copy, name), { key: second });
	answerBoard(copy, name, second, late);
	assert.deepEqual(readBoard(copy, name), { key: late });
});
