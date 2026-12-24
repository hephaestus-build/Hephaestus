/**
 * The one stand-in for everything that the server calls: GitLab at the root, a model provider below `/model`. It keeps
 * every request, so a promise can look for a marker in all that left the server. It answers what the promises need and
 * says 404 to the rest.
 *
 * `setup.ts` starts it once, before the first test. The server accepts it as its GitLab only at the address in
 * `hephaestus.e2e.scm-origin`, so the address is fixed.
 */
import { once } from "node:events";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";

import { asArray, asRecord, asString, isRecord, parseJson } from "../lib/json.ts";

export const STAND_IN = process.env.HEPHAESTUS_E2E_SCM_ORIGIN ?? "http://127.0.0.1:8099";
/** The account of the token that the server uses. */
const ACCOUNT = { id: 1, username: "hephaestus" };

export interface Received {
	method: string;
	path: string;
	body: string;
}

/** A project of its own group. The group has the project's ID and the first part of its path. */
export interface Project {
	id: string;
	path: string;
	mergeRequest: { id: string; number: number; head: string };
}

interface Note {
	id: number;
	body: string;
}

async function control(path: string, body?: unknown): Promise<unknown> {
	const response = await fetch(`${STAND_IN}/stand-in/${path}`, {
		method: body === undefined ? "GET" : "POST",
		...(body === undefined ? {} : { body: JSON.stringify(body) }),
	});
	if (!response.ok) {
		throw new Error(`the stand-in answered ${response.status} to ${path}`);
	}
	return response.json();
}

export async function addProject(project: Project): Promise<void> {
	await control("projects", project);
}

/** Every request that the server has sent so far, in order. */
export async function received(): Promise<Received[]> {
	return asArray(await control("received"), "received").map((entry) => {
		const { method, path, body } = asRecord(entry, "received request");
		return {
			method: asString(method, "method"),
			path: asString(path, "path"),
			body: asString(body, "body"),
		};
	});
}

/** The comments on the merge request of `project`. */
export async function comments(project: string): Promise<string[]> {
	return asArray(await control(`comments?project=${encodeURIComponent(project)}`), "comments").map(
		(body) => asString(body, "comment"),
	);
}

async function read(request: IncomingMessage): Promise<string> {
	const chunks: Buffer[] = [];
	for await (const part of request) {
		chunks.push(Buffer.isBuffer(part) ? part : Buffer.from(String(part)));
	}
	return Buffer.concat(chunks).toString("utf8");
}

function answer(response: ServerResponse, status: number, body: unknown): void {
	const text = body === undefined ? "" : JSON.stringify(body);
	response.writeHead(status, { "content-type": "application/json" }).end(text);
}

function parsed(body: string): Record<string, unknown> {
	const value: unknown = body === "" ? {} : parseJson(body);
	return isRecord(value) ? value : {};
}

class GitLab {
	readonly #projects = new Map<string, Project>();
	readonly #notes = new Map<string, Note[]>();
	#lastNote = 0;

	add(project: Project): void {
		this.#projects.set(project.path, project);
		this.#notes.set(project.path, []);
	}

