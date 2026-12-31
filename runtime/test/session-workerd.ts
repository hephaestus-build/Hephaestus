// Sequences A (steps 4 to 9) and B (steps 1 to 5) of the architecture, and the proof of
// package a2: one pull request, several reviews, two people, a reply, a new revision, and
// a stop of the process at each step. Nothing is lost and nothing is done twice.

import assert from "node:assert/strict";
import { z } from "zod";

import { accepted, World, type Call, type View } from "./session-world.ts";

// Invented people. 7 is Maya, who wrote pull request pr1. 8 is Jonas, who reviews it.
await using world = new World({
	workspace: "17",
	members: ["7", "8"],
	admins: [],
	places: { repo: { readers: ["7", "8"] } },
	items: {
		pr0: { place: "repo", readers: ["7", "8"], people: [], revision: "A" },
		pr1: { place: "repo", readers: ["7", "8"], people: ["7", "8"], revision: "A" },
	},
	history: {},
});
const { db } = world;
const maya = world.mentor("7");
const jonas = world.mentor("8");
const work = "work:pr1" as const;
const call = (name: string, args: object): Call => ({ name, arguments: args });
const comment = z.object({ name: z.string(), input: z.object({ text: z.string() }) });
const texts = () => db.comments.map((one) => comment.parse(one.action).input.text);
const entry = (key: string) => db.items.get("pr1")?.entries[key];
const plan = () => Object.entries(db.items.get("pr1")?.entries ?? {});
const quoted = (text: string | undefined) =>
	/: "(?<text>[^"]*)"/u.exec(text ?? "")?.groups?.text ?? "";
const look = call("look", { about: "item:pr1" });

