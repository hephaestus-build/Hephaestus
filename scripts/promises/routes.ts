/** Every read that the API description offers, asked as one person. */
import { strict as assert } from "node:assert";
import { readFile } from "node:fs/promises";
import path from "node:path";

import { parse } from "yaml";

import { asArray, asRecord, asString } from "../lib/json.ts";
import type { Answer, Person } from "./server.ts";

/** The values to ask with for each path or required query parameter, by its name in the API description. */
export type Ids = Readonly<Record<string, string | readonly string[]>>;

export interface Read extends Answer {
	route: string;
}

const AT_ONCE = 8;
/** The parameter of this one is optional in the description. The server counts the requests by address. */
const SIGN_IN = "/mcp/oauth/authorize";

/** The GET routes of `server/openapi.yaml`, with the parameters that a request must fill. */
async function reads(): Promise<{ route: string; query: string[] }[]> {
	const file = path.join(import.meta.dirname, "..", "..", "server", "openapi.yaml");
	const description = asRecord(parse(await readFile(file, "utf8")), "the API description");
	return Object.entries(asRecord(description.paths, "paths")).flatMap(([route, operations]) => {
		const { get } = asRecord(operations, route);
		if (get === undefined) {
			return [];
		}
		const query = asArray(asRecord(get, route).parameters ?? [], `${route} parameters`)
			.map((parameter) => asRecord(parameter, `${route} parameter`))
			.filter((parameter) => parameter.in === "query" && parameter.required === true)
			.map((parameter) => asString(parameter.name, `${route} parameter name`));
		return [{ route, query }];
	});
}

/** Every way to give each of `names` one of its values. */
function combinations(names: readonly string[], ids: Ids): Map<string, string>[] {
	let made = [new Map<string, string>()];
	for (const name of names) {
		const values = [ids[name] ?? []].flat();
		made = made.flatMap((chosen) => values.map((value) => new Map([...chosen, [name, value]])));
	}
	return made;
}

/**
 * Asks every read whose required parameters `ids` can fill, and `more` addresses whose optional parameters matter.
 * `notAsked` names the other routes.
 */
export async function readEverything(
	person: Person,
	ids: Ids,
	more: readonly string[] = [],
): Promise<{ answers: Read[]; notAsked: string[] }> {
	const notAsked: string[] = [];
	const requests = more.map((address) => ({ route: address, address }));
	for (const { route, query } of await reads()) {
		const names = [...route.matchAll(/\{(?<name>\w+)\}/gu)].map(
			(match) => match.groups?.name ?? "",
		);
		const needed = [...names, ...query];
		if (route === SIGN_IN || needed.some((name) => ids[name] === undefined)) {
			notAsked.push(route);
			continue;
		}
		for (const values of combinations(needed, ids)) {
			const value = (name: string) => values.get(name) ?? "";
			const filled = route.replaceAll(/\{(?<name>\w+)\}/gu, (_, name: string) =>
				encodeURIComponent(value(name)),
			);
			const search = new URLSearchParams(query.map((name) => [name, value(name)]));
			requests.push({ route, address: query.length === 0 ? filled : `${filled}?${search}` });
		}
	}
	const answers: Read[] = [];
	const queue = requests.values();
	await Promise.all(
		Array.from({ length: AT_ONCE }, async () => {
			for (const { route, address } of queue) {
				const answer = await person.request("GET", address);
				// An answer that failed shows nothing, so a search in it proves nothing.
				assert.ok(answer.status < 500 && answer.status !== 429, `${address}: ${answer.status}`);
				answers.push({ route, ...answer });
			}
		}),
	);
	return { answers, notAsked };
}
