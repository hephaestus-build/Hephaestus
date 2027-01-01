import { fileURLToPath } from "node:url";

import { Client } from "pg";

import { defaultPort } from "./dev-env.ts";
import {
	type Api,
	type E2eLlmRoute,
	type E2ePricing,
	oneOf,
	provisionLlmModel,
	readLlmRoute,
	required,
} from "./lib/e2e-llm.ts";
import { isLoopbackHost, isSet, readEnvFile } from "./lib/env.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { completeTransparencyNotice } from "./lib/research-consent.ts";

type JsonObject = Record<string, unknown>;

interface Config {
	provider: "github" | "gitlab";
	pat: string;
	serverUrl: string;
	llm: E2eLlmRoute;
	pricing: E2ePricing;
	workspaceSlug: string;
	accountLogin?: string;
	username: string;
	repository?: string;
	pullRequestId?: number;
	appUrl: string;
	databaseUrl: string;
}

function object(value: unknown, context: string): JsonObject {
	return asRecord(value, `${context} response`);
}

function array(value: unknown, context: string): JsonObject[] {
	return asArray(value, `${context} response`).map((entry) => object(entry, context));
}

function textField(value: JsonObject, field: string, context: string): string {
	return asString(value[field], `${context} response.${field}`);
}

function idField(value: JsonObject, context: string): number {
	const id =
		typeof value.id === "string" && /^[1-9][0-9]*$/u.test(value.id) ? Number(value.id) : value.id;
	if (typeof id !== "number" || !Number.isSafeInteger(id) || id <= 0) {
		throw new TypeError(`${context} response has no valid id`);
	}
	return id;
}

function parseArgs(args: string[]): Map<string, string> {
	const allowed = new Set([
		"--provider",
		"--server-url",
		"--llm-base-url",
		"--model",
		"--llm-protocol",
		"--llm-auth-mode",
		"--llm-pricing-mode",
		"--llm-input-usd",
		"--llm-output-usd",
		"--workspace-slug",
		"--account-login",
		"--username",
		"--repo",
		"--pr-id",
		"--app-url",
	]);
	const result = new Map<string, string>();
	for (let index = 0; index < args.length; index += 2) {
		const flag = args[index];
		const value = args[index + 1];
		if (flag === undefined || !allowed.has(flag) || value === undefined) {
			throw new Error(`invalid argument: ${flag ?? ""}`);
		}
		result.set(flag, value);
	}
	return result;
}

function nonNegativeNumber(value: string, name: string): number {
	if (!/^\d+(?:\.\d+)?$/u.test(value)) {
		throw new Error(`${name} must be a non-negative number`);
	}
	return Number(value);
}

function loopbackUrl(value: string, protocols: readonly string[], message: string): string {
	const parsed = new URL(value);
	if (!protocols.includes(parsed.protocol) || !isLoopbackHost(parsed.hostname)) {
		throw new Error(message);
	}
	return value;
}