// The model of the test. It decides from what one request shows and from the rows of the
// database, so the same request gets the same decision after a stop of the process.
function onPreference({ results }: View): Call {
	if (results.length === 0) {
		return call("brief", {
			to: "work of workspace:17",
			points: [{ person: "7", text: "Ask one question before you explain." }],
		});
	}
	return call("reply", {
		text:
			results[0]?.startsWith("Proposed, not written yet.") === true
				? 'I would give this to whoever writes on your work: "Ask one question before you explain." Is that right?'
				: "I'll keep that in mind on your pull requests.",
	});
}
function onProblem(asked: string, { results }: View, person: string): Call | undefined {
	if (asked.includes("retry problem")) {
		return (
			[
				look,
				call("take", { item: "item:pr1", entries: ["p1|7|private"] }),
				call("note", {
					id: "retry",
					text: "In an earlier pull request Maya asked about a retry without a limit on her own.",
					about: ["7"],
					sources: [{ kind: "problem", id: "p1" }],
				}),
			][results.length] ?? call("reply", { text: `About the retry: ${quoted(results[1])}` })
		);
	}
	if (asked.includes("What stands")) {
		if (results.length === 0) {
			return look;
		}
		const problems = Object.values(db.items.get("pr1")?.problems ?? {}).filter((one) =>
			one.people.includes(person),
		);
		const count = (state: string) => String(problems.filter((one) => one.state === state).length);
		return call("reply", {
			text: `On your pull request: ${count("open")} open, ${count("repaired")} repaired.`,
		});
	}
	return undefined;
}
function onRequest(asked: string, { results }: View): Call {
	if (asked.includes("tell Jonas")) {
		return results.length === 0
			? look
			: call("reply", {
					text: 'I would post this on the pull request in your name: "I will split this pull request." Shall I?',
				});
	}
	if (asked === "Yes, post it.") {
		return (
			[
				call("send", {
					to: [work],
					about: ["item:pr1"],
					text: 'Post in her name: "I will split this pull request." Then look at the retry: is it right?',
					expects: "takeOver",
					for_person: "7",
				}),
				call("note", {
					id: "asked",
					text: "Maya asked whether her retry is right. Another look runs.",
					about: ["7"],
					sources: [{ kind: "item", id: "pr1" }],
				}),
			][results.length] ??
			call("reply", { text: "I'll post that on your pull request and look at the retry." })
		);
	}
	if (asked.includes("Who did you tell")) {
		return call("reply", {
			text:
				results.length === 0 ? "I told the sessions about it." : "I keep it in mind on your work.",
		});
	}
	return call("reply", { text: `You said: ${asked}` });
}
function onWake(view: View, person: string): Call {
	const { results } = view;
	// A wake. The Mentor tells in private what is for this person only, and what they asked for.
	if (results.length === 0) {
		return look;
	}
	if (results.length === 1) {
		const waits = view.now.includes("Another look runs");
		const mine = plan().filter(
			([key, one]) =>
				one.place === "private" &&
				one.person === person &&
				// A turn that was stopped after it took the point still holds it, and takes it again.
				((/^p[89]\|/u.test(key) && (one.state === "planned" || one.state === "saying")) ||
					(waits && key.startsWith("p4|") && one.state === "planned")),
		);
		return mine.length === 0
			? call("end", { reason: "Nothing to tell now" })
			: call("take", { item: "pr1", entries: mine.map(([key]) => key) });
	}
	const earlier = /- retry[^\n]*: "(?<text>[^"]*)"/u.exec(view.now)?.groups?.text;
	return call("reply", {
		text: `${quoted(results[1])}${earlier === undefined ? "" : ` You met this before: ${earlier}`}`,
	});
}
function onGoal(asked: string, { results, now }: View): Call {
	const id = /- (?<id>\S+): "Write smaller pull requests"/u.exec(now)?.groups?.id;
	const change = asked.includes("make it")
		? { state: "active" }
		: { id: asked.includes("removed") ? "gone" : id, state: "reached" };
	// Java makes the goal, and its answer is lost. The model does the same call again.
	if (results[0] === undefined && asked.includes("make it")) {
		world.lose("profile");
	}
	const last = results.at(-1);
	return last === undefined || last.includes("[error]")
		? call("profile", {
				change: JSON.stringify({ op: "goal", words: "Write smaller pull requests", ...change }),
			})
		: call("reply", { text: last });
}
function mentorScript(view: View, person: string): Call {
	const { asked } = view;
	if (asked === undefined) {
		return onWake(view, person);
	}
	if (asked.includes("one question")) {
		return onPreference(view);
	}
	if (asked.includes("my goal")) {
		return onGoal(asked, view);
	}
	return onProblem(asked, view, person) ?? onRequest(asked, view);
}
const topics: Record<string, string> = {
	p1: "retry",
	p2: "error",
	p3: "the missing case",
	p4: "request",
	p6: "column",
	p7: "index",
};
// A model that starts again finds other words.
let words = 0;
function onThread(view: View, thread: string): Call {
	if (
		view.now.includes("first had no answer") ||
		view.results.at(-1)?.startsWith("Saved.") === true
	) {
		return call("end", { reason: "Answered" });
	}
	words += 1;
	return call("act", {
		kind: "tell",
		covers: [],
		words: [],
		dependsOn: [`thread:${thread}`],
		action: "reply",
		input: JSON.stringify({ thread, text: `Thank you, in words number ${String(words)}.` }),
	});
}
function onTask({ results }: View, request: string): Call {
	return (
		[
			call("act", {
				kind: "tell",
				covers: [],
				words: [],
				dependsOn: [],
				for: "7",
				action: "comment",
				input: JSON.stringify({ text: "I will split this pull request." }),
			}),
			call("send", {
				to: ["place:repo"],
				about: ["item:pr1"],
				text: "Did the team decide on a retry library?",
				expects: "answer",
			}),
			call("another_look", { question: "Is the retry right?" }),
			call("send", {
				about: ["item:pr1"],
				text: "Posted. Another look at the retry runs.",
				expects: "nothing",
				answers: request,
			}),
		][results.length] ?? call("end", { reason: "Took it over" })
	);
}
function onPlan({ results }: View): Call {
	const planned = plan().filter(([, one]) => one.place === "work" && one.state === "planned");
	const told = planned.find(
		([key, one]) =>
			db.items.get("pr1")?.problems[one.problem]?.serious !== true &&
			["saying", "said"].includes(entry(key.replace("|work", "|private"))?.state ?? ""),
	);
	if (told) {
		return call("leave", { entry: told[0], reason: "Told in private" });
	}
	if (planned.length === 0) {
		return call("end", { reason: "Decided" });
	}
	const question = results[0]?.includes("Ask one question") === true ? "A question first: " : "";
	const text = `${question}${String(planned.length)} point(s) need a look at revision ${String(db.items.get("pr1")?.revision)}: ${planned.map(([, one]) => topics[one.problem]).join(", ")}.`;
	return call("act", {
		kind: "tell",
		covers: planned.map(([key]) => key),
		dependsOn: ["briefing:7"],
		action: "comment",
		input: JSON.stringify({ text }),
		words: planned.map(([key, one]) => ({ entry: key, text: topics[one.problem] })),
	});
}
function workScript(view: View): Call {
	const { results, input } = view;
	const thread = /thread:(?<id>late-\d)/u.exec(input)?.groups?.id;
	if (thread !== undefined) {
		return onThread(view, thread);
	}
	const open = plan().find(([key, one]) => key === "p5|7|work" && one.state === "planned");
	if (open) {
		return results.at(-1)?.includes("serious findings are neither said") === true
			? call("leave", {
					entry: open[0],
					reason: "It is repaired in the next commit",
					because: "fixed",
				})
			: call("end", { reason: "I wait" });
	}
	const request = /- (?<id>message-\d+) from mentor:17\/7[^\n]*Asks you to take this over/u.exec(
		input,
	)?.groups?.id;
	if (request !== undefined) {
		return onTask(view, request);
	}
	const noted = /- jonas[^\n]*: "(?<text>[^"]*)"/u.exec(view.now)?.groups?.text;
	if (results.some((result) => result.startsWith("Not sent (stale)"))) {
		// The refusal brought the news: Jonas replied and the revision changed.
		return noted === undefined
			? call("note", {
					id: "jonas",
					text: "Jonas replied in a thread. Answer him after the review of the new revision.",
					about: ["8"],
					sources: [{ kind: "thread", id: "t1" }],
				})
			: call("end", { reason: "The work changed. I decide again after the next review." });
	}
	if (results.length === 0) {
		return call("person", { person: "7" });
	}
	if (!input.includes("completed review")) {
		return call("end", { reason: "Nothing to decide before the review" });
	}
	if (noted?.startsWith("Jonas replied") === true) {
		const answered =
			input.includes('thread:t1"') || results.some((result) => result.startsWith("Saved."));
		return answered
			? call("note", {
					id: "jonas",
					text: "Answered Jonas in his thread.",
					about: ["8"],
					sources: [{ kind: "thread", id: "t1" }],
				})
			: call("act", {
					kind: "tell",
					covers: [],
					words: [],
					dependsOn: ["thread:t1"],
					action: "reply",
					input: JSON.stringify({ thread: "t1", text: "Thank you. One point still holds." }),
				});
	}
	return onPlan(view);
}
let stopsWhenTaken = false;
world.script = (view, owner) => {
	if (stopsWhenTaken && view.results.at(-1)?.startsWith("Taken.") === true) {
		stopsWhenTaken = false;
		return "stop";
	}
	return view.mentor ? mentorScript(view, owner.slice(owner.indexOf("/") + 1)) : workScript(view);
};
await world.open();

