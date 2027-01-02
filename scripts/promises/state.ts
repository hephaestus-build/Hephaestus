/**
 * THE PART THAT A REWRITE OF THE SERVER REPLACES. Everything else in this tree reaches the server only from outside.
 *
 * It writes the states that no request can prepare: a team workspace with members and synchronized work, and the output
 * of a finished practice review, which a sandbox and a model make. It also searches the database for a text, because a
 * copy that no answer shows is still a copy. `pg` reads the address and the administrator from the
 * `PG*` variables.
 */
import { createCipheriv, createHash, createHmac, randomBytes, randomUUID } from "node:crypto";

import { Client } from "pg";

import type { Person } from "./server.ts";
import { placesInSessions } from "./session-store.ts";

/** The schemas with tables of the application: `public`, and one for each tool. An extension and the operator own the others. */
const OWN_SCHEMAS = String.raw`(SELECT oid FROM pg_namespace WHERE nspname NOT LIKE 'pg\_%' AND nspname NOT IN ('information_schema', 'partman', 'monitoring', 'diagnosis', 'lifecycle_private'))`;

type Query = (text: string, values?: readonly unknown[]) => Promise<Record<string, unknown>[]>;

const connected = async <T>(work: (query: Query) => Promise<T>): Promise<T> => {
	const client = new Client();
	await client.connect();
	try {
		return await work(async (text, values = []) => {
			const { rows } = await client.query<Record<string, unknown>>(text, [...values]);
			return rows;
		});
	} finally {
		await client.end();
	}
};

const query: Query = async (text, values) => connected(async (ask) => ask(text, values));

/** Runs the statements of `work` in one transaction. The end of the connection takes back what a failure left open. */
const together = async <T>(work: (query: Query) => Promise<T>): Promise<T> =>
	connected(async (ask) => {
		await ask("BEGIN");
		const done = await work(ask);
		await ask("COMMIT");
		return done;
	});

/** Runs one INSERT and returns the id that the database gave. */
async function insert(text: string, values: readonly unknown[]): Promise<string> {
	const [row] = await query(`${text} RETURNING id`, values);
	return String(row?.id);
}

/** Hold the write of a skipped setup page open until the other request answers. */
export async function whileSkippingTheSetup<T>(
	workspace: TeamWorkspace,
	person: Person,
	send: () => Promise<T>,
): Promise<T> {
	const account = await accountOf(person);
	return together(async (ask) => {
		const rows = await ask(
			`UPDATE membership SET onboarding_seen_revision = 1
			WHERE workspace_id = $1 AND account_id = $2 AND left_at IS NULL RETURNING account_id`,
			[workspace.id, account],
		);
		if (rows.length !== 1) {
			throw new Error("The member could not skip the setup");
		}
		return send();
	});
}

/** The person now works in the workspace. */
export async function join(
	workspace: Pick<TeamWorkspace, "id">,
	person: Person,
	role: "OWNER" | "ADMIN" | "MEMBER",
): Promise<void> {
	await query(
		"INSERT INTO membership (organization_id, workspace_id, account_id, role, role_source) VALUES ((SELECT organization_id FROM workspace WHERE id=$1), $1, $2, $3, 'PERSON')",
		[workspace.id, await accountOf(person), role],
	);
}

/** The person's account id. */
export async function accountOf(person: Person): Promise<string> {
	const [row] = await query("SELECT id FROM account WHERE primary_email = $1", [person.email]);
	if (row === undefined) {
		throw new Error(`no account of ${person.name}`);
	}
	return String(row.id);
}

/** How many calls of a model for a conversation with a person the server has allowed in the workspace. */
export async function callsIn(workspace: Pick<TeamWorkspace, "id">): Promise<number> {
	const [row] = await query(
		"SELECT count(*) AS calls FROM llm_usage_event WHERE workspace_id = $1 AND source_type = 'CONVERSATION_TURN' AND runtime_attempt->>'role' = 'personal'",
		[workspace.id],
	);
	return Number(row?.calls);
}

/**
 * Where the texts stand in what the server stores, as `name: schema.table.column`, each with its number of rows. It looks at every
 * column of every table, and at every row of the durable sessions. In text it takes capital and small letters as the same, and in bytes it finds the text only as
 * it is written here. A text of digits is an ID, so it does not count as a part of a longer number. It does not find a
 * text that is encrypted or compressed.
 */
export async function places(
	texts: Readonly<Record<string, string>>,
): Promise<Map<string, number>> {
	const tables = await query(
		`SELECT format('%I.%I', schemaname, tablename) AS name FROM pg_tables
		WHERE schemaname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1`,
	);
	const patterns = Object.values(texts).map((text) => {
		const bytes = Buffer.from(text).toString("hex");
		// The bytes of the ten digits are 30 to 39.
		return /^\d+$/u.test(text)
			? `(?<!\\d)${text}(?!\\d)|(?<!3\\d)${bytes}(?!3\\d)`
			: `${text.replaceAll(/[.*+?^${}()|[\]\\]/gu, String.raw`\$&`)}|${bytes}`;
	});
	const search = tables
		.map(
			({
				name,
			}) => `SELECT '${String(name)}' AS place, field.key, text.name, count(*) AS rows FROM ${String(name)} AS record
				CROSS JOIN LATERAL jsonb_each_text(to_jsonb(record)) AS field
				JOIN unnest($1::text[], $2::text[]) AS text(name, pattern) ON field.value ~* text.pattern
				GROUP BY 1, 2, 3`,
		)
		.join(" UNION ALL ");
	const found = await query(`${search} ORDER BY 1, 2, 3`, [Object.keys(texts), patterns]);
	return new Map([
		...found.map(({ place, key, name, rows }): [string, number] => [
			`${String(name)}: ${String(place)}.${String(key)}`,
			Number(rows),
		]),
		...placesInSessions(texts),
	]);
}

/** The places of the texts, without the number of rows. */
export async function stored(texts: Readonly<Record<string, string>>): Promise<string[]> {
	const found = await places(texts);
	return [...found.keys()];
}

export interface TeamWorkspace {
	id: string;
	slug: string;
	connectionId: string;
	repositoryId: string;
	/** The id of the project in the lists of its tool. */
	projectRow: string;
	/** The path of the project at the provider, and its id there. */
	project: string;
	projectId: string;
	serverId: string;
	/** The members as the provider knows them. */
	people: { id: string; username: string }[];
}

/** Select one import, including its parent in the same workspace and connection. */
async function selectItem(
	workspace: Pick<TeamWorkspace, "id" | "connectionId" | "serverId">,
	kind: "gitlab.project" | "gitlab.merge_request",
	nativeId: string,
	parent: string | null = null,
) {
	const [selected] = await query(
		`WITH selected AS (
            INSERT INTO item (workspace_id, kind, server_id, source_tool, native_id)
            VALUES ($1, $2, $3, 'GITLAB', $4)
            RETURNING workspace_id, id, source_tool, server_id
        )
        INSERT INTO item_connection (workspace_id, item_id, connection_id, source_tool, server_id, parent_item_id)
        SELECT workspace_id, id, $5, source_tool, server_id, $6 FROM selected
        RETURNING item_id`,
		[workspace.id, kind, workspace.serverId, nativeId, workspace.connectionId, parent],
	);
	if (!selected) {
		throw new Error("No selected import");
	}
	return String(selected.item_id);
}

/** The server of this tool at `address`, which all workspaces of the organization share. */
async function serverOf(workspaceId: string, type: "GITHUB" | "GITLAB", address: string) {
	await query(
		`INSERT INTO integration_server (organization_id, type, server_url, created_at)
		SELECT organization_id, $3, $1, now() FROM workspace WHERE id = $2
		ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING`,
		[address, workspaceId, type],
	);
	const [server] = await query(
		`SELECT id FROM integration_server WHERE type = $3 AND server_url = $1 AND workspace_id IS NULL
			AND organization_id = (SELECT organization_id FROM workspace WHERE id = $2)`,
		[address, workspaceId, type],
	);
	return String(server?.id);
}

