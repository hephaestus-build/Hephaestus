/** Run by OutlineCourseIntegrationTest against a fresh server and database. */
import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
import { once } from "node:events";
import { createServer } from "node:http";
import { text } from "node:stream/consumers";
import { startCourseRuntime } from "../runtime/test/course-runtime.ts";
import {
	askCourseQuestion,
	checkPrivateReviews,
	configureCourse,
	courseModelProbe,
	firstReview,
} from "./lib/application-course.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { Person, SERVER_URL, eventually } from "./promises/server.ts";

const port = Number(process.env.OUTLINE_RECORDING_PORT);
const origin = "https://outline.example.test";
const team = { id: randomUUID(), name: "Course" };
const author = {
	id: randomUUID(),
	name: "Author",
	email: "writer@example.test",
	role: "member",
	isSuspended: false,
};
const writer = { id: randomUUID(), name: "Hephaestus", role: "admin", isSuspended: false };
const collection = {
	id: randomUUID(),
	name: "Operations",
	permission: "read",
	urlId: "operations",
};
const title = "Queue limits";
const documentPath = "/doc/queue-limits-queueLimits";
const example = {
	title,
	question: {
		text: "When do we run the capacity rehearsal?",
		filter: "capacity rehearsal",
		kind: "outline.document",
		part: "body",
		title,
		answer: "The capacity rehearsal starts on Thursday morning.",
		link: origin + documentPath,
	},
	passage: "The default limit is ten.",
	place: "The default limit is ten.",
	explanation: "The limit protects the queue from a burst of requests.",
	comment: "Explain why the default limit is ten.",
	objection: "The next paragraph explains how the limit protects the queue.",
	correction: "The next paragraph explains the limit. I missed that.",
	discussion: "comments",
	context: "We measured this limit during the June trial.",
} as const;
const createdAt = new Date(Date.now() - 60_000).toISOString();
const document = {
	id: randomUUID(),
	collectionId: collection.id,
	title: example.title,
	urlId: "queueLimits",
	url: documentPath,
	createdAt,
	publishedAt: createdAt,
	updatedAt: createdAt,
	createdBy: author,
	updatedBy: author,
	collaboratorIds: [author.id],
	revision: 1,
	text: `Choose a limit for the queue.\n\n${example.question.answer}`,
};
let subscription: { id: string; name: string; url: string; events: readonly unknown[] } | undefined;
let signingKey = "";
const comments: Record<string, unknown>[] = [
	{
		id: randomUUID(),
		documentId: document.id,
		createdById: author.id,
		createdAt,
		updatedAt: createdAt,
		reactions: [],
		data: {
			type: "doc",
			content: [{ type: "paragraph", content: [{ type: "text", text: example.context }] }],
		},
	},
];
const edits: string[] = [];
const missing = new Set<string>();
const recorded = new Set<string>();
const key = `ol_api_${randomUUID()}`;
const grant = randomUUID();

function reply(path: string, authorization: string | undefined, raw: string): unknown {
	if (path === "/model/v1/chat/completions") {
		try {
			return courseModelProbe(raw);
		} catch (error) {
			missing.add(path);
			throw error;
		}
	}
	if (path === "/model/v1/models") {
		return { object: "list", data: [{ id: "stand-in", object: "model" }] };
	}
	if (path === "/oauth/token") {
		return { access_token: grant, token_type: "Bearer", scope: "read", expires_in: 3600 };
	}
	if (path === "/api/auth.info" && authorization === `Bearer ${grant}`) {
		return { data: { team, user: author } };
	}
	assert.ok(authorization === `Bearer ${key}`, "Use the connection's key for workspace reads");
	const input = asRecord(parseJson(raw || "{}"), "Outline request");
	return outline(path, input);
}

