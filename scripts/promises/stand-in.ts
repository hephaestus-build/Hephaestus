/**
 * The one stand-in for everything that the server calls: GitLab at the root, a model provider below `/model`, Slack, and
 * a mail server at its own port. It keeps every request and every email, so a promise can look for a marker in all that
 * left the server. It answers what the promises need and says 404 to the rest.
 *
 * `setup.ts` starts it once, before the first test. The server accepts it as its GitLab only at the address in
 * `hephaestus.e2e.scm-origin`, so the address is fixed.
 */
import { once } from "node:events";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";

import { asArray, asRecord, asString, isRecord, parseJson } from "../lib/json.ts";
import { startMailbox } from "./mailbox.ts";
import { SlackStandIn } from "./slack-stand-in.ts";

export const STAND_IN = process.env.HEPHAESTUS_E2E_SCM_ORIGIN ?? "http://127.0.0.1:8099";
/** The account of the token that the server uses. */
const ACCOUNT = { id: 1, username: "hephaestus" };

export interface Received {
	method: string;
	path: string;
	body: string;
	/** The key or token that the server sent with it. */
	authorization: string;
	/** The path of the project whose ID is in the address, or empty. */
	project: string;
}

/** A project of its own group. The group has the project's ID and the first part of its path. */
export interface Project {
	id: string;
	path: string;
	mergeRequest: { id: string; number: number; head: string };
	/** The people of the group, each with an ID and a user name. All of them can read the project. */
	people: { id: string; username: string }[];
	/** A group below it, which then holds the project. GitLab says that everybody in `people` is a member. */
	team?: { id: string; path: string };
	/** Whether everybody can read the project, also without an account at GitLab. */
	isPublic?: boolean;
}

/** Where GitLab sends the events of a group, and what it proves itself with. */
export interface Webhook {
	url: string;
	token: string;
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

/**
 * Adds the project, or its next merge request. An earlier one keeps its comments and can still be read, but `comments`
 * and a query of GraphQL see only the last one.
 */
export async function addProject(project: Project): Promise<void> {
	await control("projects", project);
}

/** Every request that the server has sent so far, in order. */
export async function received(): Promise<Received[]> {
	return asArray(await control("received"), "received").map((entry) => {
		const { method, path, body, authorization, project } = asRecord(entry, "received request");
		return {
			method: asString(method, "method"),
			path: asString(path, "path"),
			body: asString(body, "body"),
			authorization: asString(authorization, "authorization"),
			project: asString(project, "project"),
		};
	});
}

/** Whether a request names the project by its path, or by the ID that stands for it in an address. */
export const isAbout = (project: string, { path, body, project: named }: Received) =>
	named === project || `${decodeURIComponent(path)} ${body}`.includes(project);

/**
 * From now on, GitLab does not answer a request about `project` until `release`. With `afterRead`, that starts only after
 * the next read of the merge request itself, which it still answers.
 */
export async function hold(project: string, { afterRead = false } = {}): Promise<void> {
	await control("hold", { project, afterRead });
}

/** How many reads of the merge request of `project` wait for `release`. */
export async function waiting(project: string): Promise<number> {
	return Number(await control(`waiting?project=${encodeURIComponent(project)}`));
}

export async function release(project: string): Promise<void> {
	await control("release", { project });
}

/** The comments on the merge request of `project`. */
export async function comments(project: string): Promise<string[]> {
	return asArray(await control(`comments?project=${encodeURIComponent(project)}`), "comments").map(
		(body) => asString(body, "comment"),
	);
}

/** Puts a comment of the server's account on the merge request of `project`, and returns its number. */
export async function addComment(project: string, body: string): Promise<number> {
	return Number(asRecord(await control("notes", { project, body }), "comment").id);
}

/** The webhook that the server registered for the group of `project` and has not removed. */
export async function webhookOf(project: string): Promise<Webhook | undefined> {
	const webhook = asArray(
		await control(`webhooks?project=${encodeURIComponent(project)}`),
		"webhooks",
	)
		.map((entry) => asRecord(entry, "webhook"))
		.at(-1);
	return (
		webhook && {
			url: asString(webhook.url, "webhook address"),
			token: asString(webhook.token, "webhook token"),
		}
	);
}

/** What the server wrote in this channel of Slack. */
export async function slackMessages(channel: string): Promise<string[]> {
	const all = await received();
	return all
		.filter(({ path }) => path === "/api/chat.postMessage")
		.map(({ body }) => new URLSearchParams(body))
		.filter((message) => message.get("channel") === channel)
		.map((message) => message.get("text") ?? "");
}

/** The emails to this address, each with its headers. */
export async function emails(address: string): Promise<string[]> {
	const all = await received();
	return all
		.filter(({ method, path }) => method === "SMTP" && path === address)
		.map(({ body }) => body);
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
	// GitLab says with each list whether a page follows. Each list here has one page.
	response.writeHead(status, { "content-type": "application/json", "x-next-page": "" }).end(text);
}

function parsed(body: string): Record<string, unknown> {
	const value: unknown = body === "" ? {} : parseJson(body);
	return isRecord(value) ? value : {};
}

const visibilityOf = ({ isPublic = false }: Project) => (isPublic ? "public" : "private");
const placeOf = ({ path, mergeRequest }: Project) => `${path}!${mergeRequest.number}`;

class GitLab {
	readonly #projects = new Map<string, Project>();
	/** The comments on each merge request, by the path of its project and its number. */
	readonly #notes = new Map<string, { project: Project; notes: Note[] }>();
	/** The webhooks of each group, by its ID. */
	readonly #webhooks = new Map<string, (Webhook & { id: number })[]>();
	#lastNote = 0;
	#lastWebhook = 0;

