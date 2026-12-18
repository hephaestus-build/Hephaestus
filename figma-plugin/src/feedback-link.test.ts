import assert from "node:assert/strict";
import { test } from "node:test";

import {
	feedbackFileId,
	feedbackLinkKey,
	FILE_ID_KEY,
	type FileIdStore,
	randomFileId,
} from "./feedback-link.ts";

const origin = "https://hephaestus.build";

await test("feedbackLinkKey: the same node id in two files gives two keys", () => {
	const first = feedbackLinkKey(origin, "fileA", "2:15");
	const second = feedbackLinkKey(origin, "fileB", "2:15");
	assert.notEqual(first, undefined);
	assert.notEqual(second, undefined);
	assert.notEqual(first, second);
	assert.equal(first, feedbackLinkKey(origin, "fileA", "2:15"));
});

await test("feedbackLinkKey: two nodes of one file, and two origins, give different keys", () => {
	assert.notEqual(
		feedbackLinkKey(origin, "fileA", "2:15"),
		feedbackLinkKey(origin, "fileA", "2:16"),
	);
	assert.notEqual(
		feedbackLinkKey(origin, "fileA", "2:15"),
		feedbackLinkKey("https://staging.hephaestus.build", "fileA", "2:15"),
	);
});

await test("feedbackLinkKey: a file and a node cannot run into each other", () => {
	assert.notEqual(feedbackLinkKey(origin, "a:b", "c"), feedbackLinkKey(origin, "a", "b:c"));
});

await test("feedbackLinkKey: a missing file ID gives no key", () => {
	assert.equal(feedbackLinkKey(origin, undefined, "2:15"), undefined);
	assert.equal(feedbackLinkKey(origin, "", "2:15"), undefined);
});

/** A document's plugin data, as Figma keeps it per plugin: an unset key reads as the empty string. */
function documentData(): FileIdStore & { data: Map<string, string> } {
	const data = new Map<string, string>();
	return {
		data,
		getPluginData: (key) => data.get(key) ?? "",
		setPluginData: (key, value) => {
			data.set(key, value);
		},
	};
}

await test("feedbackFileId: a file gets its ID once, and reads it back after that", () => {
	const file = documentData();
	assert.equal(feedbackFileId(file), undefined, "reading alone creates nothing");
	const created = feedbackFileId(file, () => "id-1");
	assert.equal(created, "id-1");
	assert.equal(file.data.get(FILE_ID_KEY), "id-1");
	assert.equal(
		feedbackFileId(file, () => "id-2"),
		"id-1",
	);
	assert.equal(feedbackFileId(file), "id-1");
});

await test("feedbackFileId: a link stored in one file opens there, and not from the same node in another file", () => {
	const first = documentData();
	const second = documentData();
	const stored = feedbackLinkKey(
		origin,
		feedbackFileId(first, () => "id-1"),
		"2:15",
	);
	assert.equal(feedbackLinkKey(origin, feedbackFileId(first), "2:15"), stored);
	assert.equal(feedbackLinkKey(origin, feedbackFileId(second), "2:15"), undefined);
	assert.notEqual(
		feedbackLinkKey(
			origin,
			feedbackFileId(second, () => "id-2"),
			"2:15",
		),
		stored,
	);
});

await test("feedbackFileId: a file that refuses the read or the write has no ID", () => {
	const refusesWrite: FileIdStore = {
		getPluginData: () => "",
		setPluginData: () => {
			throw new Error("This file is read-only");
		},
	};
	const refusesRead: FileIdStore = {
		getPluginData: () => {
			throw new Error("No access");
		},
		setPluginData: () => undefined,
	};
	assert.equal(
		feedbackFileId(refusesWrite, () => "id-1"),
		undefined,
	);
	assert.equal(
		feedbackFileId(refusesRead, () => "id-1"),
		undefined,
	);
});

await test("randomFileId: 32 hex digits, different for different random draws", () => {
	assert.match(randomFileId(), /^[\da-f]{32}$/u);
	assert.equal(
		randomFileId(() => 0),
		"0".repeat(32),
	);
	assert.notEqual(
		randomFileId(() => 0.5),
		randomFileId(() => 0.25),
	);
});
