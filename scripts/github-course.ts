/** Run by GitHubCourseIntegrationTest against a fresh server and database. */
import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
import { once } from "node:events";
import { createServer } from "node:http";
import { text } from "node:stream/consumers";
import { CourseModel } from "../runtime/test/course-model.ts";
import { startCourseRuntime } from "../runtime/test/course-runtime.ts";
import {
	askCourseQuestion,
	courseModelProbe,
	configureCourse,
	firstReview,
	checkPrivateReviews,
	takePart,
} from "./lib/application-course.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { reviewTheComments } from "./lib/review-comments-course.ts";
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
const reviewer = {
	...author,
	id: 43,
	node_id: "U_reviewer",
	login: "reviewer",
	name: "Reviewer",
	avatar_url: "https://avatars.githubusercontent.com/u/43",
	html_url: "https://github.com/reviewer",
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
		checks: "read",
		statuses: "read",
		pull_requests: "write",
		issues: "write",
		members: "read",
	},
	events: ["pull_request", "pull_request_review_comment", "status"],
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
	locked: false,
	merged: false,
	changed_files: 1,
	additions: 1,
	deletions: 0,
	created_at: now,
	updated_at: now,
	head: {
		ref: "limit",
		sha: asString(process.env.COURSE_GIT_HEAD, "recorded head"),
		repo: repository,
	},
	base: {
		ref: "main",
		sha: asString(process.env.COURSE_GIT_BASE, "recorded base"),
		repo: repository,
	},
	html_url: `${repository.html_url}/pull/12`,
	url: `${repository.url}/pulls/12`,
};
const preference = {
	said: "Please keep your feedback to one sentence. Long comments make me nervous in front of my team.",
	reason: "make me nervous",
	words: "Give me one sentence and no example",
};
const courseModel = new CourseModel({
	preference,
	title: "limits.ts",
	passage: "const limit = input || 10;",
	place: "limits.ts#L1",
	explanation: pull.body,
	comment: "Explain why the default limit is ten.",
	objection: "The pull request description already explains the limit of ten.",
	correction: "The description explains the default limit of ten. I missed that.",
});
const comments: Record<string, unknown>[] = [];
const edits: string[] = [];
const pushes = asString(process.env.COURSE_GIT_PUSHES, "recorded pushes").split(",");
const heads = [pull.head.sha];
const unknown = new Set<string>();
let checkedHead: string | undefined;

function graphOperation(query: string) {
	if (query.includes("...CommitEnrichmentFields")) {
		return "CommitEnrichmentFields";
	}
	if (query.includes("pr12: pullRequest(number: 12)") && query.includes("...PullRequestCommits")) {
		return "PullRequestCommits";
	}
	return /^\s*query\s+(?<name>\w+)/mu.exec(query)?.groups?.name ?? "unnamed";
}

const empty = { nodes: [], totalCount: 0, pageInfo: { hasNextPage: false, endCursor: null } };

function commitMetadata(query: string) {
	const commits: Record<string, unknown> = {};
	const person = {
		name: author.name,
		email: "42+writer@users.noreply.github.com",
		user: { login: author.login, databaseId: author.id },
	};
	for (const match of query.matchAll(
		/(?<alias>commit\d+): object\(oid: "(?<oid>[a-f0-9]{40})"\) \{ \.\.\.CommitEnrichmentFields \}/gu,
	)) {
		const alias = asString(match.groups?.alias, "commit alias");
		const oid = asString(match.groups?.oid, "commit id");
		const changed = heads.includes(oid);
		assert.ok(changed || oid === pull.base.sha);
		commits[alias] = {
			oid,
			url: `${repository.html_url}/commit/${oid}`,
			authoredDate: now,
			committedDate: now,
			messageHeadline: changed ? "Set the default limit" : "Base",
			messageBody: "",
			additions: changed ? 1 : 0,
			deletions: 0,
			changedFilesIfAvailable: changed ? 1 : 0,
			parents: changed ? { totalCount: 1, nodes: [{ oid: pull.base.sha }] } : empty,
			authors: { ...empty, totalCount: 1, nodes: [person] },
			committer: person,
			associatedPullRequests: changed
				? { ...empty, totalCount: 1, nodes: [{ number: pull.number }] }
				: empty,
		};
	}
	assert.ok(Object.keys(commits).length > 0);
	return commits;
}