function outline(path: string, input: Record<string, unknown>) {
	function page(rows: unknown[], data: unknown = rows) {
		return {
			data,
			pagination: { offset: input.offset ?? 0, limit: input.limit ?? 100, total: rows.length },
		};
	}
	recorded.add(path);
	switch (path) {
		case "/api/auth.info": {
			return { data: { team, user: writer } };
		}
		case "/api/apiKeys.list": {
			return page([]);
		}
		case "/api/collections.info": {
			return { data: collection };
		}
		case "/api/collections.list": {
			return page([collection]);
		}
		case "/api/collections.documents": {
			return page([{ id: document.id, title: document.title, url: document.url, children: [] }]);
		}
		case "/api/collections.memberships":
		case "/api/documents.memberships": {
			return page([], { memberships: [], users: [] });
		}
		case "/api/collections.group_memberships":
		case "/api/documents.group_memberships": {
			return page([], { groupMemberships: [], groups: [] });
		}
		case "/api/documents.users": {
			return page(
				[author, writer].filter((user) => input.userId == null || user.id === input.userId),
			);
		}
		case "/api/documents.list": {
			return page(input.statusFilter == null ? [document] : []);
		}
		case "/api/documents.info": {
			return { data: document };
		}
		case "/api/documents.export": {
			return { data: document.text };
		}
		case "/api/revisions.list": {
			return page([]);
		}
		default: {
			return activity();
		}
	}

	function activity() {
		switch (path) {
			case "/api/webhookSubscriptions.list": {
				return page(subscription ? [subscription] : []);
			}
			case "/api/webhookSubscriptions.create": {
				subscription = {
					id: randomUUID(),
					url: asString(input.url, "webhook address"),
					name: asString(input.name, "subscription name"),
					events: asArray(input.events, "events"),
				};
				signingKey = asString(input.secret, "signing key");
				return { data: subscription };
			}
			case "/api/comments.list": {
				return page(comments);
			}
			case "/api/comments.info": {
				return { data: comments.find((row) => row.id === input.id) };
			}
			case "/api/comments.create": {
				assert.equal(input.documentId, document.id);
				assert.equal(input.anchorText, example.passage);
				const now = new Date().toISOString();
				const row = {
					...input,
					createdAt: now,
					updatedAt: now,
					createdById: writer.id,
					reactions: [],
				};
				comments.push(row);
				return { data: row, success: true };
			}
			case "/api/comments.update": {
				const row = comments.find(({ id }) => id === input.id);
				assert.ok(row?.createdById === writer.id);
				row.data = input.data;
				row.updatedAt = new Date().toISOString();
				edits.push(JSON.stringify(row.data));
				return { data: row, success: true };
			}
			default: {
				missing.add(path);
				return null;
			}
		}
	}
}

