import { z } from "zod";

import { nonEmpty } from "@/lib/search-params";
import { hasText } from "@/lib/text";

/**
 * A work query: the filters of work, by the names that the address and the work reads share. One
 * value is the address of the page, the request of a read, the id of a drawer and the link of a
 * number. Nothing else writes a filter of work into an address or a request.
 *
 * The two lists below are the filters, in the order that the text of a query names them. A
 * filter of the first list takes several choices, and its key repeats: `type=a&type=b`.
 */
const MANY = [
	"tool",
	"type",
	"status",
	"place",
	"repository",
	"project",
	"person",
	"team",
	"group",
] as const;
const ONE = ["role", "from", "to", "q"] as const;

export type WorkQuery = Partial<Record<(typeof MANY)[number], string[]>> &
	Partial<Record<(typeof ONE)[number], string>> & {
		/** The keys of a count's query that this file does not name, as their own text. They go on to the read unchanged. */
		rest?: string;
	};

const CHOICE_LENGTH = 128;
const MOST_CHOICES = 32;
const REST_LENGTH = 2048;

/** The choices of one filter, each once. A choice that is empty or too long is no choice. */
export const choices = z
	.union([z.string().transform((value) => [value]), z.array(z.string())])
	.transform((values) =>
		nonEmpty(
			[...new Set(values)]
				.filter((value) => value !== "" && value.length <= CHOICE_LENGTH)
				.slice(0, MOST_CHOICES),
		),
	)
	.optional()
	.catch(undefined);

/** Choices that are ids. The router reads an id without a letter, `repository=19`, as a number. */
export const ids = z.preprocess(
	(value) => [value].flat().map((id: unknown) => (typeof id === "number" ? String(id) : id)),
	choices,
);

const text = z.string().min(1).max(CHOICE_LENGTH).optional().catch(undefined);

const schema = z.object({
	tool: choices,
	type: choices,
	status: choices,
	place: choices,
	repository: choices,
	project: choices,
	person: choices,
	team: choices,
	group: choices,
	role: text,
	from: text,
	to: text,
	q: text,
	rest: z.string().min(1).max(REST_LENGTH).optional().catch(undefined),
});

const KNOWN = new Set<string>([...MANY, ...ONE]);

/**
 * The query that an object names: the search of an address, or a query with a change. A key that
 * is no filter is left out and a value that is no choice is dropped, never thrown.
 */
export function parseWorkQuery(raw: unknown): WorkQuery {
	const read = schema.catch({}).parse(raw);
	// A filter without a value has no key, so two queries with the same filters are equal.
	const query: WorkQuery = {};
	for (const key of MANY) {
		const value = read[key];
		if (value !== undefined) {
			query[key] = value;
		}
	}
	for (const key of ONE) {
		const value = read[key];
		if (value !== undefined) {
			query[key] = value;
		}
	}
	if (read.rest !== undefined) {
		query.rest = read.rest;
	}
	return query;
}

/**
 * The one text of a query: its keys in one order, as an address writes them,
 * `type=gitlab.merge_request&status=open`. The same filters always give the same text. It is the
 * id of the drawer that lists the work of the query.
 */
export function filterText(query: WorkQuery): string {
	const known = new URLSearchParams();
	for (const key of MANY) {
		for (const value of query[key] ?? []) {
			known.append(key, value);
		}
	}
	for (const key of ONE) {
		const value = query[key];
		if (value !== undefined) {
			known.append(key, value);
		}
	}
	return [known.toString(), query.rest].filter(hasText).join("&");
}

/**
 * The query that a text names: the `query` of a count, or the id of a drawer. A key that this
 * file does not name is kept in `rest`, so the read gets what the count gave.
 */
export function filtersOf(queryText: string): WorkQuery {
	const pairs = [...new URLSearchParams(queryText)];
	const valuesOf = (key: string) =>
		pairs.filter(([name]) => name === key).map(([, value]) => value);
	return parseWorkQuery({
		...Object.fromEntries(MANY.map((key) => [key, valuesOf(key)])),
		...Object.fromEntries(ONE.map((key) => [key, valuesOf(key)[0]])),
		rest: new URLSearchParams(pairs.filter(([key]) => !KNOWN.has(key))).toString(),
	});
}

/**
 * The same query with the filters of `patch` set: one step further into the work. A filter set to
 * `undefined` leaves the query, which is the step back.
 */
export function narrow(query: WorkQuery, patch: WorkQuery): WorkQuery {
	return parseWorkQuery({ ...query, ...patch });
}

/** The key of a tool in a query: the name in front of its types, `github` of `github.issue`. */
export function toolKey(provider: string): string {
	return provider.toLowerCase();
}
