/** The running server as its people reach it: an address, a sign-in, and requests over HTTP. */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";

import { asRecord, asString, parseJson } from "../lib/json.ts";
import { completeTransparencyNotice } from "../lib/research-consent.ts";

export const SERVER_URL = process.env.E2E_SERVER_URL ?? "http://127.0.0.1:8080";

/** A made-up word that stands for one secret, to look for it in every place where the secret must not be. */
export function marker(name: string): string {
	return `marker${name}${randomUUID().replaceAll("-", "")}`;
}

export interface Answer {
	status: number;
	text: string;
}

export class Person {
	readonly name: string;
	/** What the development sign-in stores as the contact address, so that `state.ts` finds the account. */
	readonly email: string;
	readonly #token: string;

	private constructor(name: string, token: string) {
		this.name = name;
		this.email = `${name}@dev.invalid`;
		this.#token = token;
	}

	/** A new person who has signed in and accepted the notice. An instance admin has no workspace of their own. */
	static async signIn(role: string, { instanceAdmin = false } = {}): Promise<Person> {
		const name = `${role}-${randomUUID().slice(0, 8)}`;
		const response = await fetch(`${SERVER_URL}/api/auth/dev-login`, {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({ username: name, admin: instanceAdmin }),
		});
		assert.ok(response.ok, `the sign-in of ${role} answered ${response.status}`);
		const token = response.headers
			.getSetCookie()
			.map((cookie) => /^(?:__Host-)?HEPHAESTUS_AT=(?<token>[^;]+)/u.exec(cookie)?.groups?.token)
			.find((value) => value !== undefined);
		assert.ok(token !== undefined, "the sign-in set no session cookie");
		const person = new Person(name, token);
		await completeTransparencyNotice(async (method, path, body) => person.json(method, path, body));
		return person;
	}

	async request(
		method: string,
		path: string,
		body?: unknown,
		headers: Readonly<Record<string, string>> = {},
	): Promise<Answer> {
		const response = await fetch(`${SERVER_URL}/api${path}`, {
			method,
			redirect: "manual",
			signal: AbortSignal.timeout(15_000),
			headers: {
				...headers,
				authorization: `Bearer ${this.#token}`,
				...(body === undefined ? {} : { "content-type": "application/json" }),
			},
			...(body === undefined ? {} : { body: JSON.stringify(body) }),
		});
		return { status: response.status, text: await response.text() };
	}

	/** Changes settings that the server changes only for a person who has read their current version. */
	async change(settings: string, body: unknown, part = ""): Promise<void> {
		const { etag } = asRecord(await this.json("GET", settings), settings);
		await this.json("PATCH", `${settings}${part}`, body, { "if-match": asString(etag, "etag") });
	}

	/** A request that must succeed, and its parsed answer. */
	async json(
		method: string,
		path: string,
		body?: unknown,
		headers?: Readonly<Record<string, string>>,
	): Promise<unknown> {
		const { status, text } = await this.request(method, path, body, headers);
		assert.ok(status >= 200 && status < 300, `${method} ${path} answered ${status}: ${text}`);
		return text === "" ? undefined : parseJson(text);
	}
}

/** Repeats `read` until it returns a value; the failure says what never came. */
export async function eventually<T>(
	what: string,
	read: () => Promise<T | undefined>,
	seconds = 15,
): Promise<T> {
	const deadline = Date.now() + seconds * 1000;
	for (;;) {
		const value = await read();
		if (value !== undefined) {
			return value;
		}
		assert.ok(Date.now() < deadline, `${what} did not come in ${seconds} seconds`);
		await sleep(200);
	}
}
