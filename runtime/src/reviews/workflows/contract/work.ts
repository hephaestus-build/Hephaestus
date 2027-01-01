import {
	arr,
	bool,
	compile,
	lit,
	map,
	obj,
	oneOf,
	opt,
	str,
	union,
	type Static,
	int,
} from "@earendil-works/pi-schema";

const name = (description: string) =>
	str({ description, minLength: 1, maxLength: 1024, pattern: String.raw`\S` });
const cursor = opt(name("Continue the same query with its returned cursor."));
const part = {
	item: name("Use the item reference that the host or a previous read supplied."),
	part: name("Choose one of the parts declared for this item."),
	member: opt(name("Use the returned identifier of a file, comment or other member.")),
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
	open: obj({ ...part, cursor }),
	search: obj({
		...part,
		text: str({
			description: "Search the part. Empty text lists members of a pinned revision.",
			maxLength: 1024,
		}),
		cursor,
	}),
	follow: obj({
		...part,
		relation: name(
			"Choose a relation declared for this item, or links for references in the text.",
		),
		incoming: opt(bool({ description: "Follow incoming references. The default is outgoing." })),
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
	field: opt(oneOf(["kind", "part", "relation"])),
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
	parts: map(str()),
	relations: map(str()),
	part: str(),
	member: opt(str()),
	place: opt(str()),
	placeName: opt(str()),
};
// The item of the repository whose code or history this shows, or "" when nobody can say which. A session records it.
// No model sees this.
const code = opt(str());
const candidates = obj({
	state: lit("candidates"),
	code,
	items: arr(obj({ ...item, version: opt(str()), sourcePlaces: opt(arr(str())) }), {
		maxItems: 100,
	}),
	cursor: opt(str()),
	gap: opt(gap),
	notSearched,
	completeAt: opt(str()),
});
const value = str({ minLength: 1, maxLength: 1024, pattern: String.raw`\S` });
export const byline = obj({
	serverId: value,
	subject: value,
	teamId: opt(value),
	name: opt(value),
	time: str({ pattern: String.raw`^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z$` }),
	version: value,
	accountId: opt(value),
});
export type Byline = Static<typeof byline>;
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
	content: arr(
		obj({
			place: str(),
			placeName: opt(str()),
			byline: opt(byline),
			kind: oneOf(["text", "code", "table", "image", "file", "frame", "unreadable"]),
			content: str(),
		}),
	),
	gap: opt(gap),
	// The messages that this shows, without their words. A session asks for them again. No model sees this.
	told: opt(arr(obj({ item: str(), id: str(), words: str(), size: opt(int({ minimum: 1 })) }))),
});
const page = union([candidates, refused]);

export const readResults = {
	find: page,
	open: union([opened, refused]),
	search: page,
	follow: page,
};
export type ReadResult<Name extends ReadName> = Static<(typeof readResults)[Name]>;
