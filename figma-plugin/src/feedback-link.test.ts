import assert from "node:assert/strict";
import { test } from "node:test";

import { feedbackLinkKey } from "./feedback-link.ts";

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

await test("feedbackLinkKey: a missing file key gives no key", () => {
	assert.equal(feedbackLinkKey(origin, undefined, "2:15"), undefined);
	assert.equal(feedbackLinkKey(origin, "", "2:15"), undefined);
});