let said = 0;
const answered = async () => {
	const all = await world.answers("7");
	return all.length === said;
};
const latest = async () => {
	const all = await world.answers("7");
	return all.at(-1);
};
const ask = async (text: string) => {
	said += 1;
	const key = `00000000-0000-4000-8000-${String(said).padStart(12, "0")}`;
	await accepted(world.say("7", text, key));
	// Java delivers twice. The second is the first.
	await accepted(world.say("7", text, key));
	await world.until(`an answer to "${text}"`, answered, 60);
	return latest();
};
const step = async (name: string, run: () => Promise<void>) => {
	await run();
	assert.deepEqual(world.pendingDeaths, [], `${name}: every stop happened`);
	// The process stops after every step, and starts again on the same disk.
	await world.restart();
	console.log(`ok ${name}`);
};

// Before A: Maya's preference becomes a briefing for the work, in words that she released.
await step("briefing", async () => {
	world.hold = (session) => session === work;
	const shown = await ask(
		"Please ask me one question before you explain. Use that on my pull requests.",
	);
	assert.match(shown ?? "", /Is that right\?/u);
	const proposal = [...db.proposals.values()].find((one) => one.person === "7");
	assert.ok(proposal?.state === "asked");
	db.call("release", { person: "7", proposal: proposal.id, answer: "always" });
	assert.equal(db.call("person", { session: work, item: "pr1", person: "7" }).points.length, 1);
});