/** An active workspace that follows one GitLab project, with these people in it. */
export async function teamWorkspace(
	gitlab: string,
	members: readonly { person: Person; role: "OWNER" | "ADMIN" | "MEMBER" }[],
): Promise<TeamWorkspace> {
	const slug = `p-${randomUUID().slice(0, 12)}`;
	const id = await insert(
		`INSERT INTO workspace (organization_id, account_login, account_type, created_at, display_name, slug,
			status, practices_enabled, practice_review_event_enabled, practice_review_request_enabled)
		VALUES ((SELECT id FROM organization WHERE first_organization), $1::text, 'ORG', now(), $1::text, $1::text, 'ACTIVE', true, true, true)`,
		[slug],
	);
	await query("INSERT INTO review_settings (workspace_id, version) VALUES ($1, 0)", [id]);
	const native = String(100_000_000 + Number(id));
	const serverId = await serverOf(id, "GITLAB", gitlab);
	const connectionId = await insert(
		`INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin,
			gitlab_group_id, root_native_id, root_path, root_type, config, created_at, updated_at, version, server_id)
		VALUES ($1, 'GITLAB', $2::text || ':', 'ACTIVE', $2::text, $2::text, $3, $3, $4, 'ORG', '{"mode":"GITLAB"}'::jsonb, now(), now(), 0, $5)`,
		[id, gitlab, native, slug, serverId],
	);
	await query(
		"INSERT INTO mentoring_connection (connection_id, workspace_id, shared_enabled) VALUES ($1, $2, true)",
		[connectionId, id],
	);
	const group = await insert(
		`INSERT INTO gitlab."group" (workspace_id, connection_id, full_path, name, web_url, native_id, server_id, created_at, updated_at)
		VALUES ($5, $6, $1::text, $1::text, $2, $3, $4, now(), now())`,
		[slug, `${gitlab}/${slug}`, native, serverId, id, connectionId],
	);
	await query(
		"INSERT INTO gitlab.workspace_group (workspace_id, connection_id, group_id) VALUES ($1, $2, $3)",
		[id, connectionId, group],
	);
	await query("UPDATE connection SET sets_roles = true WHERE id = $1", [connectionId]);
	const project = `${slug}/project`;
	const mirrored = await insert(
		`INSERT INTO gitlab.project (created_at, updated_at, web_url, archived, name, path_with_namespace, visibility,
			native_id, server_id, group_id, issues_access, merge_requests_access, repository_access, feature_access_read_at)
		VALUES (now(), now(), $1, false, 'project', $2, 'PRIVATE', $3, $4, $5, 'ENABLED', 'ENABLED', 'ENABLED', now())`,
		[`${gitlab}/${project}`, project, native, serverId, group],
	);
	await query(
		`INSERT INTO gitlab.connected_project (path_with_namespace, workspace_id, connection_id, server_id, native_id, generated_paths)
		VALUES ($1, $2, $3, $4, $5, '{}')`,
		[project, id, connectionId, serverId, native],
	);
	const repositoryId = await selectItem({ id, connectionId, serverId }, "gitlab.project", native);
	const people: TeamWorkspace["people"] = [];
	for (const { person, role } of members) {
		await join({ id }, person, role);
		people.push(await linkedAccount(serverId, person));
	}
	await listedReaders({ id, people });
	return {
		id,
		slug,
		connectionId,
		repositoryId,
		projectRow: mirrored,
		project,
		projectId: native,
		serverId,
		people,
	};
}

/** The account at the provider that the person linked. */
async function linkedAccount(serverId: string, person: Person) {
	const account = await accountOf(person);
	const id = String(200_000_000 + Number(account));
	await query(
		`INSERT INTO provider_user (provider_user_key, server_id, login, name, type, avatar_url, html_url, created_at, updated_at)
		SELECT $1, p.id, $3::text, $3::text, 'USER', '', p.server_url || '/' || $3::text, now(), now()
		FROM integration_server p WHERE p.id = $2`,
		[id, serverId, person.name],
	);
	await query(
		`INSERT INTO identity (organization_id, account_id, server_id, provider_user_key, linked_via, linked_at)
		VALUES ((SELECT organization_id FROM account WHERE id=$1), $1, $2, $3, 'SIGN_IN', now())`,
		[account, serverId, id],
	);
	return { id, username: person.name };
}

/**
 * The person joins each of `workspaces`, and reads its project at the provider. A person who is in another workspace has a
 * linked account already.
 */
export async function joinWithAccess(
	workspaces: readonly TeamWorkspace[],
	person: Person,
	role: "OWNER" | "ADMIN" | "MEMBER",
): Promise<void> {
	for (const workspace of workspaces) {
		const [known] = await query(
			"SELECT provider_user_key FROM identity WHERE account_id = $1 AND server_id = $2",
			[await accountOf(person), workspace.serverId],
		);
		const account =
			known === undefined
				? await linkedAccount(workspace.serverId, person)
				: { id: String(known.provider_user_key), username: person.name };
		await join(workspace, person, role);
		await listedReaders({ id: workspace.id, people: [account] });
	}
}

/** A channel that Hephaestus reads in the connected Slack workspace `team`. */
export async function slackChannel(
	workspace: Pick<TeamWorkspace, "id">,
	team: string,
): Promise<{ connection: string; channel: string }> {
	const channel = `C${randomUUID().replaceAll("-", "").slice(0, 10).toUpperCase()}`;
	const [row] = await query(
		`INSERT INTO slack.channel (workspace_id, connection_id, server_id, slack_team_id, slack_channel_id, channel_name,
			consent_state, created_at)
		SELECT workspace_id, connection_id, server_id, $2::text, $3, 'plans', 'ACTIVE', now() FROM active_connection
		WHERE workspace_id = $1 AND kind = 'SLACK' AND provider_team_id = $2::text
		RETURNING connection_id`,
		[workspace.id, team, channel],
	);
	if (row === undefined) {
		throw new Error("the workspace has no Slack connection");
	}
	await query(
		`INSERT INTO slack.channel_consent_event (workspace_id, slack_channel_id, to_state, created_at)
		VALUES ($1, $2, 'ACTIVE', now())`,
		[workspace.id, channel],
	);
	return { connection: String(row.connection_id), channel };
}

/**
 * The stand-in does not run a full sync. Restore its fixed set of readers after a token change,
 * whether the connection kept the first list or discarded it.
 */
export async function listedReaders({
	id,
	people,
}: Pick<TeamWorkspace, "id" | "people">): Promise<void> {
	await query(
		`UPDATE gitlab.connected_project m SET visibility_class = 'RESTRICTED', proof_state = 'PROVEN',
			proof_reason = 'READERS_LISTED', readers_synced_at = now(),
			proof_connection_id = source.connection_id, proof_access_generation = source.repository_access_generation
		FROM active_connection source WHERE source.workspace_id = m.workspace_id
			AND source.connection_id = m.connection_id AND source.server_id = m.server_id AND m.workspace_id = $1`,
		[id],
	);
	await query(
		`INSERT INTO gitlab.project_access (workspace_id, connected_project_id, server_id, reader_native_id)
		SELECT m.workspace_id, m.id, source.server_id, reader
		FROM gitlab.connected_project m JOIN active_connection source USING (workspace_id, connection_id, server_id)
			CROSS JOIN unnest($2::bigint[]) AS reader
		WHERE m.workspace_id = $1
		ON CONFLICT DO NOTHING`,
		[id, people.map((reader) => reader.id)],
	);
}

/** A second project on the same connection. The workspace stopped its monitor and kept the indexed work. */
export async function stoppedProject(workspace: TeamWorkspace): Promise<void> {
	const native = String(500_000_000 + Number(workspace.id));
	await query(
		`WITH project AS (
			INSERT INTO gitlab.project (created_at, updated_at, web_url, archived, name, path_with_namespace, visibility,
				native_id, server_id, group_id)
			SELECT now(), now(), r.web_url || '-stopped', false, 'project-stopped', r.path_with_namespace || '-stopped',
				'PRIVATE', $1::bigint, r.server_id, r.group_id
			FROM gitlab.project r WHERE r.id = $3
            RETURNING native_id, server_id
        )
        INSERT INTO gitlab.stopped_project (workspace_id, connection_id, server_id, native_id, receipt)
		SELECT $2, $4, server_id, native_id, gen_random_uuid() FROM project`,
		[native, workspace.id, workspace.projectRow, workspace.connectionId],
	);
	await selectItem(workspace, "gitlab.project", native);
}