export function loadConfig(env: Record<string, string | undefined>, args: string[]): Config {
	const flags = parseArgs(args);
	const get = (flag: string, name: string, fallback = ""): string =>
		flags.get(flag) ?? env[name] ?? fallback;
	const provider = oneOf(
		get("--provider", "E2E_PROVIDER", "gitlab"),
		["github", "gitlab"],
		"provider must be github or gitlab",
	);
	const pricingMode = oneOf(
		get("--llm-pricing-mode", "E2E_LLM_PRICING_MODE"),
		["PRICED", "NO_CHARGE"],
		"E2E_LLM_PRICING_MODE must be PRICED or NO_CHARGE",
	);
	const appUrl = loopbackUrl(
		get(
			"--app-url",
			"E2E_APP_URL",
			`http://localhost:${env.SERVER_PORT ?? String(defaultPort("SERVER_PORT"))}`,
		),
		["http:"],
		"E2E_APP_URL must be a loopback URL",
	);
	const databasePassword = env.POSTGRES_PASSWORD;
	if (!isSet(env.E2E_DB_URL) && !isSet(databasePassword)) {
		throw new Error(
			"Set E2E_DB_URL, or POSTGRES_PASSWORD in server/.env, to name the local database.",
		);
	}
	const databaseUrl = loopbackUrl(
		env.E2E_DB_URL ??
			`postgresql://${encodeURIComponent(env.POSTGRES_USER ?? "root")}:${encodeURIComponent(databasePassword ?? "")}@localhost:${env.POSTGRES_PORT ?? String(defaultPort("POSTGRES_PORT"))}/${env.POSTGRES_DB ?? "hephaestus"}`,
		["postgres:", "postgresql:"],
		"E2E_DB_URL must be a loopback PostgreSQL URL",
	);
	const input = get("--llm-input-usd", "E2E_LLM_INPUT_USD");
	const output = get("--llm-output-usd", "E2E_LLM_OUTPUT_USD");
	const repository = get("--repo", "E2E_REPO") || undefined;
	if (repository !== undefined && !/^[A-Za-z0-9._/-]+$/u.test(repository)) {
		throw new Error("E2E_REPO contains unsupported characters");
	}
	const pullRequest = get("--pr-id", "E2E_PR_ID");
	if (pullRequest && !/^\d+$/u.test(pullRequest)) {
		throw new Error("E2E_PR_ID must be numeric");
	}
	const priceNote = env.E2E_LLM_PRICE_NOTE;
	let pricing: E2ePricing;
	if (pricingMode === "PRICED") {
		pricing = {
			pricingMode,
			per1mInputUsd: nonNegativeNumber(input, "E2E_LLM_INPUT_USD"),
			per1mOutputUsd: nonNegativeNumber(output, "E2E_LLM_OUTPUT_USD"),
		};
	} else if (isSet(priceNote)) {
		pricing = { pricingMode, note: priceNote };
	} else {
		throw new Error("E2E_LLM_PRICE_NOTE is required for NO_CHARGE");
	}
	return {
		provider,
		pat: required(
			env[provider === "github" ? "E2E_GITHUB_PAT" : "E2E_GITLAB_PAT"] ?? "",
			"an SCM PAT is required through the environment",
		),
		serverUrl: get("--server-url", "E2E_SERVER_URL", "https://gitlab.lrz.de").replace(/\/$/u, ""),
		llm: readLlmRoute(get, env),
		pricing,
		workspaceSlug: get("--workspace-slug", "E2E_WS_SLUG", "e2e"),
		accountLogin: get("--account-login", "E2E_ACCOUNT_LOGIN") || undefined,
		username: get("--username", "E2E_USERNAME", "e2e"),
		repository,
		pullRequestId: pullRequest ? Number(pullRequest) : undefined,
		appUrl,
		databaseUrl,
	};
}

async function jsonRequest(url: string, init: RequestInit, context: string): Promise<unknown> {
	const response = await fetch(url, { ...init, signal: AbortSignal.timeout(30_000) });
	if (!response.ok) {
		throw new Error(`${context} failed with HTTP ${response.status}`);
	}
	if (response.status === 204) {
		return undefined;
	}
	return parseJson(await response.text());
}

async function login(config: Config): Promise<string> {
	const response = await fetch(`${config.appUrl}/api/auth/dev-login`, {
		method: "POST",
		headers: { "content-type": "application/json" },
		body: JSON.stringify({ username: config.username, admin: true }),
		signal: AbortSignal.timeout(10_000),
	});
	if (!response.ok) {
		throw new Error("dev-login failed");
	}
	const cookie = response.headers.get("set-cookie");
	const jwt = /(?:__Host-)?HEPHAESTUS_AT=(?<token>[^;]+)/u.exec(cookie ?? "")?.groups?.token;
	if (jwt === undefined) {
		throw new Error("dev-login returned no access token");
	}
	return jwt;
}

async function assertModelListed(config: Config): Promise<void> {
	const { llm } = config;
	const llmHeaders: Record<string, string> =
		llm.authMode === "API_KEY" ? { "api-key": llm.key } : { authorization: `Bearer ${llm.key}` };
	const models = array(
		object(
			await jsonRequest(`${llm.baseUrl}/models`, { headers: llmHeaders }, "LLM model discovery"),
			"LLM model discovery",
		).data,
		"LLM model discovery",
	);
	if (!models.some((model) => model.id === llm.model)) {
		throw new Error("the configured model is not listed by the LLM provider");
	}
}

interface ScmIdentity {
	scmOrigin: string;
	scmId: number;
	scmLogin: string;
}

/** The project or repository that the setup includes, as the provider names it. */
interface TargetRepository {
	nativeId: string;
	path: string;
}