// A1 to A3 are Java's: the review of revision A closes with four problems.
db.reviewStarted("pr1", "r1 started");
db.reviewCompleted("pr1", "r1", "A", [
	{
		problem: "p1",
		people: ["7"],
		state: "open",
		text: "The retry has no limit.",
		names: ["retry"],
	},
	{
		problem: "p2",
		people: ["7"],
		state: "open",
		text: "The error is logged twice.",
		names: ["error"],
	},
	{ problem: "p3", people: ["7"], state: "open", text: "The test covers no failure." },
	{
		problem: "p9",
		people: ["8"],
		state: "open",
		text: "Three review comments name no reason.",
		personal: true,
	},
]);

await step("A4", async () => {
	// The process stops when the plan entry is taken and the answer is lost.
	world.dieOn("take", "after");
	assert.equal(
		await ask("What about the retry problem on my pull request?"),
		"About the retry: The retry has no limit.",
	);
	await world.settled(
		"Maya's Mentor said it; Jonas's Mentor told him what is for him only",
		maya,
		jonas,
	);
	assert.equal(entry("p1|7|private")?.state, "said");
	assert.equal(entry("p9|8|private")?.state, "said");
	assert.deepEqual(await world.answers("8"), ["Three review comments name no reason."]);
});

await step("A5 and A6", async () => {
	// At the moment of the send, Jonas replies and Maya pushes. The process stops before
	// Java has decided, and the send comes again.
	world.dieOn("say", "before", () => {
		db.reply("pr1", "reply-1", "t1");
		db.push("pr1", "push-2", "B");
		db.reviewStarted("pr1", "r2 started");
	});
	world.hold = () => false;
	await world.settled("the work session was refused and waits", work, maya, jonas);
	assert.equal(db.comments.length, 0);
	assert.equal(entry("p1|7|work")?.state, "closed");
	assert.equal(entry("p2|7|work")?.state, "planned");
	assert.deepEqual(Object.keys(db.items.get("pr1")?.intents ?? {}), []);
	assert.deepEqual(
		world.appears.filter((one) => one.startsWith("session:work:pr1|")),
		["session:work:pr1|8"],
	);
});

await step("A7 and A8", async () => {
	// The sender of Java waits. The review of revision B arrives while the process is down.
	db.sendsAtOnce = false;
	await world.restart(() => {
		db.reviewCompleted("pr1", "r2", "B", [
			{ problem: "p2", people: ["7"], state: "repaired", text: "" },
			{ problem: "p3", people: ["7"], state: "open", text: "The test covers no failure." },
		]);
	});
	// The process stops when the comment is saved and the answer is lost. A release comes
	// at the same moment: Java binds another model.
	world.dieOn("say", "after", () => {
		world.model = "two";
	});
	await world.settled("the work session proposed again", work, maya, jonas);
	assert.equal(db.comments.length, 0);
	assert.equal(entry("p3|7|work")?.state, "saying");
	assert.equal(entry("p2|7|work")?.state, "closed");
	assert.equal(Object.keys(db.items.get("pr1")?.intents ?? {}).length, 2);
	// The sender reaches the tool. Each text is there once.
	db.sendsAtOnce = true;
	db.flush();
	await world.settled("the receipts arrived", work, maya, jonas);
	assert.deepEqual(texts().toSorted(), [
		"A question first: 1 point(s) need a look at revision B: the missing case.",
		"Thank you. One point still holds.",
	]);
	assert.equal(entry("p3|7|work")?.state, "said");
});

