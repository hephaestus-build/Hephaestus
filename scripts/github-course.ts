/** Run by GitHubCourseIntegrationTest against a fresh server and database. */
import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
import { once } from "node:events";
import { createServer } from "node:http";
import { text } from "node:stream/consumers";
import { startGitHubRuntime } from "../runtime/test/github-course.ts";
import { provisionLlmModel } from "./lib/e2e-llm.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { Person, SERVER_URL, eventually } from "./promises/server.ts";

const port = Number(process.env.GITHUB_RECORDING_PORT);
const account = {
	id: 1234,
	node_id: "O_course",
	login: "course",
	type: "Organization",
	avatar_url: "https://avatars.githubusercontent.com/u/1234",
};
const author = {
	id: 42,
	node_id: "U_writer",
	login: "writer",
	name: "Writer",
	type: "User",
	avatar_url: "https://avatars.githubusercontent.com/u/42",
	html_url: "https://github.com/writer",
};
const bot = { ...author, id: 5, node_id: "B_course", login: "course[bot]", type: "Bot" };
const installation = {
	id: 123,
	app_id: 1,
	app_slug: "course",
	target_id: account.id,
	target_type: account.type,
	account,
	permissions: {
		metadata: "read",
		contents: "read",
		pull_requests: "write",
		issues: "write",
		members: "read",
	},
	events: ["pull_request", "pull_request_review_comment"],
	repository_selection: "selected",
	html_url: "https://github.com/organizations/course/settings/installations/123",
};
const repository = {
	id: 456,
	node_id: "R_repo",
	name: "repo",
	full_name: "course/repo",
	owner: account,
	private: false,
	archived: false,
	default_branch: "main",
	html_url: "https://github.com/course/repo",
	url: "https://api.github.com/repos/course/repo",
};
const now = new Date().toISOString();
const pull = {
	id: 792,
	node_id: "PR_limits",
	number: 12,
	title: "Limit queue size",
	body: "The default limit is ten to protect the queue.",
	user: author,
	state: "open",
	draft: false,
	merged: false,
	changed_files: 1,
	additions: 1,
	deletions: 0,
	created_at: now,
	updated_at: now,
	head: { ref: "limit", sha: "a".repeat(40), repo: repository },
	base: { ref: "main", sha: "b".repeat(40), repo: repository },
	html_url: `${repository.html_url}/pull/12`,
	url: `${repository.url}/pulls/12`,
};
const file = {
	filename: "limits.ts",
	status: "added",
	additions: 1,
	deletions: 0,
	changes: 1,
	patch: "@@ -0,0 +1 @@\n+const limit = input || 10;",
};
const comments: Record<string, unknown>[] = [];
const edits: string[] = [];
const unknown = new Set<string>();

function graph(raw: string): unknown {
	const { query } = asRecord(parseJson(raw), "GitHub GraphQL request");
	const operation =
		/\bquery\s+(?<name>\w+)/u.exec(asString(query, "query"))?.groups?.name ?? "unnamed";
	const empty = { nodes: [], totalCount: 0, pageInfo: { hasNextPage: false, endCursor: null } };
	const project = {
		id: repository.node_id,
		databaseId: repository.id,
		name: repository.name,
		nameWithOwner: repository.full_name,
		url: repository.html_url,
		visibility: "PUBLIC",
		isArchived: false,
		isDisabled: false,
		isFork: false,
		isPrivate: false,
		createdAt: now,
		updatedAt: now,
		defaultBranchRef: { name: "main" },
		owner: {
			__typename: "Organization",
			id: account.node_id,
			databaseId: account.id,
			login: account.login,
			avatarUrl: account.avatar_url,
		},
	};
	const rateLimit = {
		cost: 1,
		limit: 5000,
		remaining: 4900,
		resetAt: new Date(Date.now() + 3_600_000).toISOString(),
	};
	switch (operation) {
		case "GetRepository":
		case "GetRepositoryIssueCount":
		case "GetRepositoryIssues":
		case "GetRepositoryPullRequestLatestUpdate":
		case "GetRepositoryPullRequests": {
			return {
				data: {
					rateLimit,
					repository: {
						...project,
						issues: empty,
						pullRequests: empty,
						labels: empty,
						milestones: empty,
					},
				},
			};
		}
		case "GetPullRequestByNumber": {
			const node = {
				__typename: "PullRequest",
				id: pull.node_id,
				fullDatabaseId: String(pull.id),
				number: pull.number,
				title: pull.title,
				body: pull.body,
				state: "OPEN",
				url: pull.html_url,
				createdAt: now,
				updatedAt: now,
				closedAt: null,
				mergedAt: null,
				isDraft: false,
				locked: false,
				additions: 1,
				deletions: 0,
				changedFiles: 1,
				reviewDecision: null,
				mergeStateStatus: "CLEAN",
				mergeable: "MERGEABLE",
				maintainerCanModify: true,
				commits: {
					totalCount: 1,
					nodes: [{ commit: { oid: pull.head.sha, statusCheckRollup: null } }],
				},
				repository: project,
				closingIssuesReferences: empty,
				mergeCommit: null,
				headRefName: pull.head.ref,
				headRefOid: pull.head.sha,
				baseRefName: pull.base.ref,
				baseRefOid: pull.base.sha,
				author: {
					__typename: "User",
					id: author.node_id,
					databaseId: author.id,
					login: author.login,
					name: author.name,
					avatarUrl: author.avatar_url,
					url: author.html_url,
				},
				mergedBy: null,
				timelineItems: empty,
				assignees: empty,
				reviewRequests: empty,
				labels: empty,
				milestone: null,
			};
			return { data: { rateLimit, repository: { pullRequest: node } } };
		}
		default: {
			unknown.add(`GraphQL ${operation}`);
			return { errors: [{ message: "No recorded response for this GitHub operation." }] };
		}
	}
}