async function notify(event: string, model: Record<string, unknown>, copies = 1) {
	assert.ok(subscription && signingKey.length > 0);
	const url = new URL(subscription.url);
	assert.match(url.pathname, /^\/webhooks\/outline\//u);
	const body = JSON.stringify({
		id: randomUUID(),
		webhookSubscriptionId: subscription.id,
		event,
		createdAt: new Date().toISOString(),
		actorId: author.id,
		teamId: team.id,
		payload: { id: model.id, model },
	});
	for (let index = 0; index < copies; index += 1) {
		const time = Date.now();
		const signature = createHmac("sha256", signingKey)
			.update(`${String(time)}.${body}`)
			.digest("hex");
		const response = await fetch(new URL(url.pathname, SERVER_URL), {
			method: "POST",
			headers: {
				"content-type": "application/json",
				"outline-signature": `t=${String(time)},s=${signature}`,
			},
			body,
		});
		assert.ok(response.ok, `Webhook status ${String(response.status)}`);
	}
}

async function linkAuthor(owner: Person) {
	const redirect = owner.redirects();
	const start = await redirect(
		new URL("/api/auth/login?provider=outline&mode=link&returnTo=%2Fsettings", SERVER_URL),
	);
	assert.equal(start.pathname, "/api/oauth2/authorization/outline");
	const login = await redirect(start);
	assert.equal(login.origin, origin);
	const result = new URL("/api/login/oauth2/code/outline", SERVER_URL);
	result.searchParams.set("code", "one-time-authorization");
	result.searchParams.set("state", asString(login.searchParams.get("state"), "OAuth state"));
	const settings = await redirect(result);
	assert.equal(settings.pathname, "/settings");
	const identities = asArray(await owner.json("GET", "/user/identities"), "identities");
	assert.ok(
		identities.some((value) => {
			const identity = asRecord(value, "identity");
			return identity.providerType === "OUTLINE" && identity.subject === author.id;
		}),
	);
}

async function course() {
	const owner = await Person.signIn("owner", { instanceAdmin: true });
	await owner.change("/admin/settings/silent-mode", { engaged: false });
	await linkAuthor(owner);
	const slug = "outline-course";
	const place = `/workspaces/${slug}`;
	await owner.json("POST", "/workspaces", { workspaceSlug: slug, displayName: "Outline Course" });
	const result = asRecord(
		await owner.json("POST", `${place}/connections`, {
			kind: "OUTLINE",
			serverUrl: origin,
			apiKey: key,
		}),
		"connection result",
	);
	const connectionId = String(asRecord(result.connection, "connection").id);
	const endpoint = `${place}/connections/${connectionId}`;
	const available = asRecord(
		await owner.json("GET", `${endpoint}/collections/available`),
		"available",
	);
	const candidate = asRecord(
		asArray(available.collections, "available collections")[0],
		"selection candidate",
	);
	assert.equal(candidate.nativeId, collection.id);
	const selection = asRecord(
		await owner.json("POST", `${endpoint}/collections`, {
			collections: [{ nativeId: collection.id }],
		}),
		"selection",
	);
	const added = asRecord(asArray(selection.results, "results")[0], "included collection");
	assert.equal(added.nativeId, collection.id);
	if (added.collection == null) {
		const selected = asRecord(await owner.json("GET", `${endpoint}/collections`), "selection");
		const rows = asArray(selected.collections, "collections");
		assert.fail(
			`Outline refused a listed collection. Registered collections: ${String(
				rows.length,
			)}. ${asString(added.refusal, "refusal")}`,
		);
	}
	assert.equal(asRecord(added.collection, "collection").nativeId, collection.id);
	let lastStatus = "";
	await eventually(
		"the first collection sync",
		async () => {
			const selected = asRecord(await owner.json("GET", `${endpoint}/collections`), "selection");
			const current = asRecord(asArray(selected.collections, "collections")[0], "collection");
			const status = asRecord(await owner.json("GET", `${endpoint}/sync`), "sync");
			const job = asRecord(status.activeJob ?? status.lastJob ?? {}, "job");
			const state = [current.state, job.type, job.status, status.webhookRegistered].join(" ");
			if (lastStatus !== state) {
				console.info("Outline collection, sync and webhook", state);
				lastStatus = state;
			}
			assert.notEqual(current.state, "failed");
			return current.state === "reading" ? true : undefined;
		},
		{ seconds: 75, pause: 750 },
	);
	const docs = `${place}/work/outline/documents`;
	const item = await eventually(
		"the first document in Work",
		async () => {
			const list = asRecord(await owner.json("GET", docs), "documents");
			const [first] = asArray(list.content, "content");
			return first === undefined ? undefined : asString(asRecord(first, "document").id, "item ID");
		},
		{ seconds: 75 },
	);
	const open = asRecord(await owner.json("GET", `${docs}/${item}`), "Work page");
	assert.equal(asRecord(open.document, "document").text, document.text);
	await configureCourse(owner, place, port, {
		kind: "document",
		event: "new_version",
		sources: ["docs.document.core", "docs.document.comments"],
		criteria: "Explain why the document recommends this fallback value.",
	});
	await askCourseQuestion(owner, place, example.question);
	await owner.json("PUT", `${endpoint}/reviews`, { enabled: true });
	assert.deepEqual(await owner.json("GET", `${endpoint}/reviews`), { enabled: true });
	await eventually("the Outline subscription", async () => (signingKey ? true : undefined));
	document.revision += 1;
	document.text = `${example.passage}\n\n${example.explanation}`;
	document.updatedAt = new Date().toISOString();
	await notify("documents.update", document, 2);
	// Outline can also send the same update under a fresh delivery ID.
	await notify("documents.update", document);
	const reviewId = await firstReview(owner, place, connectionId, document.title);
	const first = await eventually("a comment on the passage", async () => comments[1], {
		seconds: 45,
	});
	assert.ok(JSON.stringify(first.data).includes(example.comment));
	const now = new Date().toISOString();
	const objection = {
		id: randomUUID(),
		documentId: document.id,
		parentCommentId: first.id,
		createdById: author.id,
		createdAt: now,
		updatedAt: now,
		reactions: [],
		data: {
			type: "doc",
			content: [{ type: "paragraph", content: [{ type: "text", text: example.objection }] }],
		},
	};
	comments.push(objection);
	await notify("comments.create", objection, 2);
	const changed = await eventually("the correction", async () => edits[0], { seconds: 75 });
	assert.ok(changed.includes(example.correction));
	await checkPrivateReviews(owner, place, reviewId);
	assert.equal(comments.length, 3);
	const reconciliation = asRecord(
		await owner.json("POST", `${endpoint}/sync/jobs`, { type: "RECONCILIATION" }),
		"reconciliation",
	);
	await eventually(
		"the same document on the next sync",
		async () => {
			const status = asRecord(await owner.json("GET", `${endpoint}/sync`), "sync");
			const job = asRecord(status.lastJob ?? {}, "last sync");
			if (job.id !== reconciliation.id) {
				return;
			}
			assert.notEqual(job.status, "FAILED");
			return job.status === "SUCCEEDED" ? true : undefined;
		},
		{ seconds: 60 },
	);
	const waiting = async (event: string) =>
		eventually(
			`the ${event} occasion`,
			async () => {
				const latest = asRecord(
					await owner.json(
						"GET",
						`${place}/practices/reviews/connections/${connectionId}/last-change`,
					),
					"latest Review",
				);
				if (latest.change == null) {
					return;
				}
				const change = asRecord(latest.change, "occasion");
				return change.event === event && change.reason === "WAITING" ? true : undefined;
			},
			{ seconds: 30 },
		);
	document.revision += 1;
	document.publishedAt = new Date().toISOString();
	document.updatedAt = document.publishedAt;
	await notify("documents.publish", document);
	await waiting("published");
	document.revision += 1;
	document.updatedAt = new Date().toISOString();
	document.text += "\n\nKeep this value until the next trial.";
	await notify("documents.update", document);
	await waiting("new_version");
	const archivedAt = new Date().toISOString();
	await notify("documents.archive", { ...document, updatedAt: archivedAt, archivedAt });
	await eventually(
		"archive to withdraw the document",
		async () => {
			const list = asRecord(await owner.json("GET", docs), "documents");
			return asArray(list.content, "content").length === 0 ? true : undefined;
		},
		{ seconds: 30 },
	);
	assert.equal(edits.length, 1);
}

const server = createServer((request, response) => {
	void (async () => {
		try {
			const path = new URL(request.url ?? "/", "http://localhost").pathname;
			const result = reply(path, request.headers.authorization, await text(request));
			response
				.writeHead(result === null ? 404 : 200, {
					"content-type": "application/json",
					connection: "close",
				})
				.end(JSON.stringify(result ?? {}));
		} catch {
			console.error("Unexpected request to the Outline recording");
			response.writeHead(500).end();
		}
	})();
});
server.listen(port, "127.0.0.1");
await once(server, "listening");
try {
	await using runtime = await startCourseRuntime(example);
	await course();
	runtime.verify();
	assert.deepEqual([...missing], []);
} finally {
	console.info("Outline methods called", [...recorded]);
	if (missing.size > 0) {
		console.error("Missing Outline recordings", [...missing]);
	}
	server.closeAllConnections();
	server.close();
}