async function resolveScmIdentity(
	config: Config,
): Promise<ScmIdentity & { target: TargetRepository | undefined }> {
	const scmOrigin = config.provider === "github" ? "https://github.com" : config.serverUrl;
	const scmHeaders: Record<string, string> =
		config.provider === "github"
			? { authorization: `Bearer ${config.pat}` }
			: { "private-token": config.pat };
	const scm = object(
		await jsonRequest(
			`${config.provider === "github" ? "https://api.github.com" : `${config.serverUrl}/api/v4`}/user`,
			{ headers: scmHeaders },
			"SCM identity",
		),
		"SCM identity",
	);
	const scmId = idField(scm, "SCM identity");
	const scmLogin = textField(
		scm,
		config.provider === "github" ? "login" : "username",
		"SCM identity",
	);
	if (!/^[A-Za-z0-9._-]+$/u.test(scmLogin)) {
		throw new Error("the SCM returned an unsupported login");
	}
	let target: TargetRepository | undefined;
	if (config.repository !== undefined) {
		const repository = object(
			await jsonRequest(
				config.provider === "github"
					? `https://api.github.com/repos/${config.repository}`
					: `${config.serverUrl}/api/v4/projects/${encodeURIComponent(config.repository)}`,
				{ headers: scmHeaders },
				"target repository",
			),
			"target repository",
		);
		const resolved = textField(
			repository,
			config.provider === "github" ? "full_name" : "path_with_namespace",
			"target repository",
		);
		if (resolved.toLowerCase() !== config.repository.toLowerCase()) {
			throw new Error("the SCM resolved a different target repository");
		}
		target = { nativeId: String(idField(repository, "target repository")), path: resolved };
	}
	return { scmOrigin, scmId, scmLogin, target };
}

interface IdentitySeedDatabase {
	query: (statement: string, values?: unknown[]) => Promise<{ rows: JsonObject[] }>;
}

export async function seedIdentity(
	database: IdentitySeedDatabase,
	config: Pick<Config, "provider" | "appUrl">,
	accountId: number,
	{ scmOrigin, scmId, scmLogin }: ScmIdentity,
): Promise<number> {
	const account = await database.query(
		`SELECT set_config('hephaestus.organization_id', o.id::text, false) AS organization_id
         FROM organization o JOIN account a ON a.organization_id=o.id
         WHERE o.host=$1 AND o.state='ACTIVE' AND a.id=$2 AND a.status='ACTIVE'`,
		[new URL(config.appUrl).hostname, accountId],
	);
	if (account.rows.length !== 1) {
		throw new Error("E2E_APP_URL and E2E_DB_URL point to different databases");
	}
	await database.query("BEGIN");
	try {
		const provider = await database.query(
			"INSERT INTO integration_server (type, server_url, created_at) VALUES ($1,$2,now()) ON CONFLICT (organization_id, workspace_id, type, server_url) DO UPDATE SET server_url=EXCLUDED.server_url RETURNING id",
			[config.provider.toUpperCase(), scmOrigin],
		);
		const providerId = idField(object(provider.rows[0], "Identity provider"), "Identity provider");
		const user = await database.query(
			"INSERT INTO \"user\" (native_id, provider_id, login, type, avatar_url, html_url, created_at, updated_at) VALUES ($1,$2,$3,'USER','',$4,now(),now()) ON CONFLICT (provider_id, native_id) DO UPDATE SET login=EXCLUDED.login RETURNING id",
			[scmId, providerId, scmLogin, `${scmOrigin}/${scmLogin}`],
		);
		const userId = idField(object(user.rows[0], "SCM user"), "SCM user");
		const restrictions = await database.query(
			"SELECT EXISTS(SELECT 1 FROM identity_restriction WHERE provider_id=$1 AND provider_user_key=$2 AND provider_team_id='' AND kind='ERASED') AS erased",
			[providerId, String(scmId)],
		);
		if (restrictions.rows[0]?.erased !== false) {
			throw new Error("SCM identity processing is suppressed");
		}
		const existing = await database.query(
			"SELECT account_id::text,disabled_at FROM identity WHERE provider_id=$1 AND provider_user_key=$2 AND provider_team_id='' FOR UPDATE",
			[providerId, String(scmId)],
		);
		const active = existing.rows.find((row) => row.disabled_at === null);
		if (active?.account_id !== String(accountId) && existing.rows.length > 0) {
			throw new Error("SCM identity is disabled or belongs to a different account");
		}
		if (existing.rows.length === 0) {
			await database.query(
				"INSERT INTO identity (account_id, provider_id, provider_user_key, provider_team_id, linked_at, linked_via) VALUES ($1,$2,$3,'',now(),'SIGN_IN') ON CONFLICT (organization_id, provider_id, provider_user_key, provider_team_id) WHERE disabled_at IS NULL DO NOTHING",
				[accountId, providerId, String(scmId)],
			);
		}
		const linked = await database.query(
			"SELECT account_id::text FROM identity WHERE provider_id=$1 AND provider_user_key=$2 AND provider_team_id='' AND disabled_at IS NULL",
			[providerId, String(scmId)],
		);
		if (linked.rows[0]?.account_id !== String(accountId)) {
			throw new Error("SCM identity is disabled or belongs to a different account");
		}
		await database.query("COMMIT");
		return userId;
	} catch (error) {
		await database.query("ROLLBACK");
		throw error;
	}
}