/**
 * The messages of one kind that the workspace has, in every state.
 * `tried` says that a try has ended. A message that waits after its write began stays EXECUTING, and only its next time
 * tells it from a running try.
 */
export async function sendsOf(
	workspace: Pick<TeamWorkspace, "id">,
	message: "SLACK_NOTICE",
): Promise<{ state: string; tried: boolean }[]> {
	const sends = await query(
		`SELECT state, lease_epoch > 0 AND (state <> 'EXECUTING' OR next_attempt_at > updated_at) AS tried
			FROM agent_action WHERE workspace_id = $1 AND concat_ws(' ', kind, operation) = $2`,
		[workspace.id, message],
	);
	return sends.map(({ state, tried }) => ({ state: String(state), tried: tried === true }));
}

/** Lets the time pass that the messages of the workspace wait for: until the next try, or the end of a lost one. */
export async function waitIsOver(workspace: Pick<TeamWorkspace, "id">): Promise<void> {
	await query(
		`UPDATE agent_action SET next_attempt_at = now(),
			leased_until = CASE WHEN leased_until IS NOT NULL THEN now() END
		WHERE workspace_id = $1 AND state IN ('ADMITTED', 'EXECUTING')`,
		[workspace.id],
	);
}

/** As `waitIsOver`, but it leaves alone a try that runs now. So a test can call it until a send has ended. */
export async function nextTryIsNow(workspace: Pick<TeamWorkspace, "id">): Promise<void> {
	await query(
		`UPDATE agent_action SET next_attempt_at = now()
		WHERE workspace_id = $1 AND state IN ('ADMITTED', 'EXECUTING') AND next_attempt_at > now() + interval '5 seconds'`,
		[workspace.id],
	);
}

/**
 * Backs up the rows of the workspace. The returned function puts them back, as a restore of the database does. Tables
 * without a workspace keep their rows.
 */
export async function backUp(workspace: Pick<TeamWorkspace, "id">): Promise<() => Promise<void>> {
	const tables = await query(
		`SELECT c.oid::regclass::text AS name,
			string_agg(quote_ident(a.attname), ', ') FILTER (WHERE a.attgenerated = '') AS columns
		FROM pg_class c JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
		WHERE c.relkind IN ('r', 'p') AND NOT c.relispartition AND c.relnamespace IN ${OWN_SCHEMAS}
		GROUP BY c.oid HAVING bool_or(a.attname = 'workspace_id')`,
	);
	// The rows stay text, because a number of JavaScript cannot hold every number of the database.
	const rows = await query(
		tables
			.map(
				({ name }) =>
					`SELECT '${String(name)}' AS name, jsonb_agg(r)::text AS rows FROM ${String(name)} r WHERE workspace_id = $1`,
			)
			.join(" UNION ALL "),
		[workspace.id],
	);
	return async () => {
		const client = new Client();
		await client.connect();
		try {
			await client.query("BEGIN");
			// A restore writes rows without the triggers and the foreign keys.
			await client.query("SET LOCAL session_replication_role = replica");
			for (const { name, columns } of tables) {
				await client.query(`DELETE FROM ${String(name)} WHERE workspace_id = $1`, [workspace.id]);
				const backup = rows.find((row) => row.name === name)?.rows;
				if (typeof backup === "string") {
					await client.query(
						`INSERT INTO ${String(name)} (${String(columns)}) OVERRIDING SYSTEM VALUE
						SELECT ${String(columns)} FROM jsonb_populate_recordset(NULL::${String(name)}, $1::jsonb)`,
						[backup],
					);
				}
			}
			await client.query("COMMIT");
		} finally {
			await client.end();
		}
	};
}

/**
 * A restore of long ago has ended, so an instance admin can hold all messages again. No message of another test waits,
 * because the check of one would ask for a merge request that is gone.
 */
export async function restoredLongAgo(): Promise<void> {
	await query("DELETE FROM agent_action WHERE state IN ('ADMITTED', 'EXECUTING')");
	await query(
		`INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
		VALUES (1, '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', '{}'::jsonb)`,
	);
}

/** Nothing was ever restored. */
export async function neverRestored(): Promise<void> {
	await query("DELETE FROM restore_barrier");
}

/** GitLab refused the webhook of the workspace before, so a new token makes the server ask for it again. */
export async function missesItsWebhook(workspace: TeamWorkspace): Promise<void> {
	await query(
		`UPDATE connection SET problems_revision = 1, problems =
			'{"WEBHOOK_UNAVAILABLE":{"since":"2026-01-01T00:00:00Z","revision":1,"projectIds":[],"announced":true}}'::jsonb
		WHERE id = $1`,
		[workspace.connectionId],
	);
}

/** An old token connection. A reconnect must find this exact row before it can check a token. */
export async function disconnectedGitHub(workspace: TeamWorkspace): Promise<string> {
	return insert(
		`INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin,
			config, created_at, updated_at, version)
		VALUES ($1, 'GITHUB', gen_random_uuid()::text, 'DISCONNECTED', 'https://github.com', 'https://github.com',
			'{"mode":"GITHUB_PAT"}'::jsonb, now(), now(), 0)`,
		[workspace.id],
	);
}

/** The workspace now gets its work through this installation of the GitHub App, not from GitLab. */
export async function useGitHubApp(workspace: TeamWorkspace, installation: number): Promise<void> {
	await query("UPDATE connection SET state = 'DISCONNECTED' WHERE id = $1", [
		workspace.connectionId,
	]);
	const serverId = await serverOf(workspace.id, "GITHUB", "https://github.com");
	await query(
		`INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin,
			github_app_id, github_installation_id, config, created_at, updated_at, version, server_id)
		VALUES ($1, 'GITHUB', $2::bigint::text, 'ACTIVE', 'https://github.com', 'https://github.com',
			1, $2::bigint, '{"mode":"GITHUB_APP"}'::jsonb, now(), now(), 0, $3)`,
		[workspace.id, installation, serverId],
	);
}

export interface ReviewTexts {
	/** What the review found about the developer: the result and its problem. */
	result: string;
}

export interface MergeRequest {
	itemId: string;
	/** Its id, number and head commit at the provider. */
	provider: { id: string; number: number; head: string };
	userId: string;
}

/**
 * An open merge request of `developer` in the workspace's project. The last sync read its whole discussion, which has no
 * comment, so a capture asks GitLab for nothing.
 */
export async function openMergeRequest(
	workspace: TeamWorkspace,
	developer: Person,
	number = 4,
): Promise<MergeRequest> {
	const [author] = await query("SELECT id FROM provider_user WHERE server_id = $1 AND login = $2", [
		workspace.serverId,
		developer.name,
	]);
	const native = String((number - 1) * 100_000_000 + Number(workspace.id));
	const [base, head] = [commit(), commit()];
	await query(
		`INSERT INTO gitlab.merge_request (created_at, updated_at, user_notes_count, web_url, iid, state, title, draft,
			commits, additions, deletions, changed_files, target_branch, base_sha, source_branch, head_sha, author_id,
			project_id, native_id, server_id, discussions_read_whole, discussions_unstored_notes)
		SELECT now(), now(), 0, r.web_url || '/-/merge_requests/' || $1::int, $1::int, 'opened', 'Add the login screen',
			false, 1, 12, 3, 1, 'main', $2, 'login', $3, $4, r.id, $5, r.server_id, true, 'NONE'
		FROM gitlab.project r WHERE r.id = $6`,
		[number, base, head, author?.id, native, workspace.projectRow],
	);
	const itemId = await selectItem(
		workspace,
		"gitlab.merge_request",
		native,
		workspace.repositoryId,
	);
	return {
		itemId,
		provider: { id: native, number, head },
		userId: String(author?.id),
	};
}

export interface FinishedReview {
	resultId: string;
	problemId: string;
	/** The finding of the result. The developer answers the feedback by this id, and the staff reads it by this id. */
	feedbackId: string;
}

/**
 * The result of a review that is not met, with its one problem, both with the text `summary`.
 *
 * The server starts and ends the runs of these reviews by itself. It takes the lock of the review for each write to a
 * run, and it writes nothing to a run that has ended. So this ends the run and writes the result under that lock: the
 * server is done with the review before it, or leaves the review alone after it.
 */