	add(project: Project): void {
		this.#projects.set(project.path, project);
		this.#notes.set(placeOf(project), { project, notes: this.#notesOn(project) });
	}

	#notesOn(project: Project | undefined): Note[] {
		return (project && this.#notes.get(placeOf(project))?.notes) ?? [];
	}

	comments(project: string): string[] {
		return this.#notesOn(this.#projects.get(project)).map((note) => note.body);
	}

	addNote(project: string, body: string): Note {
		return this.#write(this.#notesOn(this.#projects.get(project)), body);
	}

	#write(notes: Note[], body: string): Note {
		this.#lastNote += 1;
		const note = { id: this.#lastNote, body };
		notes.push(note);
		return note;
	}

	/** The path of the project whose ID is in this address, or empty. */
	projectIn(pathname: string): string {
		const id = /\/projects\/(?<id>\d+)(?:\/|$)/u.exec(pathname)?.groups?.id;
		return [...this.#projects.values()].find((project) => project.id === id)?.path ?? "";
	}

	webhooks(project: string): Webhook[] {
		return this.#webhooks.get(this.#projects.get(project)?.id ?? "") ?? [];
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
		const listed = this.#groupOrReaders(route);
		if (listed) {
			return listed;
		}
		const webhook = this.#groupWebhooks(route, body);
		if (webhook) {
			return webhook;
		}
		const below =
			/^(?<method>\w+) \/projects\/(?<project>[^/]+)\/merge_requests\/(?<number>\d+)(?:\/(?<rest>.+))?$/u.exec(
				route,
			)?.groups;
		// GitLab takes the path of a project or its ID.
		const named = decodeURIComponent(below?.project ?? "");
		const on = [...this.#notes.values()].find(
			({ project: { id, path, mergeRequest } }) =>
				(path === named || id === named) && mergeRequest.number === Number(below?.number),
		);
		return on && this.#mergeRequest(on, `${below?.method ?? ""} ${below?.rest ?? ""}`, body);
	}

	/** A group, its projects, or the people who can read a project. */
	#groupOrReaders(route: string): { status: number; body: unknown } | undefined {
		const asked =
			/^GET \/(?<list>groups|projects)\/(?<id>\d+)(?:\/(?<rest>projects|users))?$/u.exec(
				route,
			)?.groups;
		const project = [...this.#projects.values()].find(({ id }) => id === asked?.id);
		if (asked === undefined || project === undefined) {
			return undefined;
		}
		const { list = "", rest = "" } = asked;
		switch (`${list} ${rest}`) {
			case "groups ": {
				return { status: 200, body: restGroup(project) };
			}
			case "groups projects": {
				return { status: 200, body: [restProject(project)] };
			}
			case "projects users": {
				return {
					status: 200,
					body: project.people.map(({ id, username }) => ({ id: Number(id), username })),
				};
			}
			default: {
				return undefined;
			}
		}
	}

	#groupWebhooks(route: string, body: string): { status: number; body: unknown } | undefined {
		const asked =
			/^(?<method>GET|POST|DELETE) \/groups\/(?<group>\d+)\/hooks(?:\/(?<id>\d+))?$/u.exec(
				route,
			)?.groups;
		if (asked === undefined) {
			return undefined;
		}
		const { method, group = "", id: webhook } = asked;
		const webhooks = this.#webhooks.get(group) ?? [];
		if (method === "POST") {
			const { url, token } = parsed(body);
			this.#lastWebhook += 1;
			const made = {
				id: this.#lastWebhook,
				url: asString(url, "webhook address"),
				token: asString(token, "webhook token"),
			};
			this.#webhooks.set(group, [...webhooks, made]);
			return { status: 201, body: { id: made.id, url: made.url } };
		}
		// GitLab never tells the token again.
		const listed = webhooks.map(({ id, url }) => ({ id, url }));
		if (webhook === undefined) {
			return { status: 200, body: listed };
		}
		const one = listed.find(({ id }) => id === Number(webhook));
		if (one && method === "DELETE") {
			this.#webhooks.set(
				group,
				webhooks.filter(({ id }) => id !== Number(webhook)),
			);
			return { status: 204, body: undefined };
		}
		return one && { status: 200, body: one };
	}

