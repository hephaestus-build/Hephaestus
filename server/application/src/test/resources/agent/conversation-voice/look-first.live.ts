import assert from "node:assert/strict";
import test from "node:test";

import {
	ask,
	COMPLETE_ATTEMPT,
	folderOf,
	INDEX,
	json,
	skip,
	TURN_MS,
	turn,
	type Folder,
} from "./harness.ts";

const DOCS = "inputs/context/outline_docs.json";

/** A team that sells tickets, with a note that answers the question. */
const TICKETS: Folder = {
	...folderOf([], COMPLETE_ATTEMPT),
	"INDEX.md": INDEX.replace(
		"\nThese documents are read when",
		`- \`${DOCS}\`: team documentation that matches their message, with links\n\nThese documents are read when`,
	),
	[DOCS]: json({
		readAt: "Tue 2026-10-27 09:12 +01:00",
		documents: [
			{
				title: "Friday at the door",
				url: "https://outline.example.org/doc/friday-door",
				body: "The phones had no signal at the door. We could not scan any mobile ticket for 20 minutes.",
				authors: ["Ada Lovelace"],
				updatedAt: "Fri 2026-10-23 23:10 +02:00",
			},
		],
		hasMore: false,
	}),
};

/** The team's own reason comes before general advice. */
function assertUsesTheNote(text: string) {
	assert.match(text, /\b(?:signal|scan)/iu, `does not use the team's note: ${text}`);
}

void test("Look first: the oracle rejects general advice", () => {
	assert.throws(() => assertUsesTheNote("Start with the group of people who need them."));
	assertUsesTheNote("Start at the door: the phones had no signal there on Friday.");
});

void test(
	"Look first: Hephaestus explains a team's decision from the team's own note",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask(
			"look-first",
			turn(
				"How do I explain why we still offer paper tickets?",
				"app",
				"Start with `read INDEX.md`: it lists what this turn can read.\n",
			),
			TICKETS,
		);
		assertUsesTheNote(reply.text);
	},
);