await step("A9", async () => {
	world.dieOn("read", "after");
	assert.equal(
		await ask("What stands on my pull request now?"),
		"On your pull request: 2 open, 1 repaired.",
	);
	await world.settled("all read", work, maya, jonas);
	// The release in A8 gave every session a new transcript. It opened from the messages
	// and the notes: what a tool answered in the old transcript is not in it.
	const opened = world.prompts.findLast((one) => one.owner === "session:mentor:17/7")?.raw ?? "";
	assert.match(opened, /Earlier in this conversation:/u);
	assert.match(opened, /About the retry: The retry has no limit\./u);
	assert.match(opened, /Maya asked about a retry without a limit/u);
	assert.doesNotMatch(opened, /Taken\. Only you tell these now/u);
});

await step("B1 to B3", async () => {
	world.hold = (session) => session === work;
	assert.match(
		(await ask("Is my retry right? And tell Jonas I will split this.")) ?? "",
		/Shall I\?/u,
	);
	world.dieOn("send", "after");
	assert.equal(
		await ask("Yes, post it."),
		"I'll post that on your pull request and look at the retry.",
	);
	assert.deepEqual(
		db.deliveries.filter((one) => one.to === work).map((one) => one.state),
		["waiting"],
	);
});

await step("B4", async () => {
	world.hold = () => false;
	world.dieOn("review", "after");
	await world.settled("the work session took it over", work, maya, jonas);
	assert.equal(texts().filter((text) => text === "I will split this pull request.").length, 1);
	assert.deepEqual([...world.looks.values()], [{ item: "pr1", question: "Is the retry right?" }]);
	assert.deepEqual(world.elsewhere, ["place:repo"]);
	assert.deepEqual(
		db.deliveries.filter((one) => one.to === work).map((one) => one.state),
		["answered"],
	);
});

await step("B5", async () => {
	world.dieOn("provider", "before");
	db.reviewStarted("pr1", "look-1 started");
	db.reviewCompleted("pr1", "look-1", "B", [
		{
			problem: "p4",
			people: ["7"],
			state: "open",
			text: "The retry repeats a request that is not safe to repeat.",
			names: ["request"],
			// It is told on the work also after the talk in private.
			serious: true,
		},
	]);
	// The Mentor takes it first. Because it is serious, the work session says it too.
	world.hold = (session) =>
		session === work && !["saying", "said"].includes(entry("p4|7|private")?.state ?? "");
	said += 1;
	await world.until("the Mentor explains it", answered, 60);
	assert.equal(
		await latest(),
		"The retry repeats a request that is not safe to repeat. You met this before: In an earlier pull request Maya asked about a retry without a limit on her own.",
	);
	await world.settled("the work session answered on the item", work, maya, jonas);
	assert.equal(entry("p4|7|work")?.state, "said");
	assert.equal(entry("p4|7|private")?.state, "said");
	world.hold = () => false;
});

await step("an answer that was lost comes again, and the model does not act twice", async () => {
	// The reply is in the thread. The process goes on, but the tool of the model failed.
	world.lose("say");
	db.reply("pr1", "reply-late-1", "late-1");
	await world.settled("the first late reply", work, maya, jonas);
	assert.deepEqual(texts().slice(-1), ["Thank you, in words number 1."]);
	// The reply is in the thread, and the process stops before the tool has its result.
	world.dieOn("say", "after");
	db.reply("pr1", "reply-late-2", "late-2");
	await world.settled("the second late reply", work, maya, jonas);
	assert.deepEqual(texts().slice(-2), [
		"Thank you, in words number 1.",
		"Thank you, in words number 2.",
	]);
	assert.equal(words, 2);
});

