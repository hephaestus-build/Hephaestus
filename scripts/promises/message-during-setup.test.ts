import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { asArray, asRecord } from "../lib/json.ts";
import { reviewedWorkspace } from "./reviewed-workspace.ts";
import { marker } from "./server.ts";
import { whileSkippingTheSetup } from "./state.ts";

void test("a message sent while the member skips the setup starts one turn", async () => {
	const {
		people: { colleague },
		workspace,
		place,
	} = await reviewedWorkspace();
	await colleague.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	const requestId = randomUUID();
	const text = marker("question");
	const at = `${place}/mentoring/conversations/main`;
	const answer = await whileSkippingTheSetup(workspace, colleague, async () =>
		colleague.request("POST", `${at}/turns`, { requestId, text }),
	);
	assert.equal(answer.status, 200, answer.text);

	const page = asRecord(await colleague.json("GET", `${at}/entries`), "messages");
	const messages = asArray(page.content, "messages").map((row) => asRecord(row, "message"));
	assert.deepEqual(
		messages.filter((message) => message.text === text).map((message) => message.requestId),
		[requestId],
	);
	// The stand-in leaves the answer open. This is the colleague's first question.
	const conversation = asRecord(await colleague.json("GET", at), "conversation");
	assert.deepEqual(
		asArray(conversation.activeTurns, "turns").map((row) => asRecord(row, "turn").requestId),
		[requestId],
	);
});
