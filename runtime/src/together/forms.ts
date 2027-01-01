export type Id = string;
export interface Ref {
	kind: string;
	id: Id;
}
/** A session's address. It never changes: `personal:<workspace>/<person>`, `shared:<item>`, `place:<place>`, `workspace:<workspace>`. */
export type Address = `${"personal" | "shared" | "place" | "workspace"}:${string}`;
/** The people who may open a text. The tool answers for an item and a place; unknown is no. */
export type Readers =
	| { people: Id[] }
	| { item: Id }
	| { place: Id }
	| { workspace: Id; admins?: true };
/** Where a text comes from. A text can be opened by the people who may open every source. */
export type Source =
	| Ref
	/** A conversation with one circle of readers. It is a source of everything written in it. */
	| { kind: "conversation"; id: Id; readers: Readers };