export async function ensureWorkspace(
	api: Api,
	config: Pick<Config, "pat" | "provider" | "workspaceSlug">,
	accountLogin: string,
	scmOrigin: string,
): Promise<JsonObject> {
	const find = async () =>
		array(await api("GET", "/workspaces"), "workspaces").find(
			(entry) => entry.workspaceSlug === config.workspaceSlug,
		);
	let workspace = await find();
	if (!workspace) {
		if (config.provider === "github") {
			throw new Error("Install the GitHub App and adopt the installation before running setup.");
		}
		await api("POST", "/workspaces", {
			workspaceSlug: config.workspaceSlug,
			displayName: "E2E Practice Detection",
		});
		workspace = await find();
	}
	if (!workspace) {
		throw new Error("workspace create/lookup failed");
	}
	const path = `/workspaces/${config.workspaceSlug}/connections`;
	const connection = array(await api("GET", path), "connections").find(
		(entry) => entry.kind === config.provider.toUpperCase() && entry.state === "ACTIVE",
	);
	if (!connection) {
		if (config.provider === "github") {
			throw new Error("Connect the GitHub App installation to the workspace before running setup.");
		}
		await api("POST", path, {
			kind: "GITLAB",
			accessToken: config.pat,
			groupPath: accountLogin,
			serverUrl: scmOrigin,
		});
	} else if (
		typeof connection.displayName !== "string" ||
		connection.displayName.toLowerCase() !== accountLogin.toLowerCase()
	) {
		throw new Error("workspace slug belongs to a different SCM account");
	}
	return workspace;
}

async function configureLlm(api: Api, config: Config): Promise<number> {
	const settings = object(await api("GET", "/admin/llm/settings"), "LLM settings");
	if (settings.allowWorkspaceConnections !== true) {
		await api("PUT", "/admin/llm/settings", { allowWorkspaceConnections: true });
	}
	const modelId = await provisionLlmModel(
		api,
		`/workspaces/${config.workspaceSlug}/llm`,
		{
			connection: { slug: "e2e-openai-compatible", displayName: "E2E OpenAI-compatible" },
			modelDisplayName: "E2E model",
			pricing: config.pricing,
		},
		config.llm,
	);
	return modelId;
}

export async function ensureProviderBudget(api: Api, workspaceSlug: string): Promise<void> {
	const path = `/workspaces/${workspaceSlug}/llm`;
	const usage = object(await api("GET", `${path}/usage`), "LLM usage");
	if (textField(usage, "ownProviderBudgetChoice", "LLM usage") === "NOT_CHOSEN") {
		await api("PUT", `${path}/budget`, { unlimited: true });
	}
}

async function assignModels(api: Api, config: Config, modelId: number): Promise<void> {
	for (const purpose of ["PRACTICE_REVIEW", "CONVERSATION"]) {
		await api("PUT", `/workspaces/${config.workspaceSlug}/model-assignments/${purpose}`, {
			workspaceModelId: modelId,
			enabled: true,
			// Hephaestus stops an answer after 300 seconds (ModelAssignmentLimits.MAX_CONVERSATION_TURN_SECONDS).
			timeoutSeconds: purpose === "CONVERSATION" ? 300 : 1200,
		});
	}
	const assignments = array(
		await api("GET", `/workspaces/${config.workspaceSlug}/model-assignments`),
		"model assignments",
	);
	if (assignments.filter((assignment) => assignment.ready === true).length !== 2) {
		throw new Error("both model purposes must be ready");
	}
}