async function endReview(
	reviewId: string,
	{
		person,
		source,
		summary,
		board,
	}: {
		person: string | null;
		source: string;
		summary: string;
		board?: { version: string; text: string };
	},
): Promise<{ resultId: string; problemId: string }> {
	const resultId = randomUUID();
	const problemId = randomUUID();
	const quote = board?.text ?? "A comment on the change";
	await together(async (ask) => {
		await ask("SELECT FROM review WHERE id = $1 FOR UPDATE", [reviewId]);
		// The server can have ended the review already, without a result, because the stand-in for the model answers no
		// review. A trigger keeps the status of an ended review, so only these two statements run without the triggers.
		await ask("SET LOCAL session_replication_role = replica");
		await ask(
			"UPDATE review SET status = 'COMPLETE', stop_reason = NULL, completed_at = now() WHERE id = $1",
			[reviewId],
		);
		// Only a trial names practices. A result and its feedback still need one, so the review gets one of the workspace.
		await ask(
			`WITH named AS (
				INSERT INTO review_practice (review_id, workspace_id, practice_id, practice_version_id)
				SELECT r.id, r.workspace_id, p.id, p.current_version_id FROM review r
				CROSS JOIN LATERAL (SELECT id, current_version_id FROM learning_entry WHERE workspace_id = r.workspace_id
					AND type = 'PRACTICE' AND state = 'ACTIVE' ORDER BY id LIMIT 1) p
				WHERE r.id = $1 AND NOT EXISTS (SELECT FROM review_practice WHERE review_id = $1)
				RETURNING review_id, practice_id
			)
			INSERT INTO review_item (workspace_id, review_id, practice_id, item_id, item_version, item_kind)
			SELECT r.workspace_id, r.id, named.practice_id, r.item_id, r.item_version, r.item_kind
			FROM named JOIN review r ON r.id = named.review_id`,
			[reviewId],
		);
		await ask("SET LOCAL session_replication_role = origin");
		await ask("UPDATE review_practice SET status = 'DONE', reason = NULL WHERE review_id = $1", [
			reviewId,
		]);
		// One statement, because a result that is not met needs its problem when the transaction ends.
		await ask(
			`WITH found AS (
				INSERT INTO review_check (id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_kind, revision,
					about_account_id, about_role, outcome, summary, explanation, source_kinds, recorded_at)
				SELECT $1::uuid, r.workspace_id, r.id, p.practice_id, p.practice_version_id, r.item_id, r.item_kind, r.item_version,
					$3::bigint, CASE WHEN $3::bigint IS NOT NULL THEN 'AUTHOR' END, 'NOT_MET', $4::text, $4::text,
					ARRAY[$7::text], now()
				FROM review r JOIN review_practice p ON p.review_id = r.id WHERE r.id = $2
				RETURNING id, workspace_id, item_id, practice_id, revision, about_account_id, about_role
			), subject AS (
				INSERT INTO problem (id, workspace_id, item_id, practice_id, about_account_id, about_role, key)
				SELECT $6::uuid, workspace_id, item_id, practice_id, about_account_id, about_role, 'no-reason' FROM found
			), seen AS (
				INSERT INTO finding (id, check_id, problem_id, workspace_id, position, severity, statement, explanation, basis)
				SELECT gen_random_uuid(), id, $6::uuid, workspace_id, 0, 'MAJOR', $4::text, $4::text,
					'{"type":"duty","criterionQuote":"Explain why.","event":0,"explanation":"The change has no reason."}'::jsonb
				FROM found RETURNING id
			), stated AS (
				INSERT INTO reviews.finding (id, workspace_id, item_id, kind)
				SELECT $6::uuid, workspace_id, item_id, 'NEGATIVE' FROM found
			), worded AS (
				INSERT INTO reviews.finding_version (id, workspace_id, finding_id, kind, number, review_id, item_version, state,
					statement, severity, explanation)
				SELECT seen.id, workspace_id, $6::uuid, 'NEGATIVE', 1, $2::uuid, revision, 'ACTIVE', $4::text, 'MAJOR', $4::text
				FROM found CROSS JOIN seen
			), shown AS (
				INSERT INTO reviews.evidence (id, workspace_id, finding_version_id, ordinal, kind, item_id, version, quote, quoted)
				SELECT gen_random_uuid(), workspace_id, seen.id, 0, 'LOCATION', item_id, coalesce($9::text, revision), $5::text, true
				FROM found CROSS JOIN seen
			)
			INSERT INTO evidence (id, workspace_id, check_id, problem_id, ordinal, use, item_id, revision, source, source_path,
				path, part_type, part_native_id, part_scope, part_label, from_pos, to_pos, quote, digest, source_digest)
			SELECT gen_random_uuid(), workspace_id, id, CASE q WHEN 1 THEN $6::uuid END, q, 'CLAIM', item_id,
				coalesce($9::text, revision), $7::text,
				CASE WHEN $9::text IS NULL THEN 'work/change/general_comments.json' ELSE 'context/snapshot/main.txt' END,
				CASE WHEN $9::text IS NOT NULL THEN 'context/snapshot/main.txt' END,
				CASE WHEN $9::text IS NOT NULL THEN 'sticky' END, CASE WHEN $9::text IS NOT NULL THEN '1:2' END,
				CASE WHEN $9::text IS NOT NULL THEN 'main' END, CASE WHEN $9::text IS NOT NULL THEN $5::text END,
				1, 1, $5::text, $8::text, $8::text
			FROM found, generate_series(0, 1) q`,
			[
				resultId,
				reviewId,
				person,
				summary,
				quote,
				problemId,
				source,
				sha256(quote),
				board?.version ?? null,
			],
		);
		await ask(
			`UPDATE review_item SET state = 'JUDGED', reason = NULL, attempted_at = now(),
				detail = coalesce(detail, '{}'::jsonb)
					|| '{"custody":{"complete":true,"copiedIdentities":[],"repositoryIds":[],"sourceJobIds":[]}}'::jsonb
			WHERE review_id = $1`,
			[reviewId],
		);
		const workflow = JSON.stringify({ id: "1", workflow: "default", digest: sha256("default") });
		const closure = JSON.stringify({ kind: "result" });
		// A copy of a review has no run yet.
		await ask(
			`WITH run AS (
				INSERT INTO review_assignment (workspace_id, review_id, run_id, workflow_version, dependencies, queued_at,
					last_position)
				SELECT workspace_id, id, gen_random_uuid(), $2::jsonb, '[]', now(), 0 FROM review
				WHERE id = $1 AND NOT EXISTS (SELECT FROM review_assignment WHERE review_id = $1)
				RETURNING workspace_id, review_id, run_id
			)
			INSERT INTO review_target (id, workspace_id, review_id, run_id, practice_version_id, practice_id, item_id,
				person_account_id, role)
			SELECT gen_random_uuid(), one.workspace_id, one.review_id, one.run_id, practice_version_id, practice_id, item_id,
				about_account_id, about_role
			FROM (SELECT * FROM run UNION ALL (SELECT workspace_id, review_id, run_id FROM review_assignment
				WHERE review_id = $1 ORDER BY queued_at LIMIT 1)) one JOIN review_check ON review_check.id = $3
			WHERE NOT EXISTS (SELECT FROM review_target WHERE review_id = $1)`,
			[reviewId, workflow, resultId],
		);
		await ask(
			`UPDATE review_assignment SET workflow_version = $2::jsonb, ended_at = coalesce(ended_at, now())
			WHERE review_id = $1`,
			[reviewId, workflow],
		);
		await ask(
			`UPDATE review_target SET closed_at = now(), reason = NULL, check_id = $2, closure = $3::jsonb, closure_digest = $4
			WHERE review_id = $1`,
			[reviewId, resultId, closure, sha256(closure)],
		);
	});
	return { resultId, problemId };
}

/** The row of a Learning entry and the version that its workspace shows now. A page names an entry by its key only. */
export async function storedEntry(workspace: Pick<TeamWorkspace, "id">, key: string) {
	const [entry] = await query(
		"SELECT id, current_version_id FROM learning_entry WHERE workspace_id = $1 AND key = $2",
		[workspace.id, key],
	);
	return { id: String(entry?.id), version: String(entry?.current_version_id) };
}

