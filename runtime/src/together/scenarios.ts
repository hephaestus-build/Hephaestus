// The situations that sessions must handle together, as data. A runner gives each turn to a
// session: `scenarios.test.ts` runs them over the tools alone, and the session class runs the
// same list in its own test. The model is scripted; everything else is real.

import assert from "node:assert/strict";

import { Database, type Facts } from "./fake.ts";
import type { Address, Id, Ref } from "./forms.ts";

/** One thing that the scripted model does in a turn, or that happens outside while it runs. */
export type Act =
	| { tool: string; args: Record<string, unknown>; answers?: RegExp }
	/** A text on the work through the door. `seen` is the runner's: what the turn read, or its last refusal. */
	| { say: string; covers: string[]; thread: Id; stopped?: true }
	| { meanwhile: (db: Database) => void };
export type Step =
	| { outside: (db: Database) => void }
	| { check: (db: Database) => void }
	| {
			turn: Address;
			acts: Act[];
			/** The turn is an answer to its person, in their private conversation. */
			privately?: true;
			shows?: RegExp[];
			hides?: RegExp[];
			/** The process stops after the acts and before the end of the turn. The turn runs again. */
			killed?: true;
	  };
export type Turn = Extract<Step, { turn: Address }>;
export interface Scenario {
	name: string;
	facts: Facts;
	steps: Step[];
}
/** What a runner supplies. It returns the input that the model got. */
export type RunTurn = (db: Database, step: Turn) => Promise<string>;

export async function play(scenario: Scenario, turn: RunTurn) {
	const db = new Database(scenario.facts);
	for (const step of scenario.steps) {
		if ("outside" in step) {
			step.outside(db);
		} else if ("check" in step) {
			step.check(db);
		} else {
			const input = await turn(db, step);
			for (const pattern of step.shows ?? []) {
				assert.match(input, pattern);
			}
			for (const pattern of step.hides ?? []) {
				assert.doesNotMatch(input, pattern);
			}
			if (step.killed === true) {
				// The same turn again gets the same input, and its writes are the first ones.
				const before = [db.messages.size, db.tasks.size, db.comments.length];
				const { killed: _killed, ...again } = step;
				assert.equal(await turn(db, again), input);
				assert.deepEqual([db.messages.size, db.tasks.size, db.comments.length], before);
			}
		}
	}
	return db;
}

const pr7: Ref = { kind: "item", id: "pr-7" };
const work7: Address = "work:pr-7";
const mayas: Address = "mentor:team/maya";
const jonas: Address = "mentor:team/jonas";
const facts: Facts = {
	workspace: "team",
	members: ["maya", "jonas", "lea"],
	admins: ["lea"],
	places: { repo: { readers: ["maya", "jonas", "lea"] } },
	items: {
		"pr-7": {
			place: "repo",
			readers: ["maya", "jonas", "lea"],
			people: ["maya", "jonas"],
			revision: "A",
		},
	},
	history: {},
};
const review = (db: Database) => {
	db.reviewCompleted("pr-7", "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open", text: "The retry has no test" },
		{ problem: "P2", people: ["jonas"], state: "open", text: "The queue has no limit" },
	]);
};
const item = (db: Database) => db.call("look", { session: work7, matter: pr7 }).item;
const entry = (db: Database, key: string) => item(db)?.entries.find((one) => one.key === key);
const nothingUnread = (db: Database, session: Address) => {
	const { messages, ends, owed, news } = db.call("inbox", { session });
	assert.deepEqual({ messages, ends, owed, news }, { messages: [], ends: [], owed: [], news: [] });
};

