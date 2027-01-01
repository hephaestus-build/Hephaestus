import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { createServer } from "node:http";
import { text } from "node:stream/consumers";
import { startCourseRuntime } from "../runtime/test/course-runtime.ts";
import { png } from "../runtime/test/png.ts";
import {
	askCourseQuestion,
	checkPrivateReviews,
	configureCourse,
	courseModelProbe,
	firstReview,
} from "./lib/application-course.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { Person, SERVER_URL, eventually } from "./promises/server.ts";

const port = Number(process.env.FIGMA_RECORDING_PORT);
const author = { id: "14", handle: "Sam", email: "sam@example.test" };
const writer = { id: "16", handle: "Design review" };
const folder = "12345";
const file = "abc123";
const title = "Order limits";
const passage = "Limit is ten";
const example = {
	title,
	passage,
	question: {
		text: `What limit does the design in folder ${folder} show?`,
		filter: folder,
		kind: "figma.file",
		part: "pages",
		title,
		answer: passage,
		link: `https://www.figma.com/design/${file}/Design?version-id=41`,
	},
	place: "6:7",
	explanation: "Ten keeps the queue moving",
	objection: "The next frame explains why we chose ten.",
	comment: "Explain why the order limit defaults to ten.",
	correction: "I missed the explanation about the queue in the next frame.",
	discussion: "comments",
	frameImage: png.data,
} as const;
const restricted = "onlyMe";
const hooks = new Map<string, Record<string, unknown>>();
const comments: Record<string, unknown>[] = [];
const acknowledgements: string[] = [];
let version = "41";
let touched = new Date(Date.now() - 60_000).toISOString();
let failed = false;

function recorded(method: string, url: URL, auth: string | undefined, raw: string) {
	const path = url.pathname;
	if (method === "POST" && path === "/model/v1/chat/completions") {
		return courseModelProbe(raw);
	}
	if (path === "/model/v1/models") {
		return { object: "list", data: [{ id: "stand-in", object: "model" }] };
	}
	if (path === "/v1/oauth/token") {
		const code = new URLSearchParams(raw).get("code");
		assert.ok(code === "link" || code === "connect" || code === "member");
		return {
			access_token: code,
			token_type: "Bearer",
			refresh_token: `recorded-${code}`,
			expires_in: 90 * 86_400,
		};
	}
	if (path === "/v1/oauth/refresh") {
		assert.equal(method, "POST");
		assert.equal(new URLSearchParams(raw).get("refresh_token"), "recorded-connect");
		return { access_token: "connect", token_type: "bearer", expires_in: 90 * 86_400 };
	}
	if (path === "/v1/me") {
		if (auth === "Bearer connect") {
			return writer;
		}
		assert.ok(auth === "Bearer member" || auth === "Bearer link");
		return author;
	}
	if (path === "/frame.png") {
		assert.equal(auth, undefined);
		return Buffer.from(png.data, "base64");
	}
	if (path === `/v1/files/${restricted}/meta`) {
		assert.ok(auth === "Bearer connect" || auth === "Bearer member");
		return {
			file: {
				name: "Personal draft",
				editorType: "figjam",
				version: "10",
				last_touched_at: touched,
			},
		};
	}
	assert.equal(auth, "Bearer connect");
	if (path === `/v2/folders/${folder}/files`) {
		assert.equal(method, "GET");
		return { name: "Payments", files: [{ key: file, name: example.title }] };
	}
	if (path === "/v2/webhooks") {
		if (method === "POST") {
			const input = asRecord(parseJson(raw), "webhook");
			const id = String(hooks.size + 1);
			const hook = { ...input, id, status: "ACTIVE" };
			hooks.set(id, hook);
			return hook;
		}
		return {
			webhooks: [...hooks.values()].filter(
				(h) => h.context_id === url.searchParams.get("context_id"),
			),
		};
	}
	if (path.startsWith("/v2/webhooks/")) {
		return hooks.get(path.split("/").at(-1) ?? "");
	}
	return recordedFile(method, url, raw);
}

