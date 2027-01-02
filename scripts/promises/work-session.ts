/**
 * What the durable session of a piece of work decides. A model takes that decision, and no model answers in this run. So
 * this sends the decision to the server itself, by the port and with the token of the runtime. From there on the server
 * does all of it: the check, the comment, and the receipt.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";

import { asRecord, parseJson } from "../lib/json.ts";
import { eventually } from "./server.ts";
import { planned, type PlannedComment } from "./state.ts";

const { HEPHAESTUS_RUNTIME_PORT: PORT = "8098", HEPHAESTUS_RUNTIME_TOKEN: TOKEN = "" } =
	process.env;

/** The session of the work says `text` there. It fails when the server refuses. `beforeTry` runs before each try. */
export async function say(
	comment: PlannedComment,
	text: string,
	beforeTry?: () => Promise<void>,
): Promise<void> {
	const { workspaceId, itemId, problemId, accountId } = comment;
	const address = `shared:${itemId}`;
	const entry = `${problemId}|${accountId}|work`;
	const decided = async (): Promise<true | undefined> => {
		// The session decides on what it read last, and the server refuses a decision on older news.
		const n = await planned(comment);
		await beforeTry?.();
		const key = randomUUID();
		const body = {
			owner: { kind: "session", address },
			op: "say",
			key,
			request: {
				item: itemId,
				by: address,
				key,
				kind: "tell",
				covers: [entry],
				dependsOn: [],
				seen: n,
				text,
				words: { [entry]: text },
				action: { name: "comment", input: { text } },
			},
		};
		const response = await fetch(`http://127.0.0.1:${PORT}/internal/runtime/together`, {
			method: "POST",
			headers: {
				authorization: `Bearer ${TOKEN}`,
				"content-type": "application/json",
				"x-runtime-workspace": workspaceId,
				"x-runtime-owner": `session:${address}`,
				"x-runtime-principal": "system",
				"x-runtime-generation": "1",
				"x-runtime-audience": "OPERATIONAL",
			},
			body: JSON.stringify({ op: "together", key, workspace: workspaceId, body }),
		});
		// Somebody changes the workspace now, so the server asks for another try.
		if (response.status >= 500) {
			return;
		}
		const told = await response.text();
		assert.equal(response.status, 200, told);
		const answer = asRecord(parseJson(told), "the answer to the session");
		assert.equal(answer.ok, true, told);
		const { ok, reason } = asRecord(answer.value, "the decision");
		if (reason === "stale") {
			return;
		}
		assert.equal(ok, true, told);
		return true;
	};
	await eventually("the answer to the session", decided);
}
