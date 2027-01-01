/** Run by GitLabCourseIntegrationTest against a new server and database. */
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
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
} from "./lib/application-course.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { Person, SERVER_URL, eventually } from "./promises/server.ts";

const port = Number(process.env.GITLAB_RECORDING_PORT);
const origin = "https://gitlab.com";
const now = new Date().toISOString();
const group = {
	id: 21,
	name: "Course",
	path: "course",
	full_path: "course",
	web_url: `${origin}/course`,
	visibility: "private",
};
const project = {
	id: 35,
	name: "Queue",
	path: "queue",
	path_with_namespace: "course/queue",
	namespace: group,
	web_url: `${origin}/course/queue`,
	visibility: "private",
	default_branch: "main",
	issues_access_level: "enabled",
	merge_requests_access_level: "enabled",
	repository_access_level: "enabled",
	archived: false,
	created_at: now,
	last_activity_at: now,
};
const author = {
	id: 42,
	username: "writer",
	name: "Writer",
	state: "active",
	web_url: `${origin}/writer`,
	bot: false,
	email: "writer@example.org",
};
const bot = {
	id: 43,
	username: "course_bot",
	name: "Course",
	state: "active",
	web_url: `${origin}/course_bot`,
	bot: true,
};
const head = asString(process.env.COURSE_GIT_HEAD, "recorded head");
const base = asString(process.env.COURSE_GIT_BASE, "recorded base");
const tested = "c".repeat(40);
const title = "Explain the fallback in limits.ts";
const explanation = "The default limit is ten to protect the queue.";
const objection = "The description explains the fallback. The failure is on the merge result.";
const correction = "The description explains the default limit. I missed that.";
const failure = "QueueTest.rejectsDuplicate";
const comment = `${failure} failed on the merge result. Explain why the default limit is ten.`;
const thread = "0".repeat(40);
const merge = {
	id: 44,
	iid: 12,
	project_id: project.id,
	source_project_id: project.id,
	target_project_id: project.id,
	author_id: author.id,
	author,
	title,
	description: explanation,
	state: "opened",
	sha: head,
	source_branch: "fix",
	target_branch: "main",
	draft: false,
	created_at: now,
	updated_at: now,
	url: `${project.web_url}/-/merge_requests/12`,
	web_url: `${project.web_url}/-/merge_requests/12`,
	last_commit: { id: head, title, message: title, timestamp: now },
	changes_count: "1",
	diff_refs: { head_sha: head, base_sha: base, start_sha: base },
};
const mr = "/api/v4/projects/35/merge_requests/12";
const file = {
	old_path: "limits.ts",
	new_path: "limits.ts",
	new_file: true,
	renamed_file: false,
	deleted_file: false,
	diff: "@@ -0,0 +1 @@\n+const limit = input || 10;\n",
};
const pages = new Set<string>();
const courseModel = new CourseModel({
	title: "limits.ts",
	passage: failure,
	place: "limits.ts#L1",
	explanation,
	comment,
	objection,
	correction,
	discussion: "discussion",
});
const diffReads: string[] = [];
const reads = new Set<string>();
const notes: Record<string, unknown>[] = [];
const edits: string[] = [];
const awards = `${mr}/notes/901/award_emoji`;
const eyes = { id: 999, name: "eyes", user: bot };
let acknowledged = false;
let hook: { url: string; token: string } | undefined;
const list = (nodes: unknown[] = [], endCursor: string | null = null) => ({
	nodes,
	count: nodes.length,
	pageInfo: { hasNextPage: endCursor !== null, endCursor },
});
function graph(raw: string) {
	const input = asRecord(parseJson(raw), "GraphQL request");
	const query = asString(input.query, "query");
	const variables = asRecord(input.variables ?? {}, "variables");
	assert.doesNotMatch(query, /\b(?:trace|systemOutput|jobLog)\b/u);
	const operation = /^\s*query\s+(?<operation>\w+)/mu.exec(query)?.groups?.operation;
	const { after } = variables;
	const user = {
		...author,
		publicEmail: author.email,
		id: "gid://gitlab/User/42",
		webUrl: author.web_url,
	};
	if (operation === "GetTokenUserType") {
		return { data: { currentUser: { type: "PROJECT_BOT" } } };
	}
	if (operation === "GetUsersByIds") {
		const ids = asArray(variables.ids, "requested users");
		const people = [user, { ...bot, id: "gid://gitlab/User/43", webUrl: bot.web_url }];
		return { data: { users: list(people.filter((person) => ids.includes(person.id))) } };
	}
	const pipeline = {
		id: "gid://gitlab/Ci::Pipeline/99",
		sha: tested,
		source: "merge_request_event",
		status: "FAILED",
		updatedAt: now,
		mergeRequestEventType: "MERGED_RESULT",
		path: "/course/queue/-/pipelines/99",
	};
	const request = {
		id: "gid://gitlab/MergeRequest/44",
		iid: "12",
		state: "opened",
		title,
		description: explanation,
		webUrl: merge.web_url,
		createdAt: now,
		updatedAt: now,
		author: user,
		sourceBranch: "fix",
		targetBranch: "main",
		diffHeadSha: head,
		diffRefs: { baseSha: base, headSha: head, startSha: base },
		approved: false,
		mergeable: true,
		reviewers: list(),
		approvedBy: list(),
		assignees: list(),
		labels: list(),
		discussions: list(),
		commits: list(),
		headPipeline: pipeline,
	};
	const namespace = {
		id: "gid://gitlab/Group/21",
		name: group.name,
		fullPath: group.full_path,
		visibility: "private",
		webUrl: group.web_url,
		groupMembers: list(),
		descendantGroups: list(),
		milestones: list(),
	};
	const repo = {
		id: "gid://gitlab/Project/35",
		fullPath: project.path_with_namespace,
		name: project.name,
		webUrl: project.web_url,
		visibility: "private",
		createdAt: now,
		lastActivityAt: now,
		publicJobs: true,
		archived: false,
		group: namespace,
		repository: { rootRef: "main" },
		mergeRequest: request,
		projectMembers: list([
			{
				__typename: "ProjectMember",
				user,
				accessLevel: { stringValue: "MAINTAINER", integerValue: 40 },
			},
		]),
		mergeRequests: list(),
		issues: list(),
		workItems: list(),
		milestones: list(),
		labels: list(),
	};
	if (operation === "GetProjectJobVisibility") {
		reads.add("job visibility");
	}
	if (operation === "GetMergeRequestTestSuites") {
		assert.ok(after == null || after === "more-suites");
		pages.add(after == null ? "suites" : "last suite");
		const suite = {
			buildIds: after == null ? ["71"] : ["88"],
			failedCount: after == null ? 0 : 1,
			errorCount: 0,
		};
		Object.assign(pipeline, {
			testReportSummary: {
				total: { count: 102, failed: 1, error: 0 },
				testSuites: list([suite], after == null ? "more-suites" : null),
			},
		});
	}
	if (operation === "GetMergeRequestTestCases") {
		assert.deepEqual(variables.buildIds, ["88"]);
		assert.ok(after == null || after === "more-cases");
		pages.add(after == null ? "cases" : "last case");
		const passed = Array.from({ length: 100 }, (_, i) => ({
			name: `case${String(i)}`,
			classname: "QueueTest",
			status: "success",
		}));
		const failed = {
			name: "rejectsDuplicate",
			classname: "QueueTest",
			status: "failed",
			stackTrace: "Expected 2 but got 3\n at example.QueueTest",
		};
		Object.assign(pipeline, {
			job: {
				id: variables.job,
				name: "verify",
				status: "FAILED",
				allowFailure: false,
				retried: false,
				webPath: "/course/queue/-/jobs/88",
			},
			testSuite: {
				name: "unit",
				failedCount: 1,
				errorCount: 0,
				testCases: after == null ? list(passed, "more-cases") : list([failed]),
			},
		});
	}
	return {
		data: {
			project: repo,
			projects: list([repo]),
			groups: list([namespace]),
			group: { ...namespace, projects: list([repo]) },
			currentUser: user,
		},
	};
}