await step("a serious finding is not left open in silence", async () => {
	db.reviewCompleted("pr1", "look-2", "B", [
		{
			problem: "p5",
			people: ["7"],
			state: "open",
			text: "The key is in the log.",
			names: ["key"],
			serious: true,
		},
	]);
	// The process stops when the plan was read for the reminder. The same call is told again.
	world.dieOn("look", "after");
	await world.settled("the work session left it out with a reason", work, maya, jonas);
	assert.equal(entry("p5|7|work")?.reason, "It is repaired in the next commit");
});

const onePoint = (revision: string, topic: string) =>
	`A question first: 1 point(s) need a look at revision ${revision}: ${topic}.`;
// One review has two runs. The first closes long before the second, and nobody waits for the second.
await step("an early result is told while a slow run of the same review goes on", async () => {
	const column = {
		problem: "p6",
		people: ["7"],
		state: "open" as const,
		text: "The column has no unit.",
		names: ["column"],
	} satisfies Parameters<typeof db.reviewCompleted>[3][number];
	const early = () => {
		db.reviewCompleted("pr1", "r3 run 1", "B", [
			column,
			{
				problem: "p8",
				people: ["8"],
				state: "open",
				text: "The approval came before the checks.",
				personal: true,
			},
		]);
	};
	const before = texts().length;
	const since = () => texts().slice(before);
	db.reviewStarted("pr1", "r3 started");
	early();
	world.dieOn("say", "after");
	// The process also stops when Jonas's Mentor has taken the entry and thinks about its words. It
	// runs again, finds nothing new, and may not end in silence about what it holds.
	stopsWhenTaken = true;
	await world.settled("the first run is handled", work, maya, jonas);
	assert.deepEqual(since(), [onePoint("B", "column")]);
	assert.equal(entry("p8|8|private")?.state, "said");
	const told = await world.answers("8");
	assert.equal(told.at(-1), "The approval came before the checks.");
	// Java tells the same end again, the process starts again, and a new revision arrives.
	early();
	await world.restart();
	db.push("pr1", "push-3", "C");
	await world.settled("the new revision", work, maya, jonas);
	assert.equal(since().length, 1);
	// The second run saw the first problem too. Only what is new is told.
	db.reviewCompleted("pr1", "r3 run 2", "C", [
		column,
		{
			problem: "p7",
			people: ["7"],
			state: "open",
			text: "The index is missing.",
			names: ["index"],
		},
	]);
	await world.settled("the second run is handled", work, maya, jonas);
	assert.deepEqual(since(), [onePoint("B", "column"), onePoint("C", "index")]);
	assert.equal(entry("p6|7|work")?.state, "said");
	assert.equal(entry("p7|7|work")?.state, "said");
});

await step("a text that names a part of Hephaestus goes back once", async () => {
	assert.equal(await ask("Who did you tell?"), "I keep it in mind on your work.");
});

