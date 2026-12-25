/** The running server as its people reach it: an address, a sign-in, and requests over HTTP. */
import { strict as assert } from "node:assert";
import { createHash, randomBytes, randomUUID } from "node:crypto";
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

/** The development build of the extension, which the `e2e` profile of the server accepts. */
const EXTENSION = "ijkajblcbajjpjbknfgdiiiljipafiko";

/** The proof that the app that started a sign-in is the one that ends it (RFC 7636). */
export function codePair(): { verifier: string; challenge: string } {
	const verifier = randomBytes(48).toString("base64url");
	return { verifier, challenge: createHash("sha256").update(verifier).digest("base64url") };
}

async function browserToken(username: string, admin: boolean): Promise<string> {
	const response = await fetch(`${SERVER_URL}/api/auth/dev-login`, {
		method: "POST",
		headers: { "content-type": "application/json" },
		body: JSON.stringify({ username, admin }),
	});
	assert.ok(response.ok, `the sign-in of ${username} answered ${response.status}`);
	const token = response.headers
		.getSetCookie()
		.map((cookie) => /^(?:__Host-)?HEPHAESTUS_AT=(?<token>[^;]+)/u.exec(cookie)?.groups?.token)
		.find((value) => value !== undefined);
	assert.ok(token !== undefined, "the sign-in set no session cookie");
	return token;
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
		const person = new Person(name, await browserToken(name, instanceAdmin));
		await completeTransparencyNotice(async (method, path, body) => person.json(method, path, body));
		return person;
	}

	/** Somebody whose token no server gave. */
	static stranger(): Person {
		return new Person("stranger", "no-token");
	}

	/** The same person in one more browser. */
	async inAnotherBrowser(): Promise<Person> {
		return new Person(this.name, await browserToken(this.name, false));
	}

	/** The same person in the browser extension, with the token that renews its session. */
	async inTheExtension(): Promise<{ person: Person; refreshToken: string }> {
		const { verifier: codeVerifier, challenge } = codePair();
		const redirectUri = `https://${EXTENSION}.chromiumapp.org/callback`;
		const query = new URLSearchParams({
			username: this.name,
			client_id: EXTENSION,
			redirect_uri: redirectUri,
			code_challenge: challenge,
			code_challenge_method: "S256",
			state: randomUUID(),
		});
		const redirect = await fetch(`${SERVER_URL}/api/auth/dev-login/client?${query}`, {
			redirect: "manual",
		});
		const code = new URL(redirect.headers.get("location") ?? "").searchParams.get("code");
		const { status, text } = await this.request("POST", "/auth/client/token", {
			clientId: EXTENSION,
			redirectUri,
			code,
			codeVerifier,
		});
		assert.equal(status, 200, "the extension got no token");
		const tokens = asRecord(parseJson(text), "tokens");
		return {
			person: new Person(this.name, asString(tokens.accessToken, "access token")),
			refreshToken: asString(tokens.refreshToken, "refresh token"),
		};
	}

	/** The same person in the editor that a team hands its work in from: the editor asks, and the person allows it. */
	async inTheEditor(accountId: string): Promise<Person> {
		const { verifier, challenge } = codePair();
		const pairing = asRecord(
			await this.json("POST", "/host/pairings", {
				clientKind: "FIGMA_PLUGIN",
				codeChallenge: challenge,
				codeChallengeMethod: "S256",
				deviceLabel: "Editor",
			}),
			"pairing",
		);
		const id = asString(pairing.pairingId, "pairing id");
		await this.json("POST", `/user/host-pairings/${id}/approval`, {
			expectedAccountId: Number(accountId),
			userCode: pairing.userCode,
		});
		const session = asRecord(
			await this.json("POST", `/host/pairings/${id}/session`, { codeVerifier: verifier }),
			"session",
		);
		return new Person(this.name, asString(session.accessToken, "access token"));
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

	/** Opens an event stream. `heard` is what came so far, until `stop` ends it. */
	async listen(path: string): Promise<{ heard: () => string; stop: () => void }> {
		const stopped = new AbortController();
		const response = await fetch(`${SERVER_URL}/api${path}`, {
			signal: stopped.signal,
			headers: { accept: "text/event-stream", authorization: `Bearer ${this.#token}` },
		});
		assert.equal(response.status, 200, `the stream ${path} did not open`);
		let text = "";
		const { body } = response;
		void (async () => {
			try {
				for await (const part of body?.pipeThrough(new TextDecoderStream()) ?? []) {
					text += part;
				}
			} catch (error) {
				if (!stopped.signal.aborted) {
					throw error;
				}
			}
		})();
		return {
			heard: () => text,
			stop: () => {
				stopped.abort();
			},
		};
	}
}

/** Repeats `read` until it returns a value; the failure says what never came. */
export async function eventually<T>(
	what: string,
	read: () => Promise<T | undefined>,
	{ seconds = 30, pause = 200 } = {},
): Promise<T> {
	const deadline = Date.now() + seconds * 1000;
	for (;;) {
		const value = await read();
		if (value !== undefined) {
			return value;
		}
		assert.ok(Date.now() < deadline, `${what} did not come in ${seconds} seconds`);
		await sleep(pause);
	}
}