export async function definePractices(
	api: Api,
	config: Pick<Config, "workspaceSlug">,
): Promise<void> {
	const needs = [
		{ source: "scm.pull-request.core", need: "REQUIRED" },
		{ source: "scm.pull-request.diff", need: "REQUIRED" },
		{ source: "scm.pull-request.comments", need: "REQUIRED" },
	];
	const definitions = [
		{
			slug: "submit-reviewable-work",
			name: "Submit reviewable work",
			events: [
				"scm.pull_request.opened",
				"scm.pull_request.ready",
				"scm.pull_request.synchronized",
			],
			criteria:
				"The MR is appropriately scoped, has a clear description, passes CI, and is not a draft dump. Flag oversized or unfocused MRs and missing descriptions.",
		},
		{
			slug: "act-on-feedback",
			name: "Act on feedback",
			events: ["scm.pull_request.synchronized"],
			criteria:
				"After reviewers leave comments, the author addresses them with follow-up commits or replies rather than ignoring or force-resolving them.",
		},
		{
			slug: "plan-and-scope-issues",
			name: "Plan & scope issues",
			events: ["scm.pull_request.opened"],
			criteria:
				"The MR references a well-defined, properly scoped issue and stays within that scope. Flag MRs with no linked issue or scope creep.",
		},
	];
	const existingPractices = array(
		await api("GET", `/workspaces/${config.workspaceSlug}/practices`),
		"practices",
	);
	for (const practice of existingPractices) {
		await api(
			"PATCH",
			`/workspaces/${config.workspaceSlug}/practices/${textField(practice, "slug", "practice")}/feedback-mode`,
			{ feedbackMode: "OFF" },
		);
	}
	for (const entry of definitions) {
		const definition = {
			name: entry.name,
			reviewOn: { events: entry.events, state: {} },
			appliesWhen: null,
			about: "AUTHOR",
			reads: { sources: needs },
			reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
			criteria: entry.criteria,
			script: null,
			lineNotes: false,
			guidance: {
				whyItMatters: null,
				whatGoodLooksLike: null,
				goingWell: null,
				visual: null,
				guide: null,
			},
		};
		const existing = existingPractices.find((practice) => practice.slug === entry.slug);
		await (existing === undefined
			? api("POST", `/workspaces/${config.workspaceSlug}/practices`, {
					slug: entry.slug,
					kind: "scm.pull_request",
					definition,
					groupSlug: null,
					position: null,
				})
			: api("PATCH", `/workspaces/${config.workspaceSlug}/practices/${entry.slug}`, {
					definition,
					expectedVersionId: textField(
						object(existing.currentVersion, "practice.currentVersion"),
						"id",
						"practice.currentVersion",
					),
				}));
		await api(
			"PATCH",
			`/workspaces/${config.workspaceSlug}/practices/${entry.slug}/feedback-mode`,
			{ feedbackMode: "AUTOMATIC" },
		);
	}
}

async function activeConnection(
	api: Api,
	config: Pick<Config, "provider" | "workspaceSlug">,
): Promise<string> {
	const path = `/workspaces/${config.workspaceSlug}/connections`;
	const connection = array(await api("GET", path), "connections").find(
		(entry) => entry.kind === config.provider.toUpperCase() && entry.state === "ACTIVE",
	);
	if (!connection) {
		throw new Error(`the workspace has no active ${config.provider} connection`);
	}
	return `${path}/${idField(connection, "connection")}`;
}

export async function replaceScmToken(
	api: Api,
	config: Pick<Config, "pat" | "provider" | "workspaceSlug">,
): Promise<void> {
	if (config.provider === "github") {
		return;
	}
	await api("PUT", `${await activeConnection(api, config)}/token`, { token: config.pat });
}

/** Includes the target in the connection. A paused project is included again. */
export async function includeTarget(
	api: Api,
	config: Pick<Config, "provider" | "workspaceSlug">,
	target: TargetRepository,
): Promise<void> {
	const connection = await activeConnection(api, config);
	const places = config.provider === "github" ? "repositories" : "projects";
	const list = object(await api("GET", `${connection}/${places}`), places);
	const included = array(list[places], places).some(
		(place) => place.nativeId === target.nativeId && place.state !== "paused",
	);
	if (included) {
		return;
	}
	if (config.provider === "github") {
		throw new Error("Allow the repository in the GitHub App installation and wait for sync.");
	}
	const answer = object(
		await api("POST", `${connection}/${places}`, { projects: [target] }),
		places,
	);
	const refusal = array(answer.results, places)[0]?.refusal;
	if (typeof refusal === "string") {
		throw new Error(`Hephaestus did not include the target project: ${refusal}`);
	}
}

