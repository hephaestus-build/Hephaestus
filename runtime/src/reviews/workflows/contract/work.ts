import {
	arr,
	bool,
	compile,
	int,
	lit,
	map,
	num,
	obj,
	oneOf,
	opt,
	str,
	union,
	type Static,
} from "@earendil-works/pi-schema";

const name = (description: string) =>
	str({ description, minLength: 1, maxLength: 1024, pattern: String.raw`\S` });
const cursor = opt(name("Continue the same query with its returned cursor."));
// The members of a location are those of the server. A location has one or more forms: lines, text, region, cell.
const location = obj({
	side: opt(oneOf(["OLD", "NEW"])),
	startLine: opt(int({ minimum: 1 })),
	endLine: opt(int({ minimum: 1 })),
	quote: opt(name("Words of the part, exactly as they are.")),
	quoteBefore: opt(name("Words directly before the quote, if the quote occurs more than once.")),
	quoteAfter: opt(name("Words directly after the quote.")),
	x: opt(num()),
	y: opt(num()),
	width: opt(num({ minimum: 0 })),
	height: opt(num({ minimum: 0 })),
	row: opt(int({ minimum: 1 })),
	column: opt(int({ minimum: 1 })),
});
const reference = {
	item: name("Use the item reference that the host or a previous read supplied."),
	partType: opt(
		name("Choose one of the part types declared for this item. Omit it for the item itself."),
	),
	partKey: opt(name("Use the returned key of one part of this type.")),
	version: opt(name("Use a version returned for this item. Omit it to use the bound version.")),
};

export const readSchemas = {
	find: obj({
		kind: name("Choose an available kind of work."),
		filter: str({
			description: "Use the filter syntax for this kind. An empty filter lists items.",
			maxLength: 1024,
		}),
		cursor,
	}),
	open: obj({
		...reference,
		field: opt(name("Read one named field of the item or of the part.")),
		location: opt(location),
		as: opt(oneOf(["picture"], { description: "Ask for the picture of a part that has one." })),
		versions: opt(bool({ description: "Also list the saved versions of the item." })),
		cursor,
	}),
	search: obj({
		...reference,
		text: str({
			description: "Search the parts. Empty text lists the keys of a part type at a fixed version.",
			maxLength: 1024,
		}),
		cursor,
	}),
	follow: obj({
		...reference,
		relation: name(
			"Choose a relation declared for this item, or links for references in the text.",
		),
		incoming: opt(bool({ description: "Follow incoming references. The default is outgoing." })),
		cursor,
	}),
	history: obj({
		item: reference.item,
		partType: opt(name("List only the events about parts of this type.")),
		partKey: opt(name("List only the events about this part.")),
		after: opt(name("List only what happened after this time, such as 2026-01-31T08:00:00Z.")),
		before: opt(name("List only what happened before this time.")),
		cursor,
	}),
};

export type ReadName = keyof typeof readSchemas;
export type ReadInput<Name extends ReadName> = Static<(typeof readSchemas)[Name]>;

export const validators = {
	find: compile(readSchemas.find),
	open: compile(readSchemas.open),
	search: compile(readSchemas.search),
	follow: compile(readSchemas.follow),
	history: compile(readSchemas.history),
};