	#mergeRequest(
		{ project, notes }: { project: Project; notes: Note[] },
		route: string,
		body: string,
	): { status: number; body: unknown } | undefined {
		const one = /^(?<method>GET|DELETE) (?:discussions\/\d+\/)?notes\/(?<id>\d+)$/u.exec(
			route,
		)?.groups;
		if (one) {
			const at = notes.findIndex(({ id }) => id === Number(one.id));
			const note = notes[at];
			if (note === undefined) {
				return { status: 404, body: { message: "404 Not found" } };
			}
			if (one.method === "DELETE") {
				notes.splice(at, 1);
				return { status: 204, body: undefined };
			}
			return { status: 200, body: restNote(project)(note) };
		}
		switch (route) {
			case "GET ": {
				return { status: 200, body: restMergeRequest(project) };
			}
			case "GET notes": {
				return { status: 200, body: notes.map(restNote(project)) };
			}
			case "GET discussions": {
				return { status: 200, body: notes.map(restDiscussion(project)) };
			}
			case "POST discussions": {
				const note = this.#write(notes, asString(parsed(body).body, "comment"));
				return { status: 201, body: restDiscussion(project)(note) };
			}
			case "GET draft_notes": {
				return { status: 200, body: [] };
			}
			default: {
				return undefined;
			}
		}
	}

	/** Those of `userIds` who are in the team at `path`: each is a direct member, and the group gets nobody from another one. */
	#membersOf(path: unknown, userIds: readonly unknown[]): unknown {
		const project = [...this.#projects.values()].find(({ team }) => team?.path === path);
		return (
			project?.team && {
				id: `gid://gitlab/Group/${project.team.id}`,
				direct: {
					nodes: project.people
						.map((person) => ({
							user: graphQlUser(person),
							accessLevel: { stringValue: "DEVELOPER", integerValue: 30 },
						}))
						.filter(({ user }) => userIds.includes(user.id)),
				},
				inherited: { nodes: [] },
				invited: { nodes: [] },
			}
		);
	}

	/** The projects, the teams and the people that these IDs name. */
	#named(ids: readonly unknown[]): unknown {
		const projects = [...this.#projects.values()];
		return {
			projects: {
				nodes: projects
					.map((project) => ({
						id: `gid://gitlab/Project/${project.id}`,
						fullPath: project.path,
						name: project.path.split("/")[1],
						webUrl: `${STAND_IN}/${project.path}`,
						visibility: visibilityOf(project),
						archived: false,
						group: graphQlGroup(
							project.team ?? { id: project.id, path: project.path.split("/")[0] ?? "" },
						),
					}))
					.filter(({ id }) => ids.includes(id)),
			},
			groups: {
				nodes: projects
					.flatMap(({ team }) => (team === undefined ? [] : [team]))
					.map(graphQlGroup)
					.filter(({ id }) => ids.includes(id)),
			},
			users: {
				nodes: projects
					.flatMap(({ people }) => people)
					.map(graphQlUser)
					.filter(({ id }) => ids.includes(id)),
			},
		};
	}

	/** The fields of a merge request that a send reads. One answer serves each query, whatever it asks. */
	#graphQl({ variables }: Record<string, unknown>): unknown {
		const ids = isRecord(variables) ? variables.ids : undefined;
		if (Array.isArray(ids)) {
			return this.#named(ids);
		}
		const userIds = isRecord(variables) ? variables.userIds : undefined;
		if (Array.isArray(userIds)) {
			return { group: this.#membersOf(asRecord(variables, "variables").fullPath, userIds) };
		}
		const path = isRecord(variables) ? (variables.fullPath ?? variables.project) : undefined;
		const project = this.#projects.get(typeof path === "string" ? path : "");
		const currentUser = { id: `gid://gitlab/User/${ACCOUNT.id}`, username: ACCOUNT.username };
		if (project === undefined) {
			return { currentUser, project: null };
		}
		const { id, number, head } = project.mergeRequest;
		const notes = this.#notesOn(project).map(graphQlNote);
		return {
			currentUser,
			project: {
				id: `gid://gitlab/Project/${project.id}`,
				fullPath: project.path,
				repository: { commit: { sha: head } },
				projectMembers: {
					pageInfo: { hasNextPage: false, endCursor: null },
					nodes: project.people.map((person) => ({
						__typename: "GroupMember",
						group: { id: `gid://gitlab/Group/${project.team?.id ?? project.id}` },
						expiresAt: null,
						user: graphQlUser(person),
						accessLevel: { stringValue: "DEVELOPER", integerValue: 30 },
					})),
				},
				// The name under which the check after a restore asks for the merge request.
				target: {
					notes: { pageInfo: { hasPreviousPage: false, startCursor: null }, nodes: notes },
				},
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

const restNote = (project: Project) => (note: Note) => ({
	...note,
	noteable_id: Number(project.mergeRequest.id),
	type: null,
	author: ACCOUNT,
	system: false,
	internal: false,
});

/** Each comment is a discussion of its own, with the same number. */
const restDiscussion = (project: Project) => (note: Note) => ({
	id: String(note.id),
	notes: [restNote(project)(note)],
});

const restMergeRequest = ({ id: project, mergeRequest: { id, number, head } }: Project) => ({
	id: Number(id),
	project_id: Number(project),
	iid: number,
	state: "opened",
	sha: head,
	draft: false,
	discussion_locked: null,
	updated_at: "2026-01-01T00:00:00Z",
});

const graphQlNote = ({ id, body }: Note) => ({
	id: `gid://gitlab/Note/${id}`,
	body,
	discussion: { id: `gid://gitlab/Discussion/${id}` },
	author: { id: `gid://gitlab/User/${ACCOUNT.id}` },
	position: null,
});

const graphQlGroup = ({ id, path }: { id: string; path: string }) => ({
	id: `gid://gitlab/Group/${id}`,
	fullPath: path,
	name: path.split("/").at(-1),
	webUrl: `${STAND_IN}/${path}`,
	visibility: "private",
});

const graphQlUser = ({ id, username }: Project["people"][number]) => ({
	id: `gid://gitlab/User/${id}`,
	username,
	name: username,
	webUrl: `${STAND_IN}/${username}`,
	avatarUrl: null,
	publicEmail: null,
	bot: false,
});

const restGroup = ({ id, path }: Project) => ({
	id: Number(id),
	name: path.split("/")[0],
	path: path.split("/")[0],
	full_path: path.split("/")[0],
	visibility: "private",
});

const restProject = (project: Project) => ({
	id: Number(project.id),
	name: project.path.split("/")[1],
	path_with_namespace: project.path,
	visibility: visibilityOf(project),
});

function readProject(value: unknown): Project {
	const { id, path, mergeRequest, people, team, isPublic } = asRecord(value, "project");
	const request = asRecord(mergeRequest, "merge request");
	return {
		id: asString(id, "project id"),
		path: asString(path, "project path"),
		isPublic: isPublic === true,
		mergeRequest: {
			id: asString(request.id, "merge request id"),
			number: Number(request.number),
			head: asString(request.head, "merge request head"),
		},
		people: asArray(people, "people").map((entry) => {
			const person = asRecord(entry, "person");
			return { id: asString(person.id, "person id"), username: asString(person.username, "name") };
		}),
		...(isRecord(team)
			? { team: { id: asString(team.id, "team id"), path: asString(team.path, "team path") } }
			: {}),
	};
}

interface Hold extends PromiseWithResolvers<undefined> {
	started: boolean;
	/** How many reads of a merge request it has kept. */
	reads: number;
}

function standIn() {
	const gitlab = new GitLab();
	const slack = new SlackStandIn();
	const requests: Received[] = [];
	const held = new Map<string, Hold>();
	/** What the tests ask of the stand-in itself. */
	const controls: Record<string, (body: string, url: URL) => unknown> = {
		projects: (body) => {
			gitlab.add(readProject(parseJson(body)));
			return {};
		},
		received: () => requests,
		comments: (_, url) => gitlab.comments(url.searchParams.get("project") ?? ""),
		notes: (body) => {
			const { project, body: text } = parsed(body);
			return gitlab.addNote(asString(project, "project"), asString(text, "comment"));
		},
		hold: (body) => {
			const { project, afterRead } = parsed(body);
			const name = asString(project, "project");
			// What an earlier hold still keeps goes on.
			held.get(name)?.resolve(undefined);
			held.set(name, {
				...Promise.withResolvers<undefined>(),
				started: afterRead !== true,
				reads: 0,
			});
			return {};
		},
		waiting: (_, url) => held.get(url.searchParams.get("project") ?? "")?.reads ?? 0,
		release: (body) => {
			held.get(asString(parsed(body).project, "project"))?.resolve(undefined);
			return {};
		},
		webhooks: (_, url) => gitlab.webhooks(url.searchParams.get("project") ?? ""),
	};
	const handle = async (request: IncomingMessage, response: ServerResponse) => {
		const url = new URL(request.url ?? "/", STAND_IN);
		const method = request.method ?? "GET";
		const body = await read(request);
		const asked = controls[url.pathname.replace("/stand-in/", "")];
		if (asked) {
			answer(response, 200, asked(body, url));
			return;
		}
		const authorization =
			request.headers.authorization ?? String(request.headers["private-token"] ?? "");
		const asking = {
			method,
			path: `${url.pathname}${url.search}`,
			body,
			authorization,
			project: gitlab.projectIn(url.pathname),
		};
		requests.push(asking);
		const isRead = method === "GET" && /\/merge_requests\/\d+$/u.test(url.pathname);
		for (const [project, kept] of held) {
			if (!isAbout(project, asking)) {
				continue;
			}
			if (!kept.started) {
				kept.started = isRead;
				continue;
			}
			kept.reads += isRead ? 1 : 0;
			await kept.promise;
		}
		const known =
			method === "GET" && url.pathname === "/model/v1/models"
				? { status: 200, body: { object: "list", data: [{ id: "stand-in", object: "model" }] } }
				: (slack.answer(url, body, authorization) ?? gitlab.answer(method, url, body));
		answer(
			response,
			known?.status ?? 404,
			known === undefined ? { message: "404 Not Found" } : known.body,
		);
	};
	const server = createServer((request, response) => {
		void (async () => {
			try {
				await handle(request, response);
			} catch {
				response.writeHead(500).end();
			}
		})();
	});
	return { server, requests };
}

/** Starts the stand-in and returns how to stop it. */
export async function startStandIn(): Promise<() => void> {
	const { hostname, port } = new URL(STAND_IN);
	const { server, requests } = standIn();
	// Node ends a connection after five idle seconds. A request that arrives at that moment would get no answer.
	server.keepAliveTimeout = 0;
	server.listen(Number(port), hostname);
	await once(server, "listening");
	const stopMailbox = await startMailbox(hostname, (address, body) => {
		requests.push({ method: "SMTP", path: address, body, authorization: "", project: "" });
	});
	return () => {
		stopMailbox();
		server.close();
		server.closeAllConnections();
	};
}
