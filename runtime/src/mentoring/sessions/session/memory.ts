import type { Note } from "#src/reviews/workflows/contract/session.ts";
import type { Readers, Ref } from "#src/mentoring/sessions/together/forms.ts";

import { opens } from "./readers.ts";

export const refused = new Error("Rejected change");
type Draft = Pick<Note, "id" | "text" | "sources" | "about" | "readers" | "by" | "copied">;

// The notes of one session. An ended note keeps its id and its reason, never its words.
export class Memory {
	private readonly kv: SyncKvStorage;
	constructor(kv: SyncKvStorage) {
		this.kv = kv;
	}
	// Raised when words must leave every transcript. The transcripts are then built again.
	get epoch() {
		return this.kv.get<number>("memory") ?? 0;
	}
	private rows() {
		return Array.from(this.kv.list<Note>({ prefix: "note:" }), ([, note]) => note);
	}
	get(id: string) {
		return this.kv.get<Note>(`note:${id}`);
	}
	current() {
		return this.rows().filter((note) => note.ended === undefined);
	}
	write(draft: Draft, expected: number | null) {
		const old = this.get(draft.id);
		if ((old?.revision ?? null) !== expected) {
			throw refused;
		}
		const note: Note = { ...draft, revision: (old?.revision ?? 0) + 1 };
		this.kv.put(`note:${note.id}`, note);
		if (old !== undefined && draft.by !== "session") {
			// A person corrected it. The old words must not stay in a transcript.
			this.kv.put("memory", this.epoch + 1);
		}
		return note;
	}
	end(id: string, ended: NonNullable<Note["ended"]>) {
		const old = this.get(id);
		if (!old || old.ended !== undefined) {
			return false;
		}
		this.kv.put(`note:${id}`, {
			id,
			revision: old.revision + 1,
			text: "",
			sources: [],
			about: [],
			readers: old.readers,
			by: old.by,
			ended,
		} satisfies Note);
		if (ended !== "replaced") {
			this.kv.put("memory", this.epoch + 1);
		}
		return true;
	}
	// Ends every note with this person or tool account as its subject or its writer.
	forget(subject: string) {
		let ended = 0;
		for (const note of this.current()) {
			if (note.about.includes(subject) || note.by === subject) {
				ended += Number(this.end(note.id, "erased"));
			}
		}
		return ended;
	}
	// The notes about this subject are about the person `now`, and theirs to correct and to erase.
	rename(subject: string, now: string) {
		const named = (id: string) => (id === subject ? now : id);
		let renamed = false;
		for (const note of this.current()) {
			const { about, by, readers } = note;
			const people = "people" in readers ? readers.people : [];
			if (about.includes(subject) || by === subject || people.includes(subject)) {
				this.kv.put(`note:${note.id}`, {
					...note,
					about: [...new Set(about.map(named))],
					by: named(by),
					readers: people.length === 0 ? readers : { people: [...new Set(people.map(named))] },
				} satisfies Note);
				renamed = true;
			}
		}
		return renamed;
	}
	// Ends every note that rests on one of these rows.
	lost(sources: readonly Ref[]) {
		let ended = 0;
		for (const note of this.current()) {
			if (
				note.sources.some((source) =>
					sources.some((gone) => gone.kind === source.kind && gone.id === source.id),
				)
			) {
				ended += Number(this.end(note.id, "source gone"));
			}
		}
		return ended;
	}
	// The notes that every reader of the circle may open. `ask` answers for the circles
	// that only a tool or a membership knows; without an answer the note is left out.
	async select(circle: Readers, ask: (of: readonly Readers[]) => Promise<readonly boolean[]>) {
		const notes = this.current();
		const local = notes.map((note) => opens(circle, note.readers));
		const open = notes.filter((_, index) => local[index] === "ask");
		const answers = open.length === 0 ? [] : await ask(open.map((note) => note.readers));
		return notes.filter((note, index) => {
			if (local[index] !== "ask") {
				return local[index] === "yes";
			}
			return answers[open.indexOf(note)] === true;
		});
	}
}