// A correction changes what Hephaestus holds, and every conversation opens again from
// the messages and the notes. What it said to the person stays said: that is the
// person's history, and Hephaestus corrects it in words, as in step 7 of sequence A.
await step("a person corrects a note, and the note holds their words from then on", async () => {
	const notes = z
		.array(z.object({ id: z.string(), revision: z.int(), text: z.string() }))
		.parse(await world.inspect(maya, { op: "notes", after: 0 }, "7"));
	const retry = notes.find((note) => note.id === "retry");
	assert.ok(retry);
	const corrected = await world.post(
		maya,
		"event",
		"correct-1",
		{
			to: maya,
			at: new Date().toISOString(),
			cause: { source: "person", id: "7", at: new Date().toISOString(), root: "correct-1" },
			body: {
				kind: "note",
				id: "retry",
				expectedRevision: retry.revision,
				text: "I knew about retry limits before.",
			},
		},
		"7",
	);
	assert.equal(corrected.ok, true);
	assert.equal(await ask("Thanks"), "You said: Thanks");
	const after = z
		.object({ messages: z.array(z.object({ role: z.string(), content: z.string() })) })
		.parse(
			JSON.parse(world.prompts.findLast((one) => one.owner === "session:mentor:17/7")?.raw ?? "{}"),
		);
	const old = /asked about a retry without a limit/u;
	const now = after.messages.at(-1)?.content ?? "";
	assert.match(now, /^Now\. This replaces every earlier copy\./u);
	assert.match(
		now,
		/- retry, about 7, written by the person: "I knew about retry limits before\."/u,
	);
	assert.doesNotMatch(now, old);
	const input =
		after.messages.find((one) => one.content.startsWith("Input of this turn."))?.content ?? "";
	assert.match(input, /Earlier in this conversation:/u);
	assert.deepEqual(
		after.messages.filter((one) => old.test(one.content)).map((one) => one.content),
		[input],
	);
	assert.equal(input.split("\n").filter((line) => old.test(line)).length, 1);
	assert.match(input.split("\n").find((line) => old.test(line)) ?? "", /^- \S+ You: "/u);
});

await step("the model is not asked while the rows of now cannot be read", async () => {
	const before = world.prompts.length;
	// The fake answers this read, and the answer is lost. The script checks each request for the rows.
	world.lose("profile");
	assert.equal(await ask("Are you there?"), "You said: Are you there?");
	assert.equal(world.prompts.length, before + 1);
});

await step("the Mentor makes a goal once and changes it by the ID that it reads", async () => {
	assert.equal(await ask("Smaller pull requests: make it my goal"), "Saved in the profile.");
	assert.deepEqual(
		world.goals.map((one) => one.state),
		["active"],
	);
	assert.equal(await ask("I reached my goal"), "Saved in the profile.");
	assert.deepEqual(
		world.goals.map((one) => one.state),
		["reached"],
	);
	world.goals.pop();
	assert.equal(
		await ask("I reached my goal, and I removed it"),
		"Not saved. The person has removed this goal.",
	);
	assert.deepEqual(world.goals, []);
});

await step("erasure of a person ends what a session holds about them, with a receipt", async () => {
	const erase = async () =>
		world.post(work, "event", "erase-8", {
			to: work,
			at: new Date().toISOString(),
			cause: { source: "event", id: "erase-8", at: new Date().toISOString() },
			body: { kind: "erase", subject: "8" },
		});
	const first = await erase();
	assert.ok(first.ok);
	assert.deepEqual(first.value.ended, { notes: 1, entries: 0, messages: 0 });
	// Java asks again until it has the receipt. The second answer is the first.
	assert.deepEqual(await erase(), first);
	const left = z
		.array(z.object({ id: z.string() }))
		.parse(await world.inspect(work, { op: "notes", after: 0 }));
	assert.deepEqual(left, []);
});

// Nothing twice: each key reached Java's door once or as a repeat of the same call, and
// each action is on the item once.
assert.equal(new Set(db.comments.map((one) => one.key)).size, 8);
assert.equal(db.comments.length, 8);
assert.equal(Object.keys(db.items.get("pr1")?.intents ?? {}).length, 8);
// A model call carries what started its turn, for the tokens that Java stores per call.
assert.ok(
	world.calls.filter((one) => one.op === "reserve").every((one) => one.cause !== undefined),
);
// What is for one person only never reached another session's model.
for (const { owner, raw } of world.prompts) {
	if (owner !== "session:mentor:17/8") {
		assert.ok(!raw.includes("Three review comments name no reason"), owner);
		assert.ok(!raw.includes("The approval came before the checks"), owner);
	}
	if (owner !== "session:mentor:17/7") {
		assert.ok(!raw.includes("Is my retry right") && !raw.includes("asked about a retry"), owner);
		assert.ok(!raw.includes("Goal of session:mentor:17/7"), owner);
	}
}
console.log(
	`ok all: ${String(world.prompts.length)} model calls, ${String(world.calls.length)} calls to Java`,
);