/** Ends the queued review of a board. Its result names no person, because others can have written on the board. */
export async function finishBoardReview(
	reviewId: string,
	source: string,
	summary: string,
	board: { version: string; text: string },
) {
	return endReview(reviewId, { person: null, source, summary, board });
}

/** The title of the merge request answers one question. The finding names a published example. */
export async function answeredQuestion(reviewId: string, author: string, entry: string) {
	const question = "Does the title name the screen?";
	const expectation = "Name the screen that changed.";
	const criteria = JSON.stringify({
		name: "Merge request titles",
		criteria: [
			{ key: "screen", question, expectation, instructions: "Read the title.", form: "DECISION" },
		],
	});
	const [answer] = await query(
		`WITH work AS (
			SELECT r.workspace_id, r.id AS review_id, r.item_id, r.item_version, e.id AS entry_id,
				e.current_version_id AS entry_version, 'title-' || r.workspace_id AS workflow_key
			FROM review r JOIN learning_entry e ON e.workspace_id = r.workspace_id AND e.key = $3
			WHERE r.id = $1 AND r.status = 'COMPLETE' AND e.current_version_id IS NOT NULL
		), published AS (
			INSERT INTO workflow_version(workspace_id, workflow_key, version, digest, files, created_at)
			SELECT workspace_id, workflow_key, 1, $4, jsonb_build_object('criteria.json', $5::text), now() FROM work
			RETURNING workspace_id, workflow_key, id
		), current_workflow AS (
			INSERT INTO workflow_head(workspace_id, workflow_key, active_version_id, setting_revision)
			SELECT workspace_id, workflow_key, id, 1 FROM published RETURNING workspace_id, workflow_key
		), criterion AS (
			INSERT INTO reviews.criterion(workspace_id, workflow_key, answer_form, responsible_scope, responsible_role)
			SELECT workspace_id, workflow_key, 'DECISION', 'ITEM', 'author' FROM current_workflow
			RETURNING workspace_id, id
		), words AS (
			INSERT INTO reviews.criterion_version(workspace_id, criterion_id, number, question, expectation, instructions)
			SELECT workspace_id, id, 1, $6, $7, 'Read the title.' FROM criterion RETURNING workspace_id, criterion_id, id
		), options AS (
			INSERT INTO reviews.answer_option(workspace_id, criterion_version_id, key, position, label, description, interpretation)
			SELECT workspace_id, id, key, ordinal, label, label, interpretation FROM words CROSS JOIN
				(VALUES ('met', 0, 'Names the screen', 'MET'), ('not_met', 1, 'No screen named', 'NOT_MET'))
				AS option(key, ordinal, label, interpretation)
		), asked AS (
			INSERT INTO reviews.workflow_version_criterion(workspace_id, workflow_version_id, workflow_key, key,
				criterion_version_id, criterion_id, position)
			SELECT workspace_id, p.id, workflow_key, 'screen', w.id, w.criterion_id, 0
			FROM published p JOIN words w USING (workspace_id)
			RETURNING workspace_id, workflow_version_id, criterion_version_id, criterion_id
		), covered AS (
			INSERT INTO reviews.review_coverage(workspace_id, review_id, item_id, item_version, workflow_version_id,
				criterion_version_id, criterion_id, complete)
			SELECT workspace_id, review_id, item_id, item_version, workflow_version_id, criterion_version_id, criterion_id, true
			FROM work JOIN asked USING (workspace_id) RETURNING *
		), checked AS (
			INSERT INTO reviews.review_check(id, workspace_id, review_id, item_id, item_version, criterion_id,
				criterion_version_id, answer_form, status, option_key, occurred_at)
			SELECT gen_random_uuid(), workspace_id, review_id, item_id, item_version, criterion_id, criterion_version_id,
				'DECISION', 'ANSWERED', 'met', now() FROM covered RETURNING *
		), writer AS (
			INSERT INTO reviews.check_person(workspace_id, check_id, account_id)
			SELECT workspace_id, id, $2 FROM checked
		), proof AS (
			INSERT INTO reviews.evidence(id, workspace_id, check_id, ordinal, kind, item_id, version, part_type, quote, quoted)
			SELECT gen_random_uuid(), workspace_id, id, 0, 'LOCATION', item_id, item_version, 'title', 'Add the login screen', true
			FROM checked
		), found AS (
			INSERT INTO reviews.finding(id, workspace_id, item_id, kind)
			SELECT gen_random_uuid(), workspace_id, item_id, 'POSITIVE' FROM checked RETURNING workspace_id, id, kind
		), said AS (
			INSERT INTO reviews.finding_version(id, workspace_id, finding_id, kind, number, review_id, item_version, state, statement,
				explanation)
			SELECT gen_random_uuid(), workspace_id, id, kind, 1, review_id, item_version, 'ACTIVE', 'The title names the login screen.',
				'A reader finds the screen without opening the change.'
			FROM found JOIN work USING (workspace_id) RETURNING workspace_id, id
		), shown AS (
			INSERT INTO reviews.evidence(id, workspace_id, finding_version_id, ordinal, kind, item_id, version, part_type, quote, quoted)
			SELECT gen_random_uuid(), workspace_id, id, 0, 'LOCATION', item_id, item_version, 'title', 'Add the login screen', true
			FROM said JOIN work USING (workspace_id)
		), named AS (
			INSERT INTO reviews.finding_learning(workspace_id, finding_version_id, learning_entry_id, learning_entry_version_id)
			SELECT workspace_id, id, entry_id, entry_version FROM said JOIN work USING (workspace_id)
		), explains AS (
			INSERT INTO reviews.check_finding(workspace_id, check_id, finding_version_id)
			SELECT workspace_id, c.id, s.id FROM checked c JOIN said s USING (workspace_id)
		)
		SELECT c.criterion_id AS question, s.id AS finding_version FROM checked c JOIN said s USING (workspace_id)`,
		[reviewId, author, entry, sha256(criteria), criteria, question, expectation],
	);
	if (typeof answer?.question !== "string" || typeof answer.finding_version !== "string") {
		throw new Error("Missing answer about the merge request title");
	}
	return { question: answer.question, findingVersion: answer.finding_version };
}

/** A finished review of the same work that is about no person, as a review of a whole repository is. The staff reads it. */
export async function finishedWorkReview(
	reviewId: string,
	source: string,
): Promise<{ reviewId: string; resultId: string; problemId: string }> {
	const id = randomUUID();
	await query(
		`INSERT INTO review SELECT later.* FROM review r, jsonb_populate_record(r, jsonb_build_object('id', $1::text,
			'audience', 'OPERATIONAL', 'status', 'QUEUED', 'requested_by_id', NULL, 'request_key', NULL,
			'request_digest', NULL, 'completed_at', NULL, 'runtime_pin', NULL, 'runtime_manifest_id', NULL)) later WHERE r.id = $2`,
		[id, reviewId],
	);
	await query(
		`INSERT INTO review_practice SELECT later.* FROM review_practice p, jsonb_populate_record(p,
			jsonb_build_object('review_id', $1::text, 'status', 'QUEUED')) later WHERE p.review_id = $2`,
		[id, reviewId],
	);
	await query(
		`INSERT INTO review_item SELECT later.* FROM review_item i, jsonb_populate_record(i,
			jsonb_build_object('review_id', $1::text, 'state', 'LISTED',
				'evidence_copy_id', NULL, 'attempted_at', NULL, 'detail', NULL)) later WHERE i.review_id = $2`,
		[id, reviewId],
	);
	return {
		reviewId: id,
		...(await endReview(id, { person: null, source, summary: "The plan has no owner." })),
	};
}

/**
 * Adds a step with `marker` to the run that gave the result, and the source and account links that survive expiry of its
 * evidence object.
 */