function recordedFile(method: string, url: URL, raw: string) {
	const path = url.pathname;
	const key = `/v1/files/${file}`;
	if (path === `${key}/meta`) {
		return {
			file: { name: example.title, editorType: "figma", version, last_touched_at: touched },
		};
	}
	if (path === `${key}/versions`) {
		return {
			versions: [
				{ id: version, user: author, created_at: touched, label: "Checkout", description: null },
			],
		};
	}
	if (path === `${key}/comments/101/reactions`) {
		const question = comments.find((comment) => comment.id === "101");
		assert.ok(question);
		const emoji = ":eyes:";
		if (method === "POST") {
			assert.deepEqual(parseJson(raw), { emoji });
			assert.deepEqual(question.reactions, []);
			question.reactions = [{ user: writer, emoji, created_at: new Date().toISOString() }];
		} else {
			assert.equal(method, "DELETE");
			assert.equal(url.searchParams.get("emoji"), emoji);
			assert.equal(asArray(question.reactions, "reactions").length, 1);
			question.reactions = [];
		}
		acknowledgements.push(method);
		return {};
	}
	if (path === `${key}/comments`) {
		if (method === "GET") {
			return { comments };
		}
		assert.equal(method, "POST");
		const input = asRecord(parseJson(raw), "comment");
		const entry = {
			id: String(100 + comments.length),
			file_key: file,
			user: writer,
			created_at: new Date().toISOString(),
			message: input.message,
			parent_id: input.comment_id,
			client_meta: input.client_meta,
			resolved_at: null,
			reactions: [],
		};
		comments.push(entry);
		return entry;
	}
	const frame = { id: example.place, type: "FRAME", name: example.passage };
	if (path === key) {
		const next = { id: "6:8", type: "FRAME", name: example.explanation };
		return {
			name: example.title,
			version,
			document: {
				id: "0:0",
				type: "DOCUMENT",
				name: example.title,
				children: [{ id: "1:2", name: "Checkout", type: "CANVAS", children: [frame, next] }],
			},
		};
	}
	if (path === `${key}/nodes` || path === `/v1/images/${file}`) {
		assert.equal(url.searchParams.get("version"), version);
		assert.equal(url.searchParams.get("ids"), example.place);
		if (path === `${key}/nodes`) {
			return {
				version,
				nodes: { [example.place]: { document: { ...frame, children: [] }, components: {} } },
			};
		}
		return { images: { [example.place]: "https://images.figma.com/frame.png" } };
	}
	throw new Error("Missing recording");
}