const authorization = randomUUID();
const groups = "/api/v4/groups/";
const unknown = new Set<string>();
const hooks = new Map<string, Record<string, unknown>>();

function model(method: string, path: string, raw: string) {
	if (method === "GET" && path === "/model/v1/models") {
		return { object: "list", data: [{ id: "stand-in", object: "model" }] };
	}
	if (method === "POST" && path === "/model/v1/chat/completions") {
		try {
			return courseModelProbe(raw);
		} catch {
			unknown.add(`${method} ${path}`);
			return null;
		}
	}
	unknown.add(`${method} ${path}`);
	return null;
}

function reply(method: string, path: string, raw: string, login: boolean) {
	if (path.startsWith("/model/")) {
		return model(method, path, raw);
	}
	if (path === "/api/graphql") {
		return graph(raw);
	}
	if (path === "/oauth/token") {
		return {
			access_token: authorization,
			token_type: "Bearer",
			scope: "read_user",
			expires_in: 3600,
			created_at: Math.floor(Date.now() / 1000),
		};
	}
	if (path === "/api/v4/user") {
		return login ? author : bot;
	}
	if (path === "/api/v4/personal_access_tokens/self") {
		return {
			id: 51,
			active: true,
			revoked: false,
			expires_at: null,
			user_id: bot.id,
			scopes: ["api"],
		};
	}
	if (path === `${groups}21` || path === `${groups}course`) {
		return { ...group, permissions: { group_access: { access_level: 50 } } };
	}
	if (path === `${groups}21/projects` || path === `${groups}course/projects`) {
		return [project];
	}
	if (path === "/api/v4/projects/35/users") {
		return [author];
	}
	if (path === "/api/v4/projects/35" || path === "/api/v4/projects/course/queue") {
		return { ...project, permissions: { project_access: { access_level: 50 } } };
	}
	if (path.includes("/hooks")) {
		return registration(method, path, raw);
	}
	return discussion(method, path, raw);
}