	comments(project: string): string[] {
		return (this.#notes.get(project) ?? []).map((note) => note.body);
	}

	/** What GitLab answers, or undefined for a path that no promise needs. */
	answer(method: string, url: URL, body: string): { status: number; body: unknown } | undefined {
		if (url.pathname === "/api/graphql") {
			return { status: 200, body: { data: this.#graphQl(parsed(body)) } };
		}
		const route = `${method} ${url.pathname.replace(/^\/api\/v4/u, "")}`;
		if (route === "GET /user") {
			return { status: 200, body: ACCOUNT };
		}
		if (route === "GET /personal_access_tokens/self") {
			return { status: 200, body: { scopes: ["api"] } };
		}
		const group = /^GET \/groups\/(?<id>\d+)(?<projects>\/projects)?$/u.exec(route)?.groups;
		if (group) {
			const project = [...this.#projects.values()].find(({ id }) => id === group.id);
			return (
				project && {
					status: 200,
					body: group.projects === undefined ? restGroup(project) : [restProject(project)],
				}
			);
		}
		const below =
			/^(?<method>\w+) \/projects\/(?<project>[^/]+)\/merge_requests\/\d+\/(?<rest>.+)$/u.exec(
				route,
			)?.groups;
		const project = this.#projects.get(decodeURIComponent(below?.project ?? ""));
		return (
			project && this.#mergeRequest(project, `${below?.method ?? ""} ${below?.rest ?? ""}`, body)
		);
	}

	#mergeRequest(
		project: Project,
		route: string,
		body: string,
	): { status: number; body: unknown } | undefined {
		const notes = this.#notes.get(project.path) ?? [];
		switch (route) {
			case "GET notes": {
				return {
					status: 200,
					body: notes.map((note) => ({ ...note, author: ACCOUNT, system: false, internal: false })),
				};
			}
			case "GET draft_notes": {
				return { status: 200, body: [] };
			}
			case "POST draft_notes/bulk_publish": {
				const { note } = parsed(body);
				if (typeof note === "string") {
					this.#lastNote += 1;
					notes.push({ id: this.#lastNote, body: note });
				}
				return { status: 204, body: undefined };
			}
			default: {
				return undefined;
			}
		}
	}

	/** The fields of a merge request that a send reads. One answer serves each query, whatever it asks. */
	#graphQl({ variables }: Record<string, unknown>): unknown {
		const path = isRecord(variables) ? variables.fullPath : undefined;
		const project = this.#projects.get(typeof path === "string" ? path : "");
		const currentUser = { id: `gid://gitlab/User/${ACCOUNT.id}`, username: ACCOUNT.username };
		if (project === undefined) {
			return { currentUser, project: null };
		}
		const { id, number, head } = project.mergeRequest;
		return {
			currentUser,
			project: {
				id: `gid://gitlab/Project/${project.id}`,
				fullPath: project.path,
				repository: { commit: { sha: head } },
				mergeRequest: {
					id: `gid://gitlab/MergeRequest/${id}`,
					iid: String(number),
					diffHeadSha: head,
					state: "opened",
					sourceBranch: "login",
					sourceBranchExists: true,
					sourceProject: { fullPath: project.path },
					discussions: { pageInfo: { hasNextPage: false, endCursor: null }, nodes: [] },
				},
			},
		};
	}
}

const restGroup = ({ id, path }: Project) => ({
	id: Number(id),
	name: path.split("/")[0],
	path: path.split("/")[0],
	full_path: path.split("/")[0],
	visibility: "private",
});

const restProject = ({ id, path }: Project) => ({
	id: Number(id),
	name: path.split("/")[1],
	path_with_namespace: path,
	visibility: "private",
});

function readProject(value: unknown): Project {
	const { id, path, mergeRequest } = asRecord(value, "project");
	const request = asRecord(mergeRequest, "merge request");
	return {
		id: asString(id, "project id"),
		path: asString(path, "project path"),
		mergeRequest: {
			id: asString(request.id, "merge request id"),
			number: Number(request.number),
			head: asString(request.head, "merge request head"),
		},
	};
}

function standIn() {
	const gitlab = new GitLab();
	const requests: Received[] = [];
	const handle = async (request: IncomingMessage, response: ServerResponse) => {
		const url = new URL(request.url ?? "/", STAND_IN);
		const method = request.method ?? "GET";
		const body = await read(request);
		if (url.pathname === "/stand-in/projects") {
			gitlab.add(readProject(parseJson(body)));
			answer(response, 200, {});
		} else if (url.pathname === "/stand-in/received") {
			answer(response, 200, requests);
		} else if (url.pathname === "/stand-in/comments") {
			answer(response, 200, gitlab.comments(url.searchParams.get("project") ?? ""));
		} else {
			requests.push({ method, path: `${url.pathname}${url.search}`, body });
			const known =
				method === "GET" && url.pathname === "/model/v1/models"
					? { status: 200, body: { object: "list", data: [{ id: "stand-in", object: "model" }] } }
					: gitlab.answer(method, url, body);
			answer(
				response,
				known?.status ?? 404,
				known === undefined ? { message: "404 Not Found" } : known.body,
			);
		}
	};
	return createServer((request, response) => {
		void (async () => {
			try {
				await handle(request, response);
			} catch {
				response.writeHead(500).end();
			}
		})();
	});
}

/** Starts the stand-in and returns how to stop it. */
export async function startStandIn(): Promise<() => void> {
	const { hostname, port } = new URL(STAND_IN);
	const server = standIn();
	// Node ends a connection after five idle seconds. A request that arrives at that moment would get no answer.
	server.keepAliveTimeout = 0;
	server.listen(Number(port), hostname);
	await once(server, "listening");
	return () => {
		server.close();
		server.closeAllConnections();
	};
}
