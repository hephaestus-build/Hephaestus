/**
 * THE PART THAT A REWRITE OF THE SERVER REPLACES. Everything else in this tree knows HTTP only.
 *
 * It writes the states that no request can prepare: a team workspace with members and synchronized work, and the output
 * of a finished practice review, which a sandbox and a model make. It also searches the database for a text, because a
 * copy that no answer shows is still a copy. `pg` reads the address and the administrator from the
 * `PG*` variables.
 */
import { createHash, randomUUID } from "node:crypto";

import { Client } from "pg";

import type { Person } from "./server.ts";

const query = async (text: string, values: readonly unknown[] = []) => {
	const client = new Client();
	await client.connect();
	try {
		const { rows } = await client.query<Record<string, unknown>>(text, [...values]);
		return rows;
	} finally {
		await client.end();
	}
};

/** Runs one INSERT and returns the id that the database gave. */
async function insert(text: string, values: readonly unknown[]): Promise<string> {
	const [row] = await query(`${text} RETURNING id`, values);
	return String(row?.id);
}

/** The person's account id. */
export async function accountOf(person: Person): Promise<string> {
	const [row] = await query("SELECT id FROM account WHERE primary_email = $1", [person.email]);
	if (row === undefined) {
		throw new Error(`no account of ${person.name}`);
	}
	return String(row.id);
}

/**
 * The names of the texts that stand in the database, each with its table. It looks at every column of every table, also
 * at bytes. It does not find a text that is encrypted or compressed.
 */
export async function stored(texts: Readonly<Record<string, string>>): Promise<string[]> {
	const tables = await query(
		`SELECT format('%I.%I', schemaname, tablename) AS name FROM pg_tables
		WHERE schemaname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1`,
	);
	const names = Object.keys(texts);
	const patterns = Object.values(texts).map((text) => [
		`%${text}%`,
		`%${Buffer.from(text).toString("hex")}%`,
	]);
	const search = tables
		.map(
			({
				name,
			}) => `SELECT DISTINCT '${String(name)}' AS place, text.name FROM ${String(name)} AS record
				JOIN unnest($1::text[], $2::text[], $3::text[]) AS text(name, plain, bytes)
				ON record::text LIKE text.plain OR record::text LIKE text.bytes`,
		)
		.join(" UNION ALL ");
	const found = await query(`${search} ORDER BY 1, 2`, [
		names,
		patterns.map(([plain]) => plain),
		patterns.map(([, bytes]) => bytes),
	]);
	return found.map(({ place, name }) => `${String(name)}: ${String(place)}`);
}

export interface TeamWorkspace {
	id: string;
	slug: string;
	connectionId: string;
	repositoryId: string;
	/** The path of the project at the provider, and its id there. */
	project: string;
	projectId: string;
	providerId: string;
	/** The members as the provider knows them. */
	people: { id: string; username: string }[];
}