function reply(route: string, raw: string): unknown {
	switch (route) {
		case "POST /login/oauth/access_token": {
			return { access_token: "course-user", token_type: "bearer", scope: "read:user,user:email" };
		}
		case "POST /graphql": {
			return graph(raw);
		}
		case "GET /user":
		case "GET /users/writer": {
			return author;
		}
		case "GET /user/emails": {
			return [{ email: "writer@example.org", verified: true, primary: true }];
		}
		case "GET /app/installations": {
			return [];
		}
		case "GET /app": {
			return { id: 1, slug: "course", name: "Course", owner: account };
		}
		case "GET /users/course[bot]": {
			return bot;
		}
		case "GET /app/installations/123":
		case "GET /orgs/course/installation": {
			return installation;
		}
		case "GET /organizations/1234":
		case "GET /orgs/course":
		case "GET /users/course": {
			return account;
		}
		case "POST /app/installations/123/access_tokens": {
			return {
				token: "ghs_course",
				expires_at: new Date(Date.now() + 3_600_000).toISOString(),
				permissions: installation.permissions,
				repository_selection: "selected",
			};
		}
		case "GET /installation/repositories": {
			return { total_count: 1, repositories: [repository] };
		}
		default: {
			return workReply(route, raw);
		}
	}
}
function workReply(route: string, raw: string): unknown {
	switch (route) {
		case "GET /repos/course/repo": {
			return repository;
		}
		case "GET /repos/course/repo/pulls/12": {
			return pull;
		}
		case "GET /repos/course/repo/pulls/12/files": {
			return [file];
		}
		case "GET /repos/course/repo/pulls/12/comments": {
			return comments;
		}
		case "GET /repos/course/repo/issues/12/comments": {
			return [];
		}
		case "GET /repos/course/repo/pulls/comments/900": {
			return comments[0];
		}
		case "POST /repos/course/repo/pulls/12/comments": {
			const id = 900 + comments.length;
			const comment = {
				...asRecord(parseJson(raw), "line comment"),
				id,
				node_id: `PRRC_${id}`,
				user: bot,
				created_at: now,
				updated_at: now,
				html_url: `${pull.html_url}#discussion_r${id}`,
				pull_request_url: pull.url,
			};
			comments.push(comment);
			return comment;
		}
		case "PATCH /repos/course/repo/pulls/comments/900": {
			const body = asString(asRecord(parseJson(raw), "edit").body, "body");
			edits.push(body);
			return Object.assign(asRecord(comments[0], "original"), {
				body,
				updated_at: new Date().toISOString(),
			});
		}
		case "GET /repos/course/repo/pulls/comments/901/reactions": {
			return [];
		}
		case "POST /repos/course/repo/pulls/comments/901/reactions": {
			return { id: 999, content: "eyes", user: bot };
		}
		case "DELETE /repos/course/repo/pulls/comments/901/reactions/999": {
			return null;
		}
		case "GET /model/v1/models": {
			return { object: "list", data: [{ id: "stand-in", object: "model" }] };
		}
		default: {
			unknown.add(route);
			return undefined;
		}
	}
}