function registration(method: string, path: string, raw: string) {
	if (/^\/api\/v4\/(?:groups\/21|projects\/35)\/hooks$/u.test(path)) {
		if (method === "POST") {
			const input = asRecord(parseJson(raw), "hook");
			hook = { url: asString(input.url, "url"), token: asString(input.token, "token") };
			const registered = {
				...input,
				token: undefined,
				id: 34,
				alert_status: "executable",
				created_at: now,
			};
			hooks.set(path, registered);
			return registered;
		}
		const registered = hooks.get(path);
		return registered ? [registered] : [];
	}
	if (method === "GET" && path === "/api/v4/groups/21/hooks/34/events") {
		return [];
	}
	if (path.endsWith("/hooks/34")) {
		return hooks.get(path.slice(0, -3));
	}
	unknown.add(`${method} ${path}`);
	return null;
}

function diffs() {
	reads.add("diffs");
	// Exercise a short page at inline delivery. The review reads the Git trees.
	diffReads.push(courseModel.stage);
	return diffReads.length === 1 ? [] : [file];
}

function discussion(method: string, path: string, raw: string) {
	if (path === awards && method === "GET") {
		return acknowledged ? [eyes] : [];
	}
	if (path === awards && method === "POST") {
		assert.equal(asRecord(parseJson(raw), "reaction").name, "eyes");
		assert.equal(acknowledged, false);
		acknowledged = true;
		return eyes;
	}
	if (path === `${awards}/999` && method === "DELETE" && acknowledged) {
		acknowledged = false;
		return eyes;
	}
	if (path === mr) {
		reads.add("merge request");
		return merge;
	}
	if (path === `${mr}/closes_issues`) {
		return [];
	}
	if (path === `${mr}/diffs`) {
		return diffs();
	}
	if (path === `${mr}/discussions`) {
		reads.add("discussions");
		if (method === "POST") {
			const input = asRecord(parseJson(raw), "comment");
			assert.deepEqual(input.position, {
				position_type: "text",
				base_sha: base,
				start_sha: base,
				head_sha: head,
				old_path: file.old_path,
				new_path: file.new_path,
				new_line: 1,
			});
			const body = asString(input.body, "body");
			notes.push(note(900, bot, body));
			return { id: thread, individual_note: false, notes };
		}
		return notes.length > 0 ? [{ id: thread, individual_note: false, notes }] : [];
	}
	if (path === `${mr}/discussions/${thread}`) {
		return { id: thread, individual_note: false, notes };
	}
	if (path === `${mr}/discussions/${thread}/notes/900` && method === "PUT") {
		const body = asString(asRecord(parseJson(raw), "edit").body, "body");
		const original = notes[0];
		assert.ok(original);
		original.body = body;
		original.updated_at = new Date().toISOString();
		edits.push(body);
		return original;
	}
	unknown.add(`${method} ${path}`);
	return null;
}

