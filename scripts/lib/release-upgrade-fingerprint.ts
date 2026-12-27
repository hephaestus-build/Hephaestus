/** Release-test projections for the supported database history. */
export interface PreservedPeopleIds {
	accounts: readonly string[];
	identities: readonly string[];
}

function ids(values: readonly string[]): string {
	if (values.some((value) => !/^[1-9][0-9]*$/u.test(value))) {
		throw new TypeError("Preserved people ids must be positive decimal strings");
	}
	return values.length === 0 ? "NULL" : values.join(",");
}

/** The team of an identity, under the name that the database has before the upgrade or after it. */
const teamOf = (identity: string) =>
	`COALESCE(to_jsonb(${identity}) ->> 'provider_team_id', to_jsonb(${identity}) ->> 'team_key')`;

/** Existing accounts and identities must survive; new unclaimed people may be added. */
export function preservationSql(preserved: PreservedPeopleIds): string {
	const accounts = ` WHERE id IN (${ids(preserved.accounts)})`;
	const identities = ` WHERE id IN (${ids(preserved.identities)})`;
	return `SELECT kind || '|' || value FROM (
     SELECT 'account' AS kind, concat_ws('|', id, display_name, app_role, status) AS value FROM account${accounts}
     UNION ALL SELECT 'identity', concat_ws('|', id, account_id, provider_id, provider_user_key,
      ${teamOf("identity")}, linked_at, last_login_at, disabled_at, linked_via) FROM identity${identities}
     UNION ALL SELECT 'user', concat_ws('|', id, provider_id, native_id, login, type) FROM "user"
     UNION ALL SELECT 'workspace', concat_ws('|', w.id, w.slug, w.display_name,w.account_login,w.account_type,w.status) FROM workspace w
     UNION ALL SELECT DISTINCT 'membership', concat_ws('|', m.workspace_id, u.provider_id, u.native_id,
      m.role, m.hidden, 'ACTIVE')
      FROM membership m JOIN identity i ON i.account_id=m.account_id AND ${teamOf("i")}=''
      JOIN "user" u ON u.provider_id=i.provider_id AND u.native_id::text=i.provider_user_key
      WHERE m.left_at IS NULL AND upper(u.type)='USER'
     UNION ALL SELECT 'connection', concat_ws('|',id,workspace_id,kind,
      CASE state WHEN 'UNINSTALLED' THEN 'DISCONNECTED' ELSE state END) FROM connection
     ) fixture ORDER BY kind,value;`;
}

/** The kind and first id of each row that only one fingerprint holds, and so no name and no login. */
export function changedRows(before: string, after: string): string[] {
	const earlier = new Set(before.split("\n"));
	const later = new Set(after.split("\n"));
	const changed = [...earlier.symmetricDifference(later)].flatMap((row) => {
		const found =
			/^(?<kind>account|identity|user|workspace|membership|connection)\|(?<id>\d+)/u.exec(row);
		return found?.groups ? [Object.values(found.groups).join(" ")] : [];
	});
	return [...new Set(changed)].toSorted();
}

/** How a migration that an event trigger was to stop after `applied` of `pending` new change sets ended. */
export type PartialMigration =
	| { readonly kind: "stopped"; readonly reached: number }
	| { readonly kind: "complete" }
	| { readonly kind: "failed"; readonly reason: string };

export function partialMigration(
	exitStatus: number | null,
	stoppedByTrigger: boolean,
	reached: number,
	applied: number,
	pending: number,
): PartialMigration {
	// The trigger fires only on DDL, so a migration without DDL after change set `applied` runs to the end.
	if (exitStatus === 0) {
		return reached === pending
			? { kind: "complete" }
			: { kind: "failed", reason: `it exited 0 after ${reached} of ${pending} change sets` };
	}
	if (!stoppedByTrigger) {
		return { kind: "failed", reason: "it failed for another reason than the test trigger" };
	}
	if (reached < applied || reached >= pending) {
		return {
			kind: "failed",
			reason: `it stopped after ${reached} of ${pending} change sets, expected ${applied} or more`,
		};
	}
	return { kind: "stopped", reached };
}