const list = (nodes: unknown[]) => ({ ...empty, totalCount: nodes.length, nodes });

/** The comments on the changed lines, as GitHub groups them: an answer stands in the thread of its comment. */
function threads() {
	const starts = comments.filter((one) => one.in_reply_to_id == null);
	return starts.map((start) => {
		const { path, line, side } = start;
		const lines = { line, originalLine: line, startLine: null, originalStartLine: null };
		const nodes = comments
			.filter((one) => one === start || one.in_reply_to_id === start.id)
			.map((one) => {
				const user = asRecord(one.user, "comment author");
				const commit = { oid: one.commit_id };
				return {
					id: one.node_id,
					fullDatabaseId: String(one.id),
					body: one.body,
					path,
					...lines,
					diffHunk: "@@ -0,0 +1 @@",
					outdated: false,
					createdAt: one.created_at,
					updatedAt: one.updated_at,
					state: "SUBMITTED",
					url: one.html_url,
					author: {
						__typename: user.type,
						id: user.node_id,
						databaseId: user.id,
						login: user.login,
						avatarUrl: user.avatar_url,
					},
					replyTo: one === start ? null : { id: start.node_id, fullDatabaseId: String(start.id) },
					commit,
					originalCommit: commit,
					pullRequestReview: null,
				};
			});
		return {
			id: `PRRT_${String(start.id)}`,
			path,
			...lines,
			diffSide: side ?? "RIGHT",
			startDiffSide: null,
			isResolved: false,
			isOutdated: false,
			resolvedBy: null,
			comments: list(nodes),
		};
	});
}