const gap = oneOf([
	"unavailable",
	"refused",
	"too_large",
	"unsupported",
	"incomplete",
	"unresolved",
]);
const notSearched = opt(
	arr(name("Text the provider could not search."), { minItems: 1, maxItems: 100 }),
);
const refused = obj({
	state: lit("gap"),
	reason: gap,
	// The tool gives no answer now. Without this, the words are gone.
	away: opt(lit(true)),
	notSearched,
	field: opt(oneOf(["kind", "partType", "relation"])),
	valid: opt(arr(str())),
});
const item = {
	title: opt(str()),
	nativeKey: opt(str()),
	link: opt(str()),
	item: str(),
	kind: str(),
	common: str(),
	instructions: str(),
	filterHelp: str(),
	partTypes: map(str()),
	relations: map(str()),
	partType: opt(str()),
	partKey: opt(str()),
	field: opt(str()),
	location: opt(location),
};
const partRef = obj({ partType: str(), partKey: str() });
export type PartRef = Static<typeof partRef>;
const fields = opt(map(str()));
// The item of the repository whose code or history this shows, or "" when nobody can say which. A session records it.
// No model sees this.
const code = opt(str());
const candidates = obj({
	state: lit("candidates"),
	code,
	// For a relation: `from` names the parts of the item that state it, `fields` what the tool says about it.
	items: arr(obj({ ...item, version: opt(str()), from: opt(arr(partRef)), fields }), {
		maxItems: 100,
	}),
	cursor: opt(str()),
	gap: opt(gap),
	notSearched,
	completeAt: opt(str()),
});
const value = str({ minLength: 1, maxLength: 1024, pattern: String.raw`\S` });
const time = str({ pattern: String.raw`^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z$` });
const person = {
	serverId: value,
	subject: value,
	teamId: opt(value),
	name: opt(value),
	accountId: opt(value),
};
export const writer = obj({ ...person, time });
export type Writer = Static<typeof writer>;
const about = obj({ part: partRef, location: opt(location), version: opt(str()) });
export type About = Static<typeof about>;
// What the tool says about a part. It comes with the first entry of the part.
const facts = {
	fields,
	writer: opt(writer),
	parent: opt(partRef),
	about: opt(about),
	aboutNow: opt(about),
};
export const partFacts = obj(facts);
export type PartFacts = Static<typeof partFacts>;
const opened = obj({
	state: lit("opened"),
	code,
	...item,
	version: str(),
	evidence: str(),
	image: opt(
		obj({
			mimeType: oneOf(["image/png", "image/jpeg"]),
			sha256: str({ pattern: "^[0-9a-f]{64}$" }),
		}),
	),
	cursor: opt(str()),
	fields,
	people: opt(arr(obj({ role: str(), ...person }))),
	counts: opt(map(int())),
	// Absent: the versions were not asked for. Empty: the item has none.
	versions: opt(
		arr(obj({ id: str(), time: opt(time), name: opt(str()), author: opt(obj(person)) })),
	),
	// A long part comes as several entries with the same type and key. The first one carries what the tool says.
	content: arr(
		obj({
			partType: str(),
			partKey: str(),
			version: str(),
			format: oneOf(["text", "code", "table", "image", "file", "unreadable"]),
			content: str(),
			...facts,
		}),
	),
	gap: opt(gap),
	// What the answer can lack, in words. Only an answer with a gap has it.
	missing: opt(str()),
	// The messages that this shows, without their words. A session asks for them again. No model sees this.
	told: opt(arr(obj({ item: str(), id: str(), words: str(), size: opt(int({ minimum: 1 })) }))),
});
const page = union([candidates, refused]);
// What happened, from the newest. The list is never known to be whole, so it always has a gap.
const events = obj({
	state: lit("events"),
	item: str(),
	// Hephaestus follows the item and keeps its events from this time on.
	since: time,
	events: arr(
		obj({
			event: str(),
			label: str(),
			partType: opt(str()),
			partKey: opt(str()),
			version: opt(str()),
			// As the tool dates the event. Absent if the tool does not say.
			time: opt(time),
			recorded: time,
			by: opt(obj(person)),
			onBehalfOf: opt(obj(person)),
			// A side without a value, a person and an item changed, and Hephaestus does not hold it.
			changes: arr(
				obj({
					field: str(),
					side: oneOf(["old", "new"]),
					value: opt(str()),
					person: opt(obj(person)),
					item: opt(str()),
					kind: opt(str()),
				}),
			),
		}),
		{ maxItems: 100 },
	),
	cursor: opt(str()),
	gap,
});

export const readResults = {
	find: page,
	open: union([opened, refused]),
	search: page,
	follow: page,
	history: union([events, refused]),
};
export type ReadResult<Name extends ReadName> = Static<(typeof readResults)[Name]>;