export async function storedRun(result: string, marker: string) {
	const detail = sha256(randomUUID());
	const [found] = await query(
		`WITH target AS (
			UPDATE review_target SET closure_digest = $2, closure = closure || $3::jsonb WHERE check_id = $1
			RETURNING id, workspace_id, review_id, run_id, person_account_id
		), run AS (
			UPDATE review_assignment r SET last_position = last_position + 1 FROM target WHERE r.run_id = target.run_id
			RETURNING r.workspace_id, r.run_id, r.last_position
		), event AS (
			INSERT INTO run_event (workspace_id, run_id, position, digest, event)
			SELECT workspace_id, run_id, last_position, $2, $4::jsonb FROM run
		), copy AS (
			INSERT INTO artifact (organization_id, workspace_id, id, review_id, request_key, state, created_at, expires_at, erased_at)
			SELECT (SELECT organization_id FROM workspace WHERE id = target.workspace_id),
				workspace_id, gen_random_uuid(), review_id, $5, 'expired', now() - interval '1 day', now(), now()
			FROM target WHERE person_account_id IS NOT NULL RETURNING workspace_id, id, review_id
		), dependency AS (
			INSERT INTO artifact_dependency (workspace_id, artifact_id, ordinal, account_id, source_key)
			SELECT workspace_id, copy.id, -1, person_account_id, NULL FROM copy JOIN target USING (workspace_id, review_id)
			UNION ALL SELECT workspace_id, id, 1, NULL, $6::text FROM copy
		)
		SELECT run_id AS run, id AS target FROM target`,
		[
			result,
			sha256(marker),
			JSON.stringify({ text: marker }),
			JSON.stringify({
				kind: "progress",
				text: marker,
				progress: { state: "succeeded", detail: { id: detail, digest: sha256(marker) } },
			}),
			randomUUID(),
			marker,
		],
	);
	if (found === undefined) {
		throw new Error(`no run gave the result ${result}`);
	}
	return { run: String(found.run), target: String(found.target), detail, text: marker };
}

/**
 * The run of a trial that ended without a result, with the evidence that one of its targets read. The stand-in for the
 * model answers no review, so the server may not have ended the trial yet.
 */
export async function storedTrialRun(trial: string) {
	const text = "Trial.";
	const closure = JSON.stringify({ kind: "result", coverage: [], missing: [], evidence: [] });
	return together(async (ask) => {
		await ask("SELECT FROM review WHERE id = $1 FOR UPDATE", [trial]);
		await ask(
			`UPDATE review SET status = 'FAILED', stop_reason = 'EXECUTION_FAILED', completed_at = now()
			WHERE id = $1 AND completed_at IS NULL`,
			[trial],
		);
		await ask(
			`INSERT INTO review_assignment (workspace_id, review_id, run_id, workflow_version, dependencies, queued_at, last_position)
			SELECT workspace_id, id, gen_random_uuid(), $2::jsonb, '[]', now(), 0 FROM review
			WHERE id = $1 AND NOT EXISTS (SELECT FROM review_assignment WHERE review_id = $1)`,
			[trial, JSON.stringify({ id: "1", workflow: "default", digest: sha256("default") })],
		);
		await ask(
			"UPDATE review_assignment SET ended_at = coalesce(ended_at, now()) WHERE review_id = $1",
			[trial],
		);
		const [target] = await ask(
			`INSERT INTO review_target (id, workspace_id, review_id, run_id, practice_version_id, practice_id, item_id, closed_at,
				closure, closure_digest)
			SELECT gen_random_uuid(), r.workspace_id, r.id, run.run_id, p.practice_version_id, p.practice_id, r.item_id, now(),
				$2::jsonb, $3
			FROM review r
			CROSS JOIN LATERAL (SELECT run_id FROM review_assignment WHERE review_id = r.id ORDER BY queued_at LIMIT 1) run
			CROSS JOIN LATERAL (SELECT practice_id, practice_version_id FROM review_practice WHERE review_id = r.id
				ORDER BY practice_id LIMIT 1) p
			WHERE r.id = $1 RETURNING id, run_id`,
			[trial, closure, sha256(closure)],
		);
		if (target === undefined) {
			throw new Error(`the trial ${trial} names no practice`);
		}
		return {
			run: String(target.run_id),
			target: String(target.id),
			detail: sha256(randomUUID()),
			text,
		};
	});
}

/** The length-prefixed fields of CanonicalDigest, used by EvidenceKeys and AdmittedSourceOperations. */
function fields(...parts: (string | number)[]): string {
	const digest = createHash("sha256");
	for (const part of parts) {
		const length = Buffer.alloc(4);
		length.writeInt32BE(typeof part === "number" ? part : Buffer.byteLength(part));
		digest.update(length);
		if (typeof part === "string") {
			digest.update(part);
		}
	}
	return digest.digest("hex");
}

function seal(secret: Buffer, aad: Buffer, value: Buffer) {
	const nonce = randomBytes(12);
	const cipher = createCipheriv("aes-256-gcm", secret, nonce);
	cipher.setAAD(aad);
	return Buffer.concat([nonce, cipher.update(value), cipher.final(), cipher.getAuthTag()]);
}

/** The browser suites use the same public fixture key as ci-browser-tests.yml. */
function sealObject(workspace: string, id: string, text: string) {
	const system = Buffer.from(
		process.env.HEPHAESTUS_SECURITY_ENCRYPTION_KEY ?? "e2eFixtureSystemKeyNotForUse0001",
	);
	const key = randomBytes(32);
	try {
		const header = Buffer.concat([
			Buffer.from([2]),
			createHmac("sha256", system).update("hephaestus-system-key-id").digest().subarray(0, 4),
		]);
		const binding = ["artifact.object_key", workspace, id].flatMap((part) => {
			const length = Buffer.alloc(2);
			length.writeUInt16BE(Buffer.byteLength(part));
			return [length, Buffer.from(part)];
		});
		const row = Buffer.concat([Buffer.from("hephaestus-system-secret\u001F"), header, ...binding]);
		const address = Buffer.alloc(24);
		address.writeBigInt64BE(BigInt(workspace));
		address.write(id.replaceAll("-", ""), 8, "hex");
		return {
			key: Buffer.concat([header, seal(system, row, key)]),
			body: seal(key, address, Buffer.from(text)),
		};
	} finally {
		key.fill(0);
		system.fill(0);
	}
}