async function selectPullRequest(
	database: Client,
	config: Config,
	workspaceId: number,
): Promise<number | undefined> {
	const parameters: unknown[] = [workspaceId];
	const path = config.provider === "github" ? "name_with_owner" : "path_with_namespace";
	let pullRequestScope =
		config.provider === "github"
			? "FROM github.pull_request i JOIN github.repository r ON r.id=i.repository_id JOIN github.connected_repository c ON c.workspace_id=$1 AND c.native_id=r.native_id AND c.provider_id=r.provider_id WHERE i.deleted_at IS NULL"
			: "FROM gitlab.merge_request i JOIN gitlab.project r ON r.id=i.project_id JOIN gitlab.connected_project c ON c.workspace_id=$1 AND c.native_id=r.native_id AND c.provider_id=r.provider_id WHERE i.deleted_at IS NULL";
	if (config.repository !== undefined) {
		parameters.push(config.repository);
		pullRequestScope += ` AND lower(r.${path})=lower($${parameters.length})`;
	}
	if (config.pullRequestId === undefined) {
		const result = await database.query<{ id: number }>(
			`SELECT i.id ${pullRequestScope} ORDER BY i.updated_at DESC NULLS LAST, i.id DESC LIMIT 1`,
			parameters,
		);
		return result.rows[0]?.id;
	}
	parameters.push(config.pullRequestId);
	const result = await database.query<{ exists: boolean }>(
		`SELECT EXISTS (SELECT 1 ${pullRequestScope} AND i.id=$${parameters.length}) AS exists`,
		parameters,
	);
	if (result.rows[0]?.exists !== true) {
		throw new Error("E2E_PR_ID is not a pull request monitored by the target workspace");
	}
	return config.pullRequestId;
}

async function main(): Promise<void> {
	// The local stack's database settings live in `server/.env`; the shell overrides them.
	const databaseEnv = await readEnvFile(fileURLToPath(new URL("../server/.env", import.meta.url)));
	const config = loadConfig({ ...databaseEnv, ...process.env }, process.argv.slice(2));
	await assertModelListed(config);
	let jwt = await login(config);
	const api: Api = async (method, path, body, headers) =>
		jsonRequest(
			`${config.appUrl}/api${path}`,
			{
				method,
				headers: {
					authorization: `Bearer ${jwt}`,
					...(body === undefined ? {} : { "content-type": "application/json" }),
					...headers,
				},
				body: body === undefined ? undefined : JSON.stringify(body),
			},
			path,
		);
	await completeTransparencyNotice(api);
	const accountId = idField(object(await api("GET", "/user"), "user"), "user");
	const scm = await resolveScmIdentity(config);
	const database = new Client({
		connectionString: config.databaseUrl,
		connectionTimeoutMillis: 5000,
	});
	await database.connect();
	try {
		await seedIdentity(database, config, accountId, scm);
		jwt = await login(config);
		const workspace = await ensureWorkspace(
			api,
			config,
			config.accountLogin ?? scm.scmLogin,
			scm.scmOrigin,
		);
		const workspaceId = idField(workspace, "workspace");
		await replaceScmToken(api, config);
		await database.query(
			"INSERT INTO membership (workspace_id, account_id, role, hidden, joined_at) VALUES ($1,$2,'ADMIN',false,now()) ON CONFLICT (workspace_id,account_id) DO UPDATE SET left_at=NULL,role=CASE WHEN membership.role='OWNER' THEN 'OWNER' ELSE 'ADMIN' END",
			[workspaceId, accountId],
		);
		await api("PATCH", `/workspaces/${config.workspaceSlug}/features`, {
			practicesEnabled: true,
			practiceReviewEventEnabled: true,
			practiceReviewRequestEnabled: true,
		});
		const modelId = await configureLlm(api, config);
		await ensureProviderBudget(api, config.workspaceSlug);
		await assignModels(api, config, modelId);
		await definePractices(api, config);
		if (scm.target !== undefined) {
			await includeTarget(api, config, scm.target);
		}
		const selectedPullRequestId = await selectPullRequest(database, config, workspaceId);
		console.log(
			`✓ E2E ready. Workspace ${config.workspaceSlug} (id ${workspaceId}) is configured${selectedPullRequestId === undefined ? "" : ` for PR ${selectedPullRequestId}`}.`,
		);
	} catch (error) {
		await database.query("ROLLBACK").catch(() => undefined);
		throw error;
	} finally {
		await database.end();
	}
}

if (import.meta.main) {
	await main();
}
