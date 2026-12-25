/** An AI client that a person let into one workspace, and the tools that the server gives it (MCP). */
import { strict as assert } from "node:assert";

import { asArray, asRecord, asString, parseJson } from "../lib/json.ts";
import type { Operation } from "./api-description.ts";
import { type Answer, codePair, type Person, SERVER_URL } from "./server.ts";
import { askForAGrant, type TeamWorkspace } from "./state.ts";

const CLIENT = "https://client.invalid/client.json";
const REDIRECT = "http://127.0.0.1:8099/callback";

export class AiClient {
	readonly #endpoint: string;
	readonly #token: string;

	private constructor(endpoint: string, token: string) {
		this.#endpoint = endpoint;
		this.#token = token;
	}

	/** The client asks, the person approves, and the client gets its token. Fails with the answer to the approval. */
	static async of(person: Person, workspace: TeamWorkspace): Promise<AiClient> {
		const endpoint = `/api/workspaces/${workspace.slug}/mcp`;
		const metadata = await fetch(`${SERVER_URL}/.well-known/oauth-protected-resource${endpoint}`);
		const { resource, scopes_supported: offered } = asRecord(
			await metadata.json(),
			"the description of the endpoint",
		);
		/** All that a client may ask for, so that no tool is left out. */
		const scopes = asArray(offered, "scopes").map((scope) => asString(scope, "scope"));
		const { verifier, challenge } = codePair();
		const request = {
			resource: asString(resource, "resource"),
			redirectUri: REDIRECT,
			clientId: CLIENT,
		};
		const id = await askForAGrant(workspace, person, { ...request, scopes, challenge });
		const { redirectUri } = asRecord(
			await person.json("PUT", `/mcp/oauth/requests/${id}/approval`, { scopes }),
			"the answer to the approval",
		);
		const code = new URL(asString(redirectUri, "redirect")).searchParams.get("code") ?? "";
		const response = await fetch(`${SERVER_URL}/api/mcp/oauth/token`, {
			method: "POST",
			body: new URLSearchParams({
				grant_type: "authorization_code",
				code,
				redirect_uri: request.redirectUri,
				client_id: request.clientId,
				code_verifier: verifier,
				resource: request.resource,
			}),
		});
		const tokens = asRecord(await response.json(), "tokens");
		return new AiClient(endpoint, asString(tokens.access_token, "access token"));
	}

	async #send(endpoint: string, method: string, params: unknown): Promise<Answer> {
		const response = await fetch(`${SERVER_URL}${endpoint}`, {
			method: "POST",
			headers: {
				authorization: `Bearer ${this.#token}`,
				accept: "application/json, text/event-stream",
				"content-type": "application/json",
			},
			body: JSON.stringify({ jsonrpc: "2.0", id: 1, method, params }),
		});
		return { status: response.status, text: await response.text() };
	}

	async #ask(method: string, params: unknown): Promise<Record<string, unknown>> {
		const { status, text } = await this.#send(this.#endpoint, method, params);
		assert.equal(status, 200, `${method} answered ${status}: ${text}`);
		const answer = asRecord(parseJson(text), method);
		return asRecord(
			answer.result ?? { isError: true, content: [{ text: JSON.stringify(answer.error) }] },
			method,
		);
	}

	/** The tools, each as an operation whose body is its arguments. */
	async tools(): Promise<Operation[]> {
		const { tools } = await this.#ask("tools/list", {});
		return asArray(tools, "tools").map((entry) => {
			const tool = asRecord(entry, "tool");
			const name = asString(tool.name, "name");
			const { readOnlyHint } = asRecord(tool.annotations ?? {}, name);
			return {
				method: readOnlyHint === true ? "GET" : "POST",
				route: name,
				name,
				parameters: [],
				body: asRecord(tool.inputSchema, name),
			};
		});
	}

	/** Calls the tool `name`. A tool refuses in its answer, so the status says 404, or 500 if the server failed. */
	async request(_method: string, name: string, body: unknown = {}): Promise<Answer> {
		const result = await this.#ask("tools/call", { name, arguments: body });
		const texts = asArray(result.content, name).map((part) => String(asRecord(part, name).text));
		const refusal = texts.some((text) => text.startsWith("The tool failed.")) ? 500 : 404;
		return {
			status: result.isError === true ? refusal : 200,
			text: [...texts, JSON.stringify(result.structuredContent ?? null)].join("\n"),
		};
	}

	/** What the tool finds, as the client reads it. */
	async read(name: string, body: unknown = {}): Promise<Record<string, unknown>> {
		const result = await this.#ask("tools/call", { name, arguments: body });
		assert.notEqual(result.isError, true, `${name} refused: ${JSON.stringify(result.content)}`);
		return asRecord(result.structuredContent, name);
	}

	/** The status with which the server answers this client at the address of `workspace`. */
	async statusAt({ slug }: Pick<TeamWorkspace, "slug">): Promise<number> {
		const { status } = await this.#send(`/api/workspaces/${slug}/mcp`, "tools/list", {});
		return status;
	}
}