async function notify(event: string, comment?: string) {
	const hook = await eventually(`the ${event} subscription`, async () =>
		[...hooks.values()].find((h) => h.context_id === folder && h.event_type === event),
	);
	const path = new URL(asString(hook.endpoint, "receiver")).pathname;
	assert.match(path, /^\/webhooks\/figma\//u);
	const body = JSON.stringify({
		event_type: event,
		webhook_id: hook.id,
		passcode: hook.passcode,
		file_key: file,
		file_name: example.title,
		timestamp: touched,
		comment_id: comment,
	});
	for (let i = 0; i < 2; i += 1) {
		const result = await fetch(new URL(path, SERVER_URL), {
			method: "POST",
			headers: { "content-type": "application/json" },
			body,
		});
		assert.ok(result.ok, `Webhook status ${String(result.status)}`);
	}
}

async function course() {
	const owner = await Person.signIn("owner", { instanceAdmin: true });
	await owner.change("/admin/settings/silent-mode", { engaged: false });
	const link = owner.redirects();
	const start = await link(
		new URL("/api/auth/login?provider=figma&mode=link&returnTo=%2Fsettings", SERVER_URL),
	);
	assert.equal(start.pathname, "/api/oauth2/authorization/figma");
	const login = await link(start);
	assert.equal(login.origin, "https://www.figma.com");
	const result = new URL("/api/login/oauth2/code/figma", SERVER_URL);
	result.searchParams.set("code", "link");
	result.searchParams.set("state", asString(login.searchParams.get("state"), "link state"));
	const settings = await link(result);
	assert.equal(settings.pathname, "/settings");
	const identities = asArray(await owner.json("GET", "/user/identities"), "identities");
	assert.ok(
		identities.some((v) => {
			const id = asRecord(v, "identity");
			return id.providerType === "FIGMA" && id.subject === author.id;
		}),
	);
	const place = "/workspaces/figma-course";
	await owner.json("POST", "/workspaces", {
		workspaceSlug: "figma-course",
		displayName: "Figma Course",
	});
	const app = asRecord(
		await owner.json("POST", `${place}/integration-apps`, {
			kind: "FIGMA",
			serverUrl: "https://www.figma.com",
			clientId: "figma-course",
			clientSecret: randomUUID(),
			optionalScopes: ["folders:read"],
		}),
		"Figma app",
	);
	assert.equal(app.enabled, true);
	assert.ok(!Object.hasOwn(app, "clientSecret"));
	const { url, redirect } = await owner.connect(place, "FIGMA");
	assert.equal(url.origin, "https://www.figma.com");
	assert.equal(url.searchParams.get("client_id"), "figma-course");
	const callback = new URL("/api/oauth/callback/figma", SERVER_URL);
	callback.searchParams.set("state", asString(url.searchParams.get("state"), "connect state"));
	callback.searchParams.set("code", "connect");
	const landing = await redirect(callback);
	assert.ok(landing.searchParams.has("connectionId"), `Figma setup failed: ${landing.pathname}`);
	const connectionId = asString(landing.searchParams.get("connectionId"), "connection ID");
	const endpoint = `${place}/connections/${connectionId}`;
	const setup = `${endpoint}/figma`;
	const designs = `${place}/work/figma/files`;
	const list = async () =>
		asArray(asRecord(await owner.json("GET", designs), "designs").content, "content").map((v) =>
			asRecord(v, "file"),
		);
	await owner.json("GET", `${setup}/check?scope=file:${file}`);
	const beforeSelection = await list();
	assert.equal(beforeSelection.length, 0);
	await owner.json("POST", `${setup}/selections`, {
		scope: `folder:${folder}`,
		workspaceVisible: true,
	});
	const selected = await list();
	const design = asRecord(selected[0], "selected file");
	assert.equal(asRecord(design.reference, "reference").title, example.title);
	await configureCourse(owner, place, port, {
		kind: "design",
		event: "new_version",
		sources: ["design.file.pages"],
		criteria:
			"Does the frame explain why the order limit defaults to ten? Check the rendered frame.",
	});
	await askCourseQuestion(owner, place, example.question);
	await owner.json("PUT", `${endpoint}/reviews`, { enabled: true });
	assert.deepEqual(await owner.json("GET", `${endpoint}/reviews`), { enabled: true });
	version = "42";
	touched = new Date().toISOString();
	await notify("FILE_UPDATE");
	const reviewId = await firstReview(owner, place, connectionId, example.title);
	const root = await eventually("feedback at the frame", async () => comments[0], { seconds: 60 });
	assert.equal(asRecord(root.client_meta, "pin").node_id, example.place);
	assert.ok(asString(root.message, "feedback").includes(example.comment));
	touched = new Date().toISOString();
	comments.push({
		id: "101",
		file_key: file,
		user: author,
		created_at: touched,
		message: example.objection,
		parent_id: root.id,
		reactions: [],
	});
	await notify("FILE_COMMENT", "101");
	const corrected = await eventually("the correction", async () => comments[2], { seconds: 75 });
	assert.equal(corrected.parent_id, root.id);
	assert.ok(asString(corrected.message, "correction").includes(example.correction));
	await checkPrivateReviews(owner, place, reviewId);
	// If the answer was ready first, the server withdraws both actions before writing.
	if (acknowledgements.length > 0) {
		await eventually("withdraw the reaction", async () =>
			acknowledgements.includes("DELETE") ? true : undefined,
		);
		assert.deepEqual(acknowledgements, ["POST", "DELETE"]);
	}
	assert.equal(comments.length, 3);
	await owner.json("POST", `${setup}/selections`, {
		scope: `file:${restricted}`,
		workspaceVisible: false,
	});
	const beforeGrant = await list();
	assert.equal(beforeGrant.length, 1);
	const access = `${setup}/access`;
	const grant = asRecord(await owner.json("POST", access), "authorization");
	const state = new URL(asString(grant.url, "authorization URL")).searchParams.get("state");
	await owner.json("POST", `${access}/return`, { state, code: "member" });
	await owner.json("POST", `${access}/files`, { fileKey: restricted });
	const afterGrant = await list();
	assert.equal(afterGrant.length, 2);
	await owner.json("DELETE", access);
	const afterRevoke = await list();
	assert.equal(afterRevoke.length, 1);
	assert.equal(comments.length, 3);
}

const server = createServer((request, response) => {
	void (async () => {
		const url = new URL(request.url ?? "/", "http://localhost");
		try {
			const output = recorded(
				request.method ?? "GET",
				url,
				request.headers.authorization,
				await text(request),
			);
			if (Buffer.isBuffer(output)) {
				response.writeHead(200, { "content-type": "image/png" }).end(output);
			} else {
				response
					.writeHead(output === undefined ? 404 : 200, { "content-type": "application/json" })
					.end(JSON.stringify(output ?? {}));
			}
		} catch {
			failed = true;
			console.error("Unexpected Figma request", request.method, url.pathname);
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
	assert.equal(failed, false);
} finally {
	server.closeAllConnections();
	server.close();
}