/** The model stand-in answers a conversation only. No request can add a step to a finished review. */
export async function makeRunReadable(
	workspace: TeamWorkspace,
	reader: Person,
	{ run, detail, text }: Awaited<ReturnType<typeof storedRun>>,
) {
	const account = await accountOf(reader);
	const ws = workspace.id;
	const [row] = await query(
		`SELECT r.id, r.kind, r.audience, r.item_id, r.item_version, r.item_kind, r.runtime_pin
		FROM review_assignment a JOIN review r ON r.id = a.review_id AND r.workspace_id = a.workspace_id
		WHERE a.workspace_id = $1 AND a.run_id = $2`,
		[ws, run],
	);
	if (!row || row.item_kind !== "gitlab.merge_request") {
		throw new Error(`No GitLab review for run ${run}`);
	}
	const endpoint = process.env.HEPHAESTUS_EVIDENCE_ENDPOINT;
	const bucket = process.env.HEPHAESTUS_EVIDENCE_BUCKET;
	if (endpoint === undefined || endpoint === "" || bucket === undefined || bucket === "") {
		throw new Error("Missing stand-in evidence bucket");
	}
	const captures = new URL(`/${bucket}/captures/${ws}/`, endpoint);
	const review = String(row.id);
	const audience = String(row.audience);
	const work = String(row.item_id);
	const revision = String(row.item_version);
	// A review for the admins reads as the system. Every other one reads as the person who asked for it.
	const person = row.kind === "ITEM" && audience === "OPERATIONAL" ? null : account;
	const keys =
		person === null
			? [
					fields("context.evidence", "item", ws, work),
					fields("context.evidence", "connection", ws, workspace.connectionId, "gitlab"),
					fields("context.evidence", "item", ws, workspace.repositoryId),
					fields(
						row.item_kind,
						"item",
						revision,
						`gitlab:${workspace.projectRow}:item`,
						audience,
						"1",
					),
				]
			: [
					fields(
						"gitlab.gitlab.merge_request.read",
						"3.5.0",
						"AUTOMATED_PRACTICE_REVIEW",
						ws,
						work,
						workspace.connectionId,
						row.item_kind,
						revision,
						person,
						"1",
						audience,
						"review",
					),
				];
	const dependencies = [...keys, fields("seal", keys.length, ...keys)];
	const authority = fields(ws, review, audience, person ?? "0", "1");
	const objects: { id: string; version: string; authority: string }[] = [];
	async function store(
		id: string,
		request: string,
		body: string,
		metadata: {
			requestDigest: string;
			authority: string;
			pin: object;
		},
	) {
		const sealed = sealObject(ws, id, body);
		// Commit the reservation and erasure dependencies before the bucket can contain an object.
		await query(
			`WITH saved AS (
				INSERT INTO artifact (organization_id, workspace_id, id, review_id, request_key, state, created_at, unreferenced_at, object_key, metadata)
				VALUES ((SELECT organization_id FROM workspace WHERE id = $1), $1, $2, $3, $4, 'pending', now(), now(), $5, $6)
				RETURNING workspace_id, id
			)
			INSERT INTO artifact_dependency (workspace_id, artifact_id, ordinal, account_id, source_key)
			SELECT workspace_id, id, -1, $7::bigint, NULL FROM saved WHERE $7::bigint IS NOT NULL
			UNION ALL SELECT workspace_id, id, n, NULL, key FROM saved
				CROSS JOIN unnest($8::text[]) WITH ORDINALITY AS d(key,n)`,
			[
				ws,
				id,
				review,
				request,
				sealed.key,
				JSON.stringify({ ...metadata, bytes: Buffer.byteLength(body) }),
				person,
				dependencies,
			],
		);
		const put = await fetch(new URL(id, captures), {
			method: "PUT",
			body: new Uint8Array(sealed.body),
		});
		const version = put.headers.get("x-amz-version-id");
		if (!put.ok || version === null || version === "") {
			throw new Error(`Could not store the evidence: ${put.status}`);
		}
		objects.push({ id, version, authority: metadata.authority });
	}
	const request = fields("review", review, work);
	const manifest = randomUUID();
	const asOf = new Date().toISOString();
	const body = JSON.stringify({
		nonce: randomUUID(),
		snapshot: {
			revision,
			asOf,
			expiresAt: new Date(Date.now() + 60_000).toISOString(),
			dependencies,
			accounts: person === null ? [] : [Number(person)],
			receipt: sha256(text),
			sections: [
				{
					scope: "discussion",
					status: "unavailable",
					entries: [],
					omissions: ["No model read"],
					unread: [],
				},
			],
		},
	});
	const pin = { work, revision, asOf, manifest: { id: manifest, digest: sha256(body) } };
	// Preserve a real capture if the server started the review before the test ended it.
	if (row.runtime_pin === null) {
		await store(manifest, request, body, {
			requestDigest: fields(request, authority, work, revision),
			authority,
			pin,
		});
	}
	await store(randomUUID(), fields("detail", run, detail, 1), text, {
		requestDigest: fields(sha256(text), 1, text),
		authority: "run-detail",
		pin: { id: detail, digest: sha256(text), parts: 1 },
	});
	await together(async (ask) => {
		for (const saved of objects) {
			const [kept] = await ask(
				`WITH ready AS (
					UPDATE artifact SET state='ready', object_version=$3, unreferenced_at=NULL
					WHERE workspace_id=$1 AND id=$2 AND state='pending' AND object_key IS NOT NULL
					RETURNING workspace_id, id, review_id
				)
				INSERT INTO artifact_reference (workspace_id, artifact_id, owner_kind, owner_id, authority, read_at, address)
				SELECT workspace_id, id, 'TRACE', review_id, $4, now(), jsonb_build_object('address', id) FROM ready
				RETURNING artifact_id`,
				[ws, saved.id, saved.version, saved.authority],
			);
			if (!kept) {
				throw new Error("The requested evidence was retired");
			}
		}
		if (row.runtime_pin === null) {
			await ask(
				"UPDATE review SET requested_by_id = $3::bigint, runtime_manifest_id = $4, runtime_pin = $5 WHERE workspace_id = $1 AND id = $2",
				[ws, review, person, manifest, JSON.stringify(pin)],
			);
		}
	});
}

/** An answered call in the run that ended the review. The step of the call keeps `text`, which can be private. */
export async function storedCall(
	reviewId: string,
	text = "The plan has no owner.",
): Promise<string> {
	const key = `call-${randomUUID()}`;
	const digest = sha256(text);
	const event = {
		kind: "progress",
		text,
		progress: { node: "check", calls: [key], detail: { id: sha256(key), digest } },
	};
	return insert(
		`WITH run AS (
			UPDATE review_assignment SET last_position = last_position + 1 WHERE review_id = $1
			RETURNING workspace_id, review_id, run_id, last_position
		), event AS (
			INSERT INTO run_event (workspace_id, run_id, position, digest, event)
			SELECT workspace_id, run_id, last_position, $3, $4::jsonb FROM run
		)
		INSERT INTO llm_usage_event (id, organization_id, workspace_id, job_type, source_type, source_id, review_id, model_kind, model,
			started_at, dispatched_at, ended_at, occurred_at, runtime_call, runtime_attempt)
		SELECT gen_random_uuid(), w.organization_id, w.id, 'RUNTIME_REVIEW', 'REVIEW_JOB', run.run_id, run.review_id, 'CHAT', 'stand-in',
			now(), now(), now(), now(), $2, '{"end":"usable"}'
		FROM run JOIN workspace w ON w.id = run.workspace_id`,
		[reviewId, key, digest, JSON.stringify(event)],
	);
}

/** A comment that Hephaestus plans for a piece of work: one problem, for one person. */
export interface PlannedComment {
	workspaceId: string;
	itemId: string;
	problemId: string;
	accountId: string;
}

/** Plans the comment as the end of a review does, unless it is planned already. Returns the number of the last news. */
export async function planned(comment: PlannedComment): Promise<number> {
	const { workspaceId, itemId, problemId, accountId } = comment;
	return together(async (ask) => {
		// The server can have started the number of the item already, and it starts without a version.
		await ask(
			`INSERT INTO item_news_head (item_id, workspace_id, n, revision)
			SELECT item_id, workspace_id, 1, coalesce(revision, '') FROM review_check
			WHERE id IN (SELECT check_id FROM finding WHERE problem_id = $1)
			ON CONFLICT (item_id) DO UPDATE SET n = item_news_head.n + 1, revision = excluded.revision
			WHERE item_news_head.revision = ''`,
			[problemId],
		);
		await ask(
			`INSERT INTO feedback_delivery_problem (item_id, workspace_id, problem_id, state, version, revision, finding_version_id,
				review_id, said_at, severity)
			SELECT h.item_id, h.workspace_id, v.finding_id, 'OPEN', 1, h.revision, v.id, v.review_id, v.recorded_at, v.severity
			FROM item_news_head h JOIN reviews.finding_version v ON v.workspace_id = h.workspace_id AND v.finding_id = $2
			WHERE h.item_id = $1 ON CONFLICT DO NOTHING`,
			[itemId, problemId],
		);
		await ask(
			`INSERT INTO feedback_delivery (item_id, workspace_id, problem_id, person, account_id, place, state, owes, took_back,
				unsure, elsewhere)
			VALUES ($1, $2, $3, $4::bigint::text, $4::bigint, 'WORK', 'PLANNED', false, false, false, false)
			ON CONFLICT DO NOTHING`,
			[itemId, workspaceId, problemId, accountId],
		);
		const [head] = await ask("SELECT n FROM item_news_head WHERE item_id = $1", [itemId]);
		return Number(head?.n);
	});
}

/** A group inside the group of the workspace, with `member` in it. It holds the project of the workspace. */
export async function groupAtProvider(
	workspace: TeamWorkspace,
	member: Person,
): Promise<{
	id: string;
	name: string;
	provider: { id: string; path: string };
}> {
	const name = `team-${workspace.id}`;
	const provider = {
		id: String(400_000_000 + Number(workspace.id)),
		path: `${workspace.slug}/${name}`,
	};
	const id = await insert(
		`INSERT INTO gitlab."group" (workspace_id, connection_id, name, full_path, web_url, parent_group_id, native_id, server_id, created_at, updated_at)
		SELECT held.workspace_id, held.connection_id, $1::text, $2, parent.web_url || '/' || $1::text, parent.id, $3, parent.server_id, now(), now()
		FROM gitlab.workspace_group held JOIN gitlab."group" parent ON parent.id = held.group_id
		WHERE held.workspace_id = $4 AND held.connection_id = $5`,
		[name, provider.path, provider.id, workspace.id, workspace.connectionId],
	);
	await query("UPDATE gitlab.project SET group_id = $1 WHERE id = $2", [id, workspace.projectRow]);
	// Nobody reads a project that moved to another group until GitLab lists its readers again.
	await listedReaders(workspace);
	await query(
		`INSERT INTO gitlab.group_member (group_id, user_id, origin, access_level)
		SELECT $1, id, 'DIRECT', 'DEVELOPER' FROM provider_user WHERE server_id = $2 AND login = $3`,
		[id, workspace.serverId, member.name],
	);
	return { id, name, provider };
}

