// The scenarios of sessions that work together, on the session class in workerd. The model is
// scripted. A session that this package does not run takes its turn over the tools alone.

import assert from "node:assert/strict";
import { once } from "node:events";
import { z } from "zod";

import type { Database, Facts } from "#src/together/fake.ts";
import { isEmpty } from "#src/together/render.ts";
import { overTools } from "#src/together/scenario-runner.ts";
import { play, scenarios, type RunTurn, type Turn } from "#src/together/scenarios.ts";

import { accepted, World, type Call, type View } from "./session-world.ts";

const offered = z.object({
	tools: z.array(z.object({ function: z.object({ name: z.string() }) })),
});
const toolsOf = (raw: string) =>
	offered.parse(JSON.parse(raw)).tools.map((tool) => tool.function.name);
const end: Call = { name: "end", arguments: { reason: "The scenario ends this turn" } };

// The acts of one turn as a model gives them: one for each answer that the turn has.
class Script {
	readonly inputs: string[] = [];
	readonly wrong: string[] = [];
	private readonly outside = new Set<number>();
	private readonly calls: {
		act: Exclude<Turn["acts"][number], { meanwhile: unknown }>;
		at: number;
	}[];
	private readonly step: Turn;
	private readonly db: Database;
	private readonly atTheEnd: () => Call | "stop";

	constructor(step: Turn, db: Database, atTheEnd: () => Call | "stop") {
		this.step = step;
		this.db = db;
		this.atTheEnd = atTheEnd;
		this.calls = step.acts.flatMap((act, at) => ("meanwhile" in act ? [] : [{ act, at }]));
	}
	next({ input, results }: View) {
		this.inputs.push(input);
		this.check(results.at(-1), results.length - 1);
		const next = this.calls[results.length];
		for (const [at, act] of this.step.acts.entries()) {
			if ("meanwhile" in act && at < (next?.at ?? Infinity) && !this.outside.has(at)) {
				this.outside.add(at);
				act.meanwhile(this.db);
			}
		}
		return next === undefined ? this.atTheEnd() : this.call(next.act);
	}
	private call(act: (typeof this.calls)[number]["act"]): Call {
		return "say" in act
			? {
					name: "act",
					arguments: {
						kind: "tell",
						covers: act.covers,
						words: act.covers.map((entry) => ({ entry, text: act.say })),
						dependsOn: [`thread:${act.thread}`],
						action: "comment",
						input: JSON.stringify({ text: act.say }),
					},
				}
			: { name: act.tool, arguments: act.args };
	}
	private check(result: string | undefined, index: number) {
		const act = this.calls[index]?.act;
		if (act === undefined || result === undefined) {
			return;
		}
		const told = "say" in act && act.stopped === true ? /^Not sent \(stale\)/u : /^Saved\./u;
		const expected = "say" in act ? told : (act.answers ?? /^(?!Refused)/u);
		if (!expected.test(result)) {
			this.wrong.push(`${JSON.stringify(act)} answered ${result}`);
		}
	}
}

function onSessions(facts: Facts, use: (world: World) => World) {
	const elsewhere = overTools();
	let world: World | undefined;
	// The rest of a turn whose process stopped before its end.
	let rest: (() => Promise<string>) | undefined;
	const run: RunTurn = async (db, step) => {
		if (step.turn.startsWith("workspace:")) {
			return elsewhere(db, step);
		}
		if (rest) {
			const again = rest;
			rest = undefined;
			return again();
		}
		if (world === undefined) {
			world = use(new World(facts, db));
			await world.open();
		}
		const host = world;
		let stopped = false;
		const held = new EventTarget();
		const script = new Script(step, db, () => {
			if (step.killed !== true || stopped) {
				return end;
			}
			stopped = true;
			host.thinks = once(held, "on");
			return "stop";
		});
		host.script = (view) => script.next(view);
		// What this turn causes belongs to a later turn of the scenario.
		host.hold = (session) => session !== step.turn || script.inputs.length > 0;
		if (step.privately === true) {
			const person = step.turn.slice(step.turn.indexOf("/") + 1);
			await accepted(host.say(person, "Please do this."));
		} else {
			if (step.acts.length > 0 && isEmpty(db.call("inbox", { session: step.turn }))) {
				// A session takes no turn while nothing is new for it.
				db.reply(step.turn.slice(step.turn.indexOf(":") + 1), "a reply", "t9");
			}
			db.wakes.push({ session: step.turn, why: "the scenario" });
		}
		const finish = async () => {
			await host.settled(`the turn of ${step.turn}`, step.turn);
			host.hold = () => true;
			assert.deepEqual(script.wrong, []);
			// The server answers no direct read of a shared session, so the model never sees the tool.
			const work = host.prompts.filter(({ owner }) => owner.startsWith("session:shared:"));
			assert.ok(work.every(({ raw }) => !toolsOf(raw).includes("read")));
			// A turn with nothing new does not ask the model.
			assert.ok(step.acts.length === 0 || script.inputs.length > 0, "the acts ran");
			return script.inputs.at(-1) ?? "";
		};
		if (step.killed !== true) {
			return finish();
		}
		await host.until("the process stopped before the end of the turn", () => stopped);
		const before = script.inputs.at(-1) ?? "";
		rest = async () => {
			held.dispatchEvent(new Event("on"));
			// The lost request to the model makes a new try. It reads again, so it gets all that the
			// first one got, what arrived since, and what the turn did already.
			const input = await finish();
			const lines = new Set(input.split("\n"));
			assert.deepEqual(
				before.split("\n").filter((line) => !lines.has(line)),
				[],
			);
			return before;
		};
		return before;
	};
	return run;
}

for (const scenario of scenarios) {
	await using hosts = new AsyncDisposableStack();
	await play(
		scenario,
		onSessions(scenario.facts, (world) => hosts.use(world)),
	);
	console.log(`ok ${scenario.name}`);
}
