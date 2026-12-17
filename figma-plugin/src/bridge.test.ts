import assert from "node:assert/strict";
import { test } from "node:test";

import { isHostFrame, type HostFrame } from "./bridge.ts";
import { parseSessionMessage, parseStorageReply } from "./session-storage.ts";

const pairingId = "10e2a861-3c36-46e6-957f-5b2745342543";
const session = { pairingId, revision: 1, refreshToken: "sample-refresh" };

function frame(parent?: HostFrame, top?: HostFrame): HostFrame {
	const stub: HostFrame = {
		get parent() {
			return parent ?? stub;
		},
		get top() {
			return top ?? stub;
		},
	};
	return stub;
}

await test("only the Figma frame ancestors can send storage replies to the panel", () => {
	const host = frame();
	const parent = frame(host, host);
	const panel = frame(parent, host);
	assert.equal(isHostFrame(parent, panel), true);
	assert.equal(isHostFrame(host, panel), true);
	assert.equal(isHostFrame(frame(parent, host), panel), false);
	assert.equal(isHostFrame(panel, panel), false);
	assert.equal(isHostFrame(null, panel), false);
});

await test("main validates and strips credentials outside the dedicated store command", () => {
	assert.deepEqual(
		parseSessionMessage({
			type: "session-store",
			id: 2,
			session: { ...session, accessToken: "old" },
		}),
		{
			type: "session-store",
			id: 2,
			session,
			expectedRevision: undefined,
		},
	);
	assert.deepEqual(
		parseSessionMessage({ type: "session-load", id: 2, after: { ...session, accessToken: "old" } }),
		{ type: "session-load", id: 2, after: { pairingId, revision: 1 } },
	);
	assert.equal(
		parseSessionMessage({ type: "session-load", id: 2, after: { pairingId, revision: -1 } }),
		undefined,
	);
	assert.equal(parseSessionMessage({ type: "session-store", id: 0, session }), undefined);
	assert.equal(parseSessionMessage({ type: "session-spend", id: 1, pairingId }), undefined);
	assert.deepEqual(parseSessionMessage({ type: "session-spend", id: 1, ...session }), {
		type: "session-spend",
		id: 1,
		pairingId,
		revision: 1,
	});
	assert.equal(
		parseSessionMessage({ type: "session-clear", id: 1, pairingId: "invalid" }),
		undefined,
	);
	assert.deepEqual(parseSessionMessage({ type: "open-notice", session }), { type: "open-notice" });
});

await test("only a valid load reply can deliver a refresh token to the panel", () => {
	assert.deepEqual(
		parseStorageReply({
			type: "session-loaded",
			id: 2,
			session: { ...session, accessToken: "old" },
		}),
		{
			type: "session-loaded",
			id: 2,
			session,
		},
	);
	assert.equal(
		parseStorageReply({ type: "session-checked", id: 2, current: true, session }),
		undefined,
	);
	assert.equal(
		parseStorageReply({ type: "session-spent", id: 2, current: true, session }),
		undefined,
	);
	assert.equal(
		parseStorageReply({ type: "session-loaded", id: 2, session: { ...session, refreshToken: 1 } }),
		undefined,
	);
	assert.equal(parseStorageReply({ type: "session-loaded", id: -1, session }), undefined);
});
