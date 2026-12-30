import assert from "node:assert/strict";
import test from "node:test";

import type { Inbox } from "./contract.ts";
import type { Address, Source } from "./forms.ts";
import { inboxText, readOf } from "./render.ts";
import { play, type RunTurn, scenarios } from "./scenarios.ts";
import { mentorOnly, type Seat, together } from "./tools.ts";

const personOf = (session: Address) => session.slice(session.indexOf("/") + 1);
function readersOf(session: Address): Extract<Source, { readers: unknown }>["readers"] {
	if (session.startsWith("mentor:")) {
		return { people: [personOf(session)] };
	}
	const subject = session.slice(session.indexOf(":") + 1);
	return session.startsWith("work:") ? { item: subject } : { workspace: subject };
}
/** One turn over the tools alone: the inbox, the scripted acts, and `read` at the end. */
function runner(): RunTurn {
	let turns = 0;
	// The input of a turn that stopped is stored, as the session class does.
	const stopped = new Map<Address, Inbox>();
	return async (db, step) => {
		// A stopped turn runs again under its own name, so its writes have the same keys.
		const name = `turn-${String(turns)}`;
		turns += step.killed === true ? 0 : 1;
		const session = step.turn;
		const inbox = stopped.get(session) ?? db.call("inbox", { session });
		const input = inboxText(inbox, session);
		const at = { ...db.items.get("pr-7") };
		let seen = at.n ?? 0;
		const seat: Seat<null> = {
			session,
			conversation: async () => ({
				kind: "conversation",
				id: session,
				readers: readersOf(session),
			}),
			cause: async () => ({
				source: step.privately === true ? "person" : "event",
				id: name,
				root: name,
			}),
			key: async (_call, operation, request) =>
				`${session}|${name}|${operation}|${JSON.stringify(request)}`,
			done: async () => undefined,
			seen: async () => ({ n: seen, revision: at.revision ?? "" }),
			call: async (op, request) => db.call(op, request),
		};
		const tools = [
			...Object.values(together(seat)),
			...(session.startsWith("mentor:") ? Object.values(mentorOnly(seat)) : []),
		];
		for (const [index, act] of step.acts.entries()) {
			if ("meanwhile" in act) {
				act.meanwhile(db);
			} else if ("say" in act) {
				const answer = db.call("say", {
					item: "pr-7",
					key: `${session}|${name}|say|${String(index)}`,
					by: session,
					kind: "tell",
					covers: act.covers,
					dependsOn: [`thread:${act.thread}`],
					seen,
					action: { name: "comment", input: { text: act.say } },
				});
				assert.equal(answer.ok, act.stopped !== true, JSON.stringify(answer));
				if (!answer.ok) {
					seen = answer.n;
				}
			} else {
				const tool = tools.find((one) => one.name === act.tool);
				assert.ok(tool, act.tool);
				// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- a script names its tool and arguments as data
				const run = tool.run as (args: object, call: null) => Promise<string>;
				assert.match(await run(act.args, null), act.answers ?? /^(?!Refused)/u);
			}
		}
		if (step.killed === true) {
			stopped.set(session, inbox);
		} else {
			stopped.delete(session);
			db.call("read", readOf(session, inbox));
		}
		return input;
	};
}
for (const scenario of scenarios) {
	await test(`together: ${scenario.name}`, async () => {
		await play(scenario, runner());
	});
}