function note(id: number, user: typeof bot, body: string) {
	const created = new Date().toISOString();
	return {
		id,
		author: user,
		body,
		internal: false,
		system: false,
		noteable_id: merge.id,
		noteable_type: "MergeRequest",
		project_id: project.id,
		created_at: created,
		updated_at: created,
	};
}

async function webhook(event: string, fields: Record<string, unknown>) {
	assert.ok(hook);
	const url = new URL(SERVER_URL);
	url.pathname = new URL(hook.url).pathname;
	const response = await fetch(url, {
		method: "POST",
		headers: {
			"content-type": "application/json",
			"x-gitlab-event": event,
			"x-gitlab-event-uuid": randomUUID(),
			"x-gitlab-token": hook.token,
		},
		body: JSON.stringify({ project, user: author, ...fields }),
	});
	assert.ok(response.ok, `${event} answered ${String(response.status)}`);
}
async function linkAuthor(owner: Person) {
	const redirect = owner.redirects();
	const start = await redirect(
		new URL("/api/auth/login?provider=gitlab&mode=link&returnTo=%2Fsettings", SERVER_URL),
	);
	assert.equal(start.pathname, "/api/oauth2/authorization/gitlab");
	const grant = await redirect(start);
	assert.equal(grant.origin, "https://gitlab.com");
	const result = new URL("/api/login/oauth2/code/gitlab", SERVER_URL);
	result.searchParams.set("code", "one-time-authorization");
	result.searchParams.set("state", asString(grant.searchParams.get("state"), "OAuth state"));
	const destination = await redirect(result);
	assert.equal(destination.pathname, "/settings");
	const identities = asArray(await owner.json("GET", "/user/identities"), "identities");
	assert.ok(
		identities.some((value) => {
			const identity = asRecord(value, "identity");
			return identity.providerType === "GITLAB" && identity.subject === String(author.id);
		}),
		"The workspace owner is the GitLab author",
	);
}