function graph(raw: string): unknown {
	const request = asRecord(parseJson(raw), "GitHub GraphQL request");
	const query = asString(request.query, "query");
	const operation = graphOperation(query);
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
	const writer = {
		__typename: "User",
		id: author.node_id,
		databaseId: author.id,
		login: author.login,
		name: author.name,
		avatarUrl: author.avatar_url,
		url: author.html_url,
	};
	const rateLimit = {
		cost: 1,
		limit: 5000,
		remaining: 4900,
		resetAt: new Date(Date.now() + 3_600_000).toISOString(),
	};
	if (
		[
			"GetOrganization",
			"GetOrganizationMembers",
			"GetOrganizationTeams",
			"GetOrganizationIssueTypes",
		].includes(operation)
	) {
		return {
			data: {
				rateLimit,
				organization: {
					...project.owner,
					name: "Course",
					url: "https://github.com/course",
					createdAt: now,
					updatedAt: now,
					membersWithRole: {
						totalCount: 1,
						pageInfo: empty.pageInfo,
						edges: [{ role: "MEMBER", node: writer }],
					},
					teams: empty,
					issueTypes: empty,
				},
			},
		};
	}
	switch (operation) {
		case "GetCommitCheckRuns": {
			const variables = asRecord(request.variables, "check variables");
			assert.equal(variables.owner, account.login);
			assert.equal(variables.name, repository.name);
			assert.equal(variables.oid, pull.head.sha);
			checkedHead = pull.head.sha;
			const app = { name: "Course CI", databaseId: 23 };
			const suite = {
				status: "COMPLETED",
				conclusion: "SUCCESS",
				app,
				checkRuns: { totalCount: 1 },
			};
			const check = {
				__typename: "CheckRun",
				id: "CR_queue",
				name: "Queue unit tests",
				status: suite.status,
				conclusion: suite.conclusion,
				detailsUrl: `${repository.html_url}/actions/runs/42`,
				startedAt: now,
				completedAt: now,
				checkSuite: { app },
			};
			const status = {
				__typename: "StatusContext",
				id: "SC_queue",
				context: "Queue compatibility",
				state: "FAILURE",
				targetUrl: "https://ci.example.org/builds/23",
				createdAt: now,
			};
			const object = {
				__typename: "Commit",
				oid: pull.head.sha,
				checkSuites: { pageInfo: empty.pageInfo, nodes: [suite] },
				statusCheckRollup: {
					state: status.state,
					contexts: { pageInfo: empty.pageInfo, nodes: [check, status] },
				},
			};
			return { data: { rateLimit, repository: { object } } };
		}
		case "GetRepository":
		case "GetRepositoryCollaborators":
		case "GetRepositoryLabels":
		case "GetRepositoryMilestones":
		case "GetRepositoryIssueNumbers":
		case "GetRepositoryPullRequestNumbers":
		case "GetRepositoryIssueCount":
		case "GetRepositoryIssues":
		case "GetIssueDependencies":
		case "GetSubIssuesForRepository":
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
						collaborators: {
							totalCount: 1,
							pageInfo: empty.pageInfo,
							edges: [{ permission: "WRITE", node: writer }],
						},
					},
				},
			};
		}
		case "CommitEnrichmentFields": {
			return { data: { rateLimit, repository: commitMetadata(query) } };
		}
		case "PullRequestCommits": {
			const person = { email: "writer@example.org", user: { databaseId: writer.databaseId } };
			const nodes = heads.map((oid) => ({
				commit: {
					oid,
					url: `${repository.html_url}/commit/${oid}`,
					authoredDate: now,
					committedDate: now,
					author: person,
					committer: person,
				},
			}));
			const pr12 = {
				headRefOid: pull.head.sha,
				baseRefName: pull.base.ref,
				commits: { totalCount: nodes.length, nodes, pageInfo: empty.pageInfo },
			};
			return { data: { rateLimit, repository: { pr12 } } };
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
					totalCount: heads.length,
					nodes: [{ commit: { oid: pull.head.sha, statusCheckRollup: null } }],
				},
				repository: project,
				closingIssuesReferences: empty,
				mergeCommit: null,
				headRefName: pull.head.ref,
				headRefOid: pull.head.sha,
				baseRefName: pull.base.ref,
				baseRefOid: pull.base.sha,
				author: writer,
				mergedBy: null,
				timelineItems: empty,
				assignees: empty,
				reviewRequests: empty,
				labels: empty,
				milestone: null,
			};
			return { data: { rateLimit, repository: { pullRequest: node } } };
		}
		case "GetPullRequestDiscussion": {
			const pullRequest = {
				headRefOid: pull.head.sha,
				comments: empty,
				reviews: empty,
				reviewThreads: list(threads()),
			};
			return { data: { rateLimit, repository: { pullRequest } } };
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
		case "GET /user/installations": {
			return { total_count: 1, installations: [installation] };
		}
		case "GET /user/memberships/orgs/course": {
			return { state: "active", role: "admin" };
		}
		case "GET /app/installations": {
			return [];
		}
		case "GET /app/hook/deliveries": {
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
			const created = {
				...asRecord(parseJson(raw), "line comment"),
				id,
				node_id: `PRRC_${id}`,
				user: bot,
				created_at: now,
				updated_at: now,
				html_url: `${pull.html_url}#discussion_r${id}`,
				pull_request_url: pull.url,
			};
			comments.push(created);
			return created;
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
		case "POST /model/v1/chat/completions": {
			try {
				return courseModelProbe(raw);
			} catch {
				unknown.add(route);
				return undefined;
			}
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
/** Said in private before any review. The first comment on the pull request follows it. */
async function prefer(owner: Person, place: string) {
	await owner.json("POST", `${place}/mentoring/conversations/main/turns`, {
		requestId: randomUUID(),
		text: preference.said,
	});
	await eventually("the preference in the profile", async () => {
		const profile = asRecord(await owner.json("GET", "/user/profile"), "profile");
		return asArray(profile.preferences, "preferences").some(
			(one) => asRecord(one, "preference").words === preference.words,
		)
			? true
			: undefined;
	});
}
async function review(owner: Person, place: string, connectionId: string) {
	await webhook("pull_request", { action: "opened", number: pull.number, pull_request: pull });
	const reviewId = await firstReview(owner, place, connectionId, pull.title);
	const first = await eventually("a comment about the fallback", async () => comments[0], {
		seconds: 45,
	});
	assert.match(asString(first.body, "comment"), /Explain why the default limit is ten\./u);
	for (const words of [preference.words, preference.reason]) {
		assert.ok(!asString(first.body, "comment").includes(words));
	}
	assert.equal(first.path, "limits.ts");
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
	await checkPrivateReviews(owner, place, reviewId);
	assert.equal(comments.length, 2, "One comment and one objection");
	assert.equal(edits.length, 1, "One correction despite the repeated delivery");
	return reviewId;
}

async function comment(body: string) {
	const id = 900 + comments.length;
	const written = {
		...asRecord(comments[0], "original"),
		id,
		node_id: `PRRC_${id}`,
		html_url: `${pull.html_url}#discussion_r${id}`,
		body,
		user: reviewer,
		created_at: new Date().toISOString(),
		updated_at: new Date().toISOString(),
	};
	comments.push(written);
	await webhook("pull_request_review_comment", {
		action: "created",
		sender: reviewer,
		pull_request: pull,
		comment: written,
	});
}

async function push() {
	const before = pull.head.sha;
	const after = asString(pushes.shift(), "the next push");
	heads.push(after);
	pull.head.sha = after;
	pull.updated_at = new Date().toISOString();
	await webhook("pull_request", {
		action: "synchronize",
		number: pull.number,
		pull_request: pull,
		before,
		after,
	});
}

async function course() {
	const owner = await Person.signIn("owner", { instanceAdmin: true });
	await linkAuthor(owner);
	const workspace = asRecord(
		await owner.json("POST", "/workspaces", { workspaceSlug: "course", displayName: "Course" }),
		"workspace",
	);
	const place = `/workspaces/${asString(workspace.workspaceSlug, "workspace slug")}`;
	const { url, redirect } = await owner.connect(place, "GITHUB");
	assert.equal(url.origin, "https://github.com");
	assert.equal(url.pathname, "/apps/course/installations/new");
	const callback = new URL("/api/oauth/callback/github", SERVER_URL);
	callback.searchParams.set("state", asString(url.searchParams.get("state"), "setup state"));
	callback.searchParams.set("code", "one-time-installation");
	callback.searchParams.set("installation_id", String(installation.id));
	callback.searchParams.set("setup_action", "install");
	const landing = await redirect(callback);
	assert.ok(
		landing.searchParams.has("connectionId"),
		`GitHub setup failed: ${landing.pathname} ${landing.searchParams.get("reason") ?? "no connection"}`,
	);
	await webhook("installation", { action: "created", repositories: [repository] });
	const connection = asRecord(
		asArray(await owner.json("GET", `${place}/connections`), "connections")[0],
		"connection",
	);
	const endpoint = `${place}/connections/${String(connection.id)}`;
	const selection = await eventually("GitHub repository selection", async () => {
		const current = asRecord(await owner.json("GET", `${endpoint}/repositories`), "selection");
		return asArray(current.repositories, "repositories").length > 0 ? current : undefined;
	});
	assert.equal(selection.chosenInGitHub, true);
	assert.deepEqual(
		asArray(selection.repositories, "repositories").map((r) => asRecord(r, "repository").name),
		[repository.full_name],
	);
	await takePart(owner, place, endpoint);
	await configureCourse(owner, place, port, {
		itemKind: "pull_request",
		event: "opened",
		page: "Explain why the code uses this fallback value.",
	});
	await prefer(owner, place);
	const reviewed = await review(owner, place, String(connection.id));
	await webhook("status", { sha: pull.head.sha, state: "failure", context: "Queue compatibility" });
	await eventually(
		"the check runs of the selected head",
		async () => checkedHead === pull.head.sha || undefined,
	);
	const question = {
		text: "Which default limit protects the queue?",
		filter: "protect the queue",
		kind: "github.pull_request",
		partType: "text",
		title: pull.title,
		answer: pull.body,
		link: pull.html_url,
	};
	courseModel.expectQuestion(question);
	await askCourseQuestion(owner, place, question);
	for (const [prompt, answer] of [
		["Which check run passed on this change?", "Queue unit tests"],
		["Which commit status failed on this change?", "Queue compatibility"],
	] as const) {
		const checks = { ...question, text: prompt, partType: "ci_job", answer };
		courseModel.expectQuestion(checks);
		await askCourseQuestion(owner, place, checks);
	}
	await reviewTheComments(owner, place, String(connection.id), reviewed, { comment, push });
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
			response.writeHead(status, { "content-type": "application/json", connection: "close" });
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
	await using runtime = await startCourseRuntime(port, courseModel);
	await course();
	runtime.verify();
	assert.deepEqual([...runtime.called].toSorted(), ["conversation", "review"]);
	assert.deepEqual([...unknown], []);
} finally {
	if (unknown.size > 0) {
		console.error("Missing GitHub recordings", [...unknown]);
	}
	server.closeAllConnections();
	server.close();
}