/**
 * Ends the queued review as its sandbox would: a result that cites `source`, and its problem. The session of the work
 * sends the comment (`work-session.ts`).
 */
export async function finishReview(
	reviewId: string,
	developer: Person,
	source: string,
	texts: ReviewTexts,
): Promise<FinishedReview> {
	const account = await accountOf(developer);
	const [review] = await query("SELECT workspace_id FROM review WHERE id = $1", [reviewId]);
	const { resultId, problemId } = await endReview(reviewId, {
		person: account,
		source,
		summary: texts.result,
	});
	const [finding] = await query("SELECT id FROM finding WHERE check_id = $1", [resultId]);
	// The server also records for whom the review has feedback: one row for the person, and one for the work. If it ended
	// the review already, it recorded silence there. Its own function lets feedback replace that, and never the reverse.
	await query(
		`SELECT recorded.recorded_state
		FROM (VALUES ('PERSON', $3::bigint), ('WORK', NULL)) AS row(audience, account_id)
		CROSS JOIN LATERAL record_review_feedback($1::bigint, $2::uuid, audience, account_id, 'FEEDBACK', NULL, true) recorded`,
		[review?.workspace_id, reviewId, account],
	);
	return { resultId, problemId, feedbackId: String(finding?.id) };
}

/** A made-up commit: 40 hexadecimal digits. */
const commit = () => sha256(randomUUID()).slice(0, 40);

function sha256(text: string): string {
	return createHash("sha256").update(text).digest("hex");
}

/**
 * The columns with the ID of the person's account or of what the server knows of them from the provider, as
 * `account: table.column` or `provider_user: table.column`, each with its number of rows. `number` is their ID at the provider.
 */
export async function pointersTo(account: string, number: string): Promise<Map<string, number>> {
	const columns = await query(
		`SELECT DISTINCT target.name AS target, c.oid::regclass::text AS place, a.attname AS key FROM pg_class c
		JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped AND a.atttypid = 'bigint'::regtype
		CROSS JOIN (VALUES ('account', 'public.account'::regclass), ('provider_user', 'public.provider_user'::regclass)) AS target(name, id)
		WHERE c.relkind IN ('r', 'p') AND NOT c.relispartition AND c.relnamespace IN ${OWN_SCHEMAS}
			AND ((target.name = 'account' AND a.attname LIKE '%account\\_id') OR EXISTS (
				SELECT 1 FROM pg_constraint f CROSS JOIN LATERAL unnest(f.conkey, f.confkey) AS pair(here, there)
				JOIN pg_attribute id ON id.attrelid = f.confrelid AND id.attnum = pair.there AND id.attname = 'id'
				WHERE f.contype = 'f' AND f.conrelid = c.oid AND f.confrelid = target.id AND pair.here = a.attnum))`,
	);
	const search = columns.map(({ target, place, key }) => {
		const ids =
			target === "account"
				? "= $1::bigint"
				: "IN (SELECT id FROM provider_user WHERE native_number = $2::bigint)";
		return `SELECT '${String(target)}: ${String(place)}.${String(key)}' AS place, count(*) AS rows
			FROM ${String(place)} WHERE "${String(key)}" ${ids}`;
	});
	const found = await query(search.join(" UNION ALL "), [account, number]);
	return new Map(
		found
			.map(({ place, rows }) => [String(place), Number(rows)] as const)
			.filter(([, rows]) => rows > 0),
	);
}

/** The next transaction of the database. A row that is written from now on has this number or a higher one. */
export async function nextTransaction(): Promise<string> {
	const [row] = await query("SELECT pg_snapshot_xmax(pg_current_snapshot())::text AS next");
	return String(row?.next);
}

/** The tables of the application, and whether a row in it was written since the transaction `since`. */
export async function writtenSince(since: string): Promise<Map<string, boolean>> {
	const tables = await query(
		`SELECT oid::regclass::text AS relation, replace(oid::regclass::text, '"', '') AS name FROM pg_class
		WHERE relkind IN ('r', 'p') AND NOT relispartition AND relnamespace IN ${OWN_SCHEMAS}`,
	);
	const search = tables.map(
		({ name, relation }) =>
			`SELECT '${String(name)}' AS name, EXISTS (
				SELECT 1 FROM ${String(relation)} WHERE xmin::text::bigint >= $1::bigint) AS written`,
	);
	const found = await query(search.join(" UNION ALL "), [since]);
	return new Map(found.map(({ name, written }) => [String(name), written === true]));
}

/** The columns that hold bytes, as `table.column`. A search for a text does not read one that is encrypted or compressed. */
export async function columnsOfBytes(): Promise<string[]> {
	const columns = await query(
		`SELECT CASE table_schema WHEN 'public' THEN '' ELSE table_schema || '.' END || table_name || '.' || column_name AS name
		FROM information_schema.columns
		WHERE table_schema::regnamespace::oid IN ${OWN_SCHEMAS} AND data_type = 'bytea' ORDER BY 1`,
	);
	return columns.map(({ name }) => String(name));
}

export async function holdMemberships(): Promise<() => Promise<void>> {
	const client = new Client();
	await client.connect();
	await client.query("BEGIN");
	// This lock gives the transaction no ID. An erasure waits before its first step for each transaction with one.
	await client.query("LOCK TABLE membership IN SHARE MODE");
	return async () => client.end();
}

/**
 * Lets the time pass in which a job stays reserved for a server that was killed. That can be 30 minutes, and no other
 * server does the job meanwhile.
 */
export async function endReservations(): Promise<void> {
	await query("UPDATE shedlock SET lock_until = now() AT TIME ZONE 'UTC'");
}

/** The time of the database, which is the recovery point of a backup that starts now. */
export async function databaseTime(): Promise<string> {
	const [row] = await query("SELECT to_json(clock_timestamp() AT TIME ZONE 'UTC') #>> '{}' AS now");
	return `${String(row?.now)}Z`;
}

/** What the privacy journal recorded after `time`, as the recovery manifest lists it. */
export async function journalAfter(time: string): Promise<unknown[]> {
	const facts = await query(
		`SELECT json_build_object('entryId', entry_id, 'organizationId', organization_id, 'kind', kind, 'refs', refs, 'idMarks', id_marks,
			'recordedAt', to_json(recorded_at AT TIME ZONE 'UTC') #>> '{}' || 'Z') AS fact
		FROM privacy_journal WHERE recorded_at > $1 ORDER BY id`,
		[time],
	);
	return facts.map(({ fact }) => fact);
}

/**
 * An AI client asks to act for the person in the workspace, and the person has not answered yet. The server takes such a
 * request only from a client whose description it can read at a public HTTPS address.
 */
export async function askForAGrant(
	workspace: Pick<TeamWorkspace, "id">,
	person: Person,
	request: Readonly<{
		resource: string;
		redirectUri: string;
		clientId: string;
		scopes: readonly string[];
		challenge: string;
	}>,
): Promise<string> {
	return insert(
		`INSERT INTO mcp_client_grant (id, account_id, workspace_id, client_id, client_name, code_challenge, created_at,
			expires_at, redirect_uri, resource, scopes, status)
		VALUES (gen_random_uuid(), $1, $2, $3, 'Client', $4, now(), now() + interval '10 minutes', $5, $6,
			$7, 'PENDING')`,
		[
			await accountOf(person),
			workspace.id,
			request.clientId,
			request.challenge,
			request.redirectUri,
			request.resource,
			request.scopes.join(" "),
		],
	);
}