export const scenarios: Scenario[] = [
	{
		name: "a question to two Mentors, one answer, and a stop before the turn ends",
		facts,
		steps: [
			{
				turn: work7,
				killed: true,
				acts: [
					{
						tool: "send",
						args: {
							to: ["mentors of item:pr-7"],
							about: ["item:pr-7"],
							text: "Does the author know why a retry needs a limit?",
							expects: "answer",
						},
						answers: /mentor:team\/maya: delivered mentor:team\/jonas: delivered/u,
					},
				],
			},
			{
				check: (db) => {
					assert.equal(db.messages.size, 1);
				},
			},
			{
				turn: mayas,
				killed: true,
				shows: [/Expects an answer/u, /"Does the author know why a retry needs a limit\?"/u],
				acts: [
					{
						tool: "send",
						args: {
							about: ["item:pr-7"],
							text: "I can ask her in our next conversation.",
							expects: "nothing",
							answers: "message-1",
						},
						// It was written in a private conversation, so the work session does not get it.
						answers: /work:pr-7: NOT delivered/u,
					},
				],
			},
			{
				turn: jonas,
				shows: [/"Does the author know why a retry needs a limit\?"/u],
				acts: [],
			},
			{
				check: (db) => {
					const [open] = db.call("look", { session: work7, matter: pr7 }).open;
					assert.deepEqual(
						open?.deliveries.map((one) => `${one.to} ${one.state}`),
						[`${mayas} read`, `${jonas} read`],
					);
				},
			},
		],
	},
	{
		name: "two sessions that ask each other",
		facts,
		steps: [
			{
				turn: "workspace:team",
				acts: [
					{
						tool: "send",
						args: {
							to: ["work:pr-7"],
							about: ["item:pr-7"],
							text: "Is the retry settled?",
							expects: "answer",
						},
					},
				],
			},
			{
				turn: work7,
				shows: [/"Is the retry settled\?"/u],
				acts: [
					{
						tool: "send",
						args: {
							to: ["workspace:team"],
							about: ["item:pr-7"],
							text: "Which retry: queue or client?",
							expects: "answer",
						},
					},
				],
			},
			{
				turn: "workspace:team",
				shows: [/"Which retry: queue or client\?"/u],
				acts: [
					{
						tool: "send",
						args: {
							about: ["item:pr-7"],
							text: "The queue.",
							expects: "nothing",
							answers: "message-2",
						},
					},
				],
			},
			{
				turn: work7,
				shows: [/It answers your message-2/u, /still owe an answer or a decline\n- message-1 /u],
				acts: [
					{
						tool: "send",
						args: {
							about: ["item:pr-7"],
							text: "Settled: it has a limit now.",
							expects: "nothing",
							answers: "message-1",
						},
					},
				],
			},
			{ turn: "workspace:team", shows: [/It answers your message-1/u], acts: [] },
			{ turn: work7, acts: [] },
			{
				check: (db) => {
					assert.equal(db.call("look", { session: work7, matter: pr7 }).open.length, 0);
					nothingUnread(db, work7);
					nothingUnread(db, "workspace:team");
				},
			},
		],
	},
	{
		name: "two people, two threads: a released briefing stops only the text it is about",
		facts,
		steps: [
			{ outside: review },
			{
				turn: mayas,
				privately: true,
				acts: [
					{
						tool: "brief",
						args: { to: "work:pr-7", points: [{ text: "Ask one question first." }] },
						answers: /^Proposed, not written yet\. The person you talk to decides/u,
					},
				],
			},
			{
				turn: work7,
				shows: [/completed review/u],
				hides: [/Ask one question first/u],
				acts: [
					{
						meanwhile: (db) => {
							db.call("release", { person: "maya", proposal: "proposal-1", answer: "work" });
						},
					},
					// Decided before the release: Jonas's text goes out, Maya's is stopped once.
					{ say: "The queue has no limit.", covers: ["P2|jonas|work"], thread: "t2" },
					{ say: "The retry has no test.", covers: ["P1|maya|work"], thread: "t1", stopped: true },
					{ say: "What happens if it fails?", covers: ["P1|maya|work"], thread: "t1" },
				],
			},
			{
				check: (db) => {
					assert.deepEqual(
						db.comments.map((one) => one.action),
						[
							{ name: "comment", input: { text: "The queue has no limit." } },
							{ name: "comment", input: { text: "What happens if it fails?" } },
						],
					);
				},
			},
			{ turn: mayas, shows: [/Released for this work: "Ask one question first\."/u], acts: [] },
			{ turn: jonas, hides: [/Ask one question first/u], acts: [] },
		],
	},
	{
		name: "a result withdrawn after its text: only that thread owes a correction",
		facts,
		steps: [
			{ outside: review },
			{
				turn: work7,
				acts: [
					{ say: "The retry has no test.", covers: ["P1|maya|work"], thread: "t1" },
					{ say: "The queue has no limit.", covers: ["P2|jonas|work"], thread: "t2" },
				],
			},
			{
				outside: (db) => {
					db.resultChanged("pr-7", "look-again", "P1", "withdrawn");
				},
			},
			{
				check: (db) => {
					assert.equal(entry(db, "P1|maya|work")?.owes, true);
					assert.equal(entry(db, "P2|jonas|work")?.owes, undefined);
				},
			},
			{ turn: work7, shows: [/result withdrawn/u], acts: [] },
		],
	},
];