async function course() {
	const owner = await Person.signIn("owner", { instanceAdmin: true });
	await owner.change("/admin/settings/silent-mode", { engaged: false });
	await linkAuthor(owner);
	const workspace = asRecord(
		await owner.json("POST", "/workspaces", { workspaceSlug: "course", displayName: "Course" }),
		"workspace",
	);
	const place = `/workspaces/${asString(workspace.workspaceSlug, "workspace slug")}`;
	const added = asRecord(
		await owner.json("POST", `${place}/connections`, {
			kind: "GITLAB",
			accessToken: randomUUID(),
			serverUrl: origin,
			groupPath: group.full_path,
			repositorySelection: "SELECTED",
			selectedProjectIds: [project.id],
		}),
		"added",
	);
	const connection = asRecord(added.connection, "connection");
	const endpoint = `${place}/connections/${String(connection.id)}`;
	await owner.json("PUT", `${endpoint}/reviews`, { enabled: true });
	await configureCourse(owner, place, port, {
		kind: "change",
		event: "opened",
		sources: [
			"scm.pull-request.core",
			"scm.pull-request.diff",
			"scm.pull-request.comments",
			"scm.pull-request.checks",
		],
		criteria: "Explain why the code uses this fallback value in light of the failed test.",
	});
	await eventually("GitLab webhook registration", async () => hook);
	await webhook("Merge Request Hook", {
		object_kind: "merge_request",
		event_type: "merge_request",
		object_attributes: { ...merge, action: "open" },
		labels: [],
		changes: {},
	});
	const reviewId = await firstReview(owner, place, String(connection.id), title);
	const first = await eventually("a comment about the failed test", async () => notes[0], {
		seconds: 45,
	});
	assert.ok(asString(first.body, "comment").includes(failure));
	assert.deepEqual(pages, new Set(["suites", "last suite", "cases", "last case"]));
	const response = note(901, author, objection);
	notes.push(response);
	for (let i = 0; i < 2; i += 1) {
		await webhook("Note Hook", {
			object_kind: "note",
			event_type: "note",
			merge_request: merge,
			object_attributes: {
				...response,
				action: "create",
				discussion_id: thread,
				note: objection,
				author_id: author.id,
			},
		});
	}
	const edit = await eventually("a correction in the same discussion", async () => edits[0], {
		seconds: 75,
	});
	assert.ok(edit.includes(correction));
	await checkPrivateReviews(owner, place, reviewId);
	const question = {
		text: "Which default limit protects the queue?",
		filter: "protect the queue",
		kind: "gitlab.merge_request",
		part: "description",
		title: merge.title,
		answer: merge.description,
		link: merge.web_url,
	};
	courseModel.expectQuestion(question);
	await askCourseQuestion(owner, place, question);
	await eventually(
		"initial GitLab sync",
		async () => {
			const jobs = asRecord(await owner.json("GET", `${endpoint}/sync/jobs`), "sync jobs");
			const initial = asArray(jobs.content, "jobs")
				.map((job) => asRecord(job, "job"))
				.find((job) => job.type === "INITIAL");
			if (initial?.finishedAt == null) {
				return;
			}
			assert.equal(initial.status, "SUCCEEDED", JSON.stringify(initial.progress));
			return true;
		},
		{ seconds: 75, pause: 750 },
	);
	assert.deepEqual(
		diffReads.filter((stage) => stage === "review"),
		[],
	);
	assert.ok(
		!diffReads.includes("comment") && !diffReads.includes("edit"),
		"Close verifies stored files",
	);
	assert.ok(
		diffReads.filter((stage) => stage === "recheck").length >= 2,
		"Verify the inline position at delivery",
	);
	assert.equal(notes.length, 2, "One comment and one objection");
	assert.equal(edits.length, 1, "One correction despite the repeated delivery");
}

const server = createServer((request, response) => {
	void (async () => {
		try {
			const path = decodeURIComponent(new URL(request.url ?? "/", "http://localhost").pathname);
			const answer = reply(
				request.method ?? "GET",
				path,
				await text(request),
				request.headers.authorization === `Bearer ${authorization}`,
			);
			const created = request.method === "POST" && path.startsWith("/api/v4/");
			const status = created ? 201 : 200;
			if (path === "/api/v4/projects/35/users") {
				response.setHeader("x-next-page", "");
			}
			response.writeHead(answer == null ? 404 : status, {
				"content-type": "application/json",
				connection: "close",
			});
			response.end(JSON.stringify(answer ?? {}));
		} catch {
			response.writeHead(500).end();
		}
	})();
});
server.listen(port, "127.0.0.1");
await once(server, "listening");
try {
	await using runtime = await startCourseRuntime(courseModel);
	try {
		await course();
		runtime.verify();
	} catch (error) {
		console.error("GitLab reads before failure", [...reads, ...pages]);
		throw error;
	}
	assert.deepEqual([...unknown], []);
} finally {
	if (unknown.size > 0) {
		console.error("Missing GitLab recordings", [...unknown]);
	}
	server.closeAllConnections();
	server.close();
}