async function webhook(name: string, fields: Record<string, unknown>) {
	const body = JSON.stringify({
		installation,
		repository,
		organization: account,
		sender: author,
		...fields,
	});
	const signature = createHmac(
		"sha256",
		asString(process.env.GITHUB_RECORDING_SECRET, "webhook secret"),
	)
		.update(body)
		.digest("hex");
	const response = await fetch(`${SERVER_URL}/webhooks/github`, {
		method: "POST",
		headers: {
			"content-type": "application/json",
			"x-github-delivery": randomUUID(),
			"x-github-event": name,
			"x-hub-signature-256": `sha256=${signature}`,
		},
		body,
	});
	assert.ok(response.ok, `${name} answered ${response.status} ${await response.text()}`);
}

async function linkAuthor(owner: Person) {
	const redirect = owner.redirects();
	const start = await redirect(
		new URL("/api/auth/login?provider=github&mode=link&returnTo=%2Fsettings", SERVER_URL),
	);
	assert.equal(start.pathname, "/api/oauth2/authorization/github");
	const grant = await redirect(start);
	assert.equal(grant.origin, "https://github.com");
	const result = new URL("/api/login/oauth2/code/github", SERVER_URL);
	result.searchParams.set("code", "one-time-authorization");
	result.searchParams.set("state", asString(grant.searchParams.get("state"), "OAuth state"));
	const destination = await redirect(result);
	assert.equal(destination.pathname, "/settings");
	const identities = asArray(await owner.json("GET", "/user/identities"), "identities");
	assert.ok(
		identities.some((value) => {
			const identity = asRecord(value, "identity");
			return identity.providerType === "GITHUB" && identity.subject === String(author.id);
		}),
		"The workspace owner is the GitHub author",
	);
}
const practice = "explain-the-fallback";
async function configure(owner: Person, place: string) {
	const model = await provisionLlmModel(
		async (method, path, body) => owner.json(method, path, body),
		"/admin/llm",
		{
			connection: { slug: "course", displayName: "Recorded model" },
			modelDisplayName: "Course",
			pricing: { pricingMode: "NO_CHARGE", note: "Recorded answers" },
		},
		{
			baseUrl: `http://127.0.0.1:${port}/model/v1`,
			key: "recorded-model-key",
			model: "stand-in",
			protocol: "openai-completions",
			authMode: "BEARER",
		},
	);
	await owner.json("PATCH", `/admin/llm/models/${model}`, {
		operatedBy: "PROVIDER",
		contextWindow: 128_000,
		maxOutputTokens: 8192,
	});
	for (const purpose of ["CONVERSATION", "PRACTICE_REVIEW"]) {
		await owner.json("PUT", `${place}/model-assignments/${purpose}?dataHandlingTier=CLOUD`, {
			instanceModelId: model,
			enabled: true,
		});
	}
	await owner.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	await owner.json("POST", `${place}/practices`, {
		slug: practice,
		kind: "change",
		groupSlug: null,
		position: null,
		definition: {
			name: "Explain the fallback",
			reviewOn: { events: ["opened"], state: {} },
			appliesWhen: null,
			about: "AUTHOR",
			reads: {
				sources: [
					"scm.pull-request.core",
					"scm.pull-request.diff",
					"scm.pull-request.comments",
				].map((source) => ({
					source,
					need: "REQUIRED",
				})),
			},
			reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
			criteria: "Explain why the code uses this fallback value.",
			script: null,
			lineNotes: true,
			guidance: {
				whyItMatters: null,
				whatGoodLooksLike: null,
				goingWell: null,
				visual: null,
				guide: null,
			},
		},
	});
	await owner.change(`${place}/practice-settings`, { workCopyEnabled: true });
	await owner.json("PATCH", `${place}/practices/${practice}/feedback-mode`, {
		feedbackMode: "AUTOMATIC",
	});
}