/** An active workspace that follows one GitLab project, with these people in it. */
export async function teamWorkspace(
	gitlab: string,
	members: readonly { person: Person; role: "OWNER" | "ADMIN" | "MEMBER" }[],
): Promise<TeamWorkspace> {
	const slug = `p-${randomUUID().slice(0, 12)}`;
	const id = await insert(
		`INSERT INTO workspace (account_login, account_type, created_at, display_name, public_activity_enabled, slug,
			status, practices_enabled, practice_review_event_enabled, practice_review_request_enabled)
		VALUES ($1::text, 'ORG', now(), $1::text, false, $1::text, 'ACTIVE', true, true, true)`,
		[slug],
	);
	const native = String(100_000_000 + Number(id));
	await query(
		`INSERT INTO identity_provider (type, server_url, created_at) VALUES ('GITLAB', $1, now())
		ON CONFLICT (type, server_url) DO NOTHING`,
		[gitlab],
	);
	const [provider] = await query(
		"SELECT id FROM identity_provider WHERE type = 'GITLAB' AND server_url = $1",
		[gitlab],
	);
	const providerId = String(provider?.id);
	const group = await insert(
		`INSERT INTO organization (login, name, html_url, native_id, provider_id, created_at, updated_at)
		VALUES ($1::text, $1::text, $2, $3, $4, now(), now())`,
		[slug, `${gitlab}/${slug}`, native, providerId],
	);
	await query("UPDATE workspace SET organization_id = $2 WHERE id = $1", [id, group]);
	const connectionId = await insert(
		`INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin,
			gitlab_group_id, config, created_at, updated_at, version)
		VALUES ($1, 'GITLAB', $2::text || ':', 'ACTIVE', $2::text, $2::text, $3, '{"mode":"GITLAB"}'::jsonb, now(), now(), 0)`,
		[id, gitlab, native],
	);
	const project = `${slug}/project`;
	const mirrored = await insert(
		`INSERT INTO repository (created_at, updated_at, html_url, is_archived, is_disabled, is_private, name,
			name_with_owner, visibility, native_id, provider_id)
		VALUES (now(), now(), $1, false, false, true, 'project', $2, 'PRIVATE', $3, $4)`,
		[`${gitlab}/${project}`, project, native, providerId],
	);
	await query(
		`INSERT INTO repository_to_monitor (name_with_owner, workspace_id, native_id, generated_paths)
		VALUES ($1, $2, $3, '[]'::jsonb)`,
		[project, id, native],
	);
	const repositoryId = await insert(
		"INSERT INTO item (workspace_id, kind, source_id) VALUES ($1, 'scm.repository', $2)",
		[id, mirrored],
	);
	const people: TeamWorkspace["people"] = [];
	for (const { person, role } of members) {
		const account = await accountOf(person);
		await query(
			"INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES ($1, $2, $3, 'PERSON')",
			[id, account, role],
		);
		const nativeUser = String(200_000_000 + Number(account));
		await query(
			`INSERT INTO "user" (native_id, provider_id, login, name, type, avatar_url, html_url, created_at, updated_at)
			VALUES ($1, $2, $3, $3, 'USER', '', $4, now(), now())`,
			[nativeUser, providerId, person.name, `${gitlab}/${person.name}`],
		);
		await query(
			`INSERT INTO identity (account_id, provider_id, provider_user_key, linked_via, linked_at)
			VALUES ($1, $2, $3, 'SIGN_IN', now())`,
			[account, providerId, nativeUser],
		);
		people.push({ id: nativeUser, username: person.name });
	}
	return { id, slug, connectionId, repositoryId, project, projectId: native, providerId, people };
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

export interface ReviewTexts {
	/** What the review found about the developer: the result and its problem. */
	result: string;
	practicePage: string;
	conversation: string;
	/** The comment for the merge request. Its first post failed, so an administrator can send it again. */
	onWork: string;
}

export interface MergeRequest {
	itemId: string;
	/** Its id, number and head commit at the provider. */
	provider: { id: string; number: number; head: string };
	userId: string;
}

/** An open merge request of `developer` in the workspace's project. */
export async function openMergeRequest(
	workspace: TeamWorkspace,
	developer: Person,
): Promise<MergeRequest> {
	const [author] = await query('SELECT id FROM "user" WHERE provider_id = $1 AND login = $2', [
		workspace.providerId,
		developer.name,
	]);
	const number = 4;
	const native = String(300_000_000 + Number(workspace.id));
	const [base, head] = [commit(), commit()];
	const [work] = await query(
		`INSERT INTO issue (issue_type, created_at, updated_at, comments_count, html_url, is_locked, number, state,
			title, is_draft, is_merged, commits, additions, deletions, changed_files, base_ref_name, base_ref_oid,
			head_ref_name, head_ref_oid, author_id, repository_id, native_id, provider_id)
		SELECT 'PULL_REQUEST', now(), now(), 0, r.html_url || '/-/merge_requests/' || $1::int, false, $1::int, 'OPEN',
			'Add the login screen', false, false, 1, 12, 3, 1, 'main', $2, 'login', $3, $4, r.id, $5, r.provider_id
		FROM repository r JOIN item i ON i.source_id = r.id WHERE i.id = $6
		RETURNING id`,
		[number, base, head, author?.id, native, workspace.repositoryId],
	);
	const itemId = await insert(
		"INSERT INTO item (workspace_id, kind, parent_id, source_id) VALUES ($1, 'scm.pull_request', $2, $3)",
		[workspace.id, workspace.repositoryId, work?.id],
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
	/** The feedback for the merge request. */
	onWorkId: string;
	/** The feedback that only the developer gets. */
	privateIds: string[];
}

/** The result of a review that is not met, with its one problem, both with the text `summary`. */
async function endReview(
	reviewId: string,
	{ person, source, summary }: { person: string | null; source: string; summary: string },
): Promise<{ resultId: string; problemId: string }> {
	const resultId = randomUUID();
	const problemId = randomUUID();
	const quote = "A comment on the change";
	const citations = JSON.stringify([
		{
			sourceKind: source,
			sourcePath: "work/change/general_comments.json",
			path: null,
			side: null,
			commit: null,
			startLine: 1,
			endLine: 1,
			quote,
			verification: { status: "VERIFIED", itemSha256: sha256(quote), quoteSha256: sha256(quote) },
		},
	]);
	await query(
		`UPDATE agent_run SET state = 'ENDED', stop_reason = 'COMPLETED', started_at = now(), ended_at = now()
		WHERE id IN (SELECT run_id FROM review_job WHERE review_id = $1)`,
		[reviewId],
	);
	await query(
		`UPDATE review_job SET status = 'COMPLETED', processing_status = 'DONE', started_at = now(), completed_at = now()
		WHERE review_id = $1`,
		[reviewId],
	);
	await query("UPDATE review_practice SET status = 'DONE' WHERE review_id = $1", [reviewId]);
	await query(
		`UPDATE review SET status = 'COMPLETE', completed_at = now(),
			sealed_at = CASE WHEN audience = 'TEAM' THEN now() END,
			feedback_producer = CASE WHEN audience = 'TEAM' THEN 'TEAM' ELSE feedback_producer END
		WHERE id = $1`,
		[reviewId],
	);
	// One statement, because a result that is not met needs its problem when the transaction ends.
	await query(
		`WITH found AS (
			INSERT INTO result (id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_version,
				lineage_setup_id, person_account_id, outcome, summary, explanation, evidence, coverage, source_kinds,
				recorded_at)
			SELECT $1::uuid, r.workspace_id, r.id, p.practice_id, p.practice_version_id, r.item_id, r.item_version,
				r.lineage_setup_id, $3::bigint, 'NOT_MET', $4::text, $4::text,
				jsonb_build_object('citations', $5::jsonb, 'openQuestions', '[]'::jsonb),
				'{"source":"host","complete":true,"reads":1,"truncatedReads":0,"failedReads":0,"receipts":[]}'::jsonb,
				ARRAY[$7::text], now()
			FROM review r JOIN review_practice p ON p.review_id = r.id WHERE r.id = $2
			RETURNING id, workspace_id
		)
		INSERT INTO problem (id, workspace_id, result_id, key, identity, position, severity, summary, explanation, citations, basis)
		SELECT $6::uuid, workspace_id, id, 'no-reason', 'no-reason', 0, 'MAJOR', $4::text, $4::text, $5::jsonb,
			'{"type":"duty","criterionQuote":"Explain why.","event":0,"explanation":"The change has no reason."}'::jsonb
		FROM found`,
		[resultId, reviewId, person, summary, citations, problemId, source],
	);
	await query(
		`UPDATE review_item SET state = 'JUDGED', result_id = $1, attempted_at = now(),
			detail = coalesce(detail, '{}'::jsonb)
				|| '{"custody":{"complete":true,"copiedIdentities":[],"repositoryIds":[],"sourceJobIds":[]}}'::jsonb
		WHERE review_id = $2`,
		[resultId, reviewId],
	);
	return { resultId, problemId };
}

/** Ends the queued review of a team's work with a result about the work, and with a question of `member` about it. */
export async function finishTeamReview(
	reviewId: string,
	member: Person,
	source: string,
): Promise<{ resultId: string; problemId: string; questionId: string }> {
	const ended = await endReview(reviewId, {
		person: null,
		source,
		summary: "The plan has no owner.",
	});
	await query(
		`INSERT INTO team_result (result_id, team_id, workspace_id)
		SELECT $1, audience_team_id, workspace_id FROM review WHERE id = $2`,
		[ended.resultId, reviewId],
	);
	const questionId = randomUUID();
	await query(
		`INSERT INTO team_thread (id, workspace_id, team_id, kind, review_id, last_seq, created_at)
		SELECT $1, workspace_id, audience_team_id, 'REVIEW', id, 1, now() FROM review WHERE id = $2`,
		[randomUUID(), reviewId],
	);
	await query(
		`INSERT INTO team_message (id, workspace_id, team_id, thread_id, seq, kind, author_account_id, body, created_at)
		SELECT $1, workspace_id, team_id, id, 1, 'MEMBER', $2, 'Why?', now() FROM team_thread WHERE review_id = $3`,
		[questionId, await accountOf(member), reviewId],
	);
	return { ...ended, questionId };
}

/** A team at the provider with `member`, with one label and the workspace's repository. */
export async function teamAtProvider(
	workspace: TeamWorkspace,
	member: Person,
): Promise<{
	id: string;
	name: string;
	labelId: string;
	repositoryId: string;
	provider: { id: string; path: string };
}> {
	const name = `team-${workspace.id}`;
	const native = String(400_000_000 + Number(workspace.id));
	const id = await insert(
		`INSERT INTO team (name, slug, organization_id, privacy, native_id, provider_id, created_at, updated_at)
		SELECT $1::text, $1::text, organization_id, 'VISIBLE', $2, $3, now(), now() FROM workspace WHERE id = $4`,
		[name, native, workspace.providerId, workspace.id],
	);
	const [repository] = await query("SELECT source_id FROM item WHERE id = $1", [
		workspace.repositoryId,
	]);
	const repositoryId = String(repository?.source_id);
	await query(
		"INSERT INTO team_repository_permission (team_id, repository_id, permission) VALUES ($1, $2, 'WRITE')",
		[id, repositoryId],
	);
	await query(
		`INSERT INTO team_membership (team_id, user_id, role)
		SELECT $1, id, 'MEMBER' FROM "user" WHERE provider_id = $2 AND login = $3`,
		[id, workspace.providerId, member.name],
	);
	const labelId = await insert(
		`INSERT INTO label (name, color, repository_id, native_id, provider_id, created_at, updated_at)
		VALUES ($1, 'ffffff', $2, $3, $4, now(), now())`,
		[name, repositoryId, native, workspace.providerId],
	);
	const provider = { id: native, path: `${workspace.slug}/${name}` };
	return { id, name, labelId, repositoryId, provider };
}

/**
 * Ends the queued review as its sandbox and the delivery would: a result that cites `source`, its problem, and feedback
 * in each place.
 */
export async function finishReview(
	reviewId: string,
	developer: Person,
	source: string,
	texts: ReviewTexts,
): Promise<FinishedReview> {
	const account = await accountOf(developer);
	const [review] = await query("SELECT workspace_id, item_id FROM review WHERE id = $1", [
		reviewId,
	]);
	const workspace = review?.workspace_id;
	const itemId = review?.item_id;
	const { resultId, problemId } = await endReview(reviewId, {
		person: account,
		source,
		summary: texts.result,
	});

	const feedback = async (destination: string, state: string, body: string) => {
		const id = randomUUID();
		await query(
			`INSERT INTO feedback (id, workspace_id, review_id, item_id, person_account_id, destination, state, body,
				created_at, delivered_at)
			VALUES ($1, $2, $3, $4, $5, $6, $7::text, $8, now(), CASE WHEN $7::text = 'DELIVERED' THEN now() END)`,
			[
				id,
				workspace,
				reviewId,
				destination === "PRACTICE_PAGE" ? null : itemId,
				account,
				destination,
				state,
				body,
			],
		);
		await query(
			`INSERT INTO feedback_basis (id, workspace_id, feedback_id, result_id, person_account_id, ordinal)
			VALUES ($1, $2, $3, $4, $5, 0)`,
			[randomUUID(), workspace, id, resultId, account],
		);
		return id;
	};
	const practicePageId = await feedback("PRACTICE_PAGE", "DELIVERED", texts.practicePage);
	const conversationId = await feedback("CONVERSATION", "DELIVERED", texts.conversation);
	const onWorkId = await feedback("ON_WORK", "FAILED", texts.onWork);
	const copyId = randomUUID();
	await query(
		`INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, state, write_key, last_error, created_at)
		VALUES ($1, $2, $3, 'SUMMARY', 0, 'FAILED', $4, 'GitLab did not answer.', now())`,
		[copyId, workspace, onWorkId, copyId],
	);
	return { resultId, problemId, onWorkId, privateIds: [practicePageId, conversationId] };
}

/** A made-up commit: 40 hexadecimal digits. */
const commit = () => sha256(randomUUID()).slice(0, 40);

function sha256(text: string): string {
	return createHash("sha256").update(text).digest("hex");
}