async function review(owner: Person, place: string, connectionId: string) {
	await webhook("pull_request", { action: "opened", number: pull.number, pull_request: pull });
	const reviewId = await eventually(
		"the first Review",
		async () => {
			const last = asRecord(
				await owner.json(
					"GET",
					`${place}/practices/reviews/connections/${connectionId}/last-change`,
				),
				"last change",
			);
			if (last.change == null) {
				return;
			}
			const change = asRecord(last.change, "change");
			assert.equal(change.title, pull.title);
			assert.ok(
				change.reason == null && change.status !== "FAILED" && change.status !== "CANCELLED",
				JSON.stringify(change),
			);
			return change.status === "COMPLETE" ? asString(change.reviewId, "review ID") : undefined;
		},
		{ seconds: 75, pause: 750 },
	);
	const first = await eventually("a comment about the fallback", async () => comments[0], {
		seconds: 45,
	});
	assert.match(asString(first.body, "comment"), /Explain why the default limit is ten\./u);
	assert.equal(first.path, file.filename);
	assert.equal(first.line, 1);
	assert.equal(first.commit_id, pull.head.sha);
	const objection = {
		...first,
		id: 901,
		node_id: "PRRC_901",
		html_url: `${pull.html_url}#discussion_r901`,
		body: "The pull request description already explains the limit of ten.",
		user: author,
		in_reply_to_id: first.id,
		created_at: new Date().toISOString(),
	};
	comments.push(objection);
	for (let i = 0; i < 2; i += 1) {
		await webhook("pull_request_review_comment", {
			action: "created",
			pull_request: pull,
			comment: objection,
		});
	}
	const edit = await eventually("a correction on the same line", async () => edits[0], {
		seconds: 75,
	});
	assert.match(edit, /The description explains the default limit of ten\. I missed that\./u);
	const page = `${place}/practice-profile/reviews`;
	const list = asRecord(await owner.json("GET", page), "private Reviews");
	const own = asArray(list.content, "Reviews").map((value) => asRecord(value, "Review"));
	const ids = own.map((item) => asString(asRecord(item.review, "review").id, "Review ID"));
	assert.ok(ids.includes(reviewId));
	assert.equal(new Set(ids).size, 2, "One original Review and one recheck");
	for (const id of ids) {
		const detail = asRecord(await owner.json("GET", `${page}/${id}`), "private Review");
		const check = asRecord(
			asArray(detail.checks, "checks").find(
				(value) => asRecord(value, "check").practiceSlug === practice,
			),
			"fallback check",
		);
		assert.equal(check.outcome, id === reviewId ? "NOT_MET" : "MET");
	}
	assert.equal(comments.length, 2, "One comment and one objection");
	assert.equal(edits.length, 1, "One correction despite the repeated delivery");
}

async function course() {
	const owner = await Person.signIn("owner", { instanceAdmin: true });
	await owner.change("/admin/settings/silent-mode", { engaged: false });
	await linkAuthor(owner);
	await webhook("installation", { action: "created", repositories: [repository] });
	await eventually("GitHub installation", async () =>
		asArray(await owner.json("GET", "/admin/github-installations"), "installations").find(
			(value) => asRecord(value, "installation").installationId === installation.id,
		),
	);
	const adopted = asRecord(
		await owner.json("POST", "/admin/github-installations/123/adopt"),
		"adoption",
	);
	const slug = asString(adopted.workspaceSlug, "workspace");
	const place = `/workspaces/${slug}`;
	const connection = asRecord(
		asArray(await owner.json("GET", `${place}/connections`), "connections")[0],
		"connection",
	);
	const endpoint = `${place}/connections/${String(connection.id)}`;
	const selection = asRecord(await owner.json("GET", `${endpoint}/repositories`), "selection");
	assert.equal(selection.chosenInGitHub, true);
	assert.deepEqual(
		asArray(selection.repositories, "repositories").map((r) => asRecord(r, "repository").name),
		[repository.full_name],
	);
	await configure(owner, place);
	await owner.json("PUT", `${endpoint}/reviews`, { enabled: true });
	assert.deepEqual(await owner.json("GET", `${endpoint}/reviews`), { enabled: true });
	await review(owner, place, String(connection.id));
}

const server = createServer((request, response) => {
	void (async () => {
		try {
			const path = decodeURIComponent(new URL(request.url ?? "/", "http://localhost").pathname);
			const answer = reply(`${request.method ?? "GET"} ${path}`, await text(request));
			let status = request.method === "POST" && path.startsWith("/repos/") ? 201 : 200;
			if (answer === undefined) {
				status = 404;
			}
			if (answer === null) {
				status = 204;
			}
			response.writeHead(status, { "content-type": "application/json" });
			response.end(JSON.stringify(answer ?? {}));
		} catch (error) {
			console.error(error);
			response.writeHead(500).end();
		}
	})();
});
server.listen(port, "127.0.0.1");
await once(server, "listening");
try {
	await using runtime = await startGitHubRuntime();
	await course();
	runtime.verify();
	assert.deepEqual([...unknown], []);
} finally {
	if (unknown.size > 0) {
		console.error("Missing GitHub recordings", [...unknown]);
	}
	server.closeAllConnections();
	server.close();
}
