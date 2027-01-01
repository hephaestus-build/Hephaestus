import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { Client } from "pg";

import { seedIdentity } from "./e2e-setup.ts";
import { asString } from "./lib/json.ts";

void test("identity seeding uses the migrated PostgreSQL ownership and erasure constraints", async (context) => {
	const target = new URL(asString(process.env.E2E_TEST_DATABASE_URL, "database URL"));
	target.username = asString(process.env.E2E_TEST_DATABASE_USER, "database user");
	target.password = asString(process.env.E2E_TEST_DATABASE_PASSWORD, "database password");
	const database = new Client({ connectionString: target.href });
	try {
		await database.connect();
		await database.query(`
			INSERT INTO organization(id,name,host) VALUES(986600,'Seed organization','localhost');
            SET hephaestus.organization_id='986600';
            INSERT INTO integration_server(type,server_url) VALUES('GITHUB','https://github.com');
            INSERT INTO account(id,display_name,status,app_role)
			VALUES(986601,'Seed owner','ACTIVE','USER'),(986602,'Other owner','ACTIVE','USER')
		`);
		const provider = await database.query<{ id: string }>(
			"SELECT id::text FROM integration_server WHERE type='GITHUB' AND server_url='https://github.com'",
		);
		const serverId = provider.rows[0]?.id;
		assert.ok(serverId !== undefined);
		await context.test("refuses an account from another host", async () => {
			await database.query(
				"INSERT INTO organization(id,name,host) VALUES(986603,'Other organization','other.test')",
			);
			await assert.rejects(
				seedIdentity(database, { provider: "github", appUrl: "http://other.test" }, 986_601, {
					scmOrigin: "https://github.com",
					scmId: 986_619,
					scmLogin: "available-actor",
				}),
				/different databases/u,
			);
			const identities = await database.query("SELECT id FROM identity WHERE account_id=986601");
			assert.deepEqual(identities.rows, []);
		});
		await context.test("links an available identity to the selected account", async () => {
			const userId = await seedIdentity(
				database,
				{ provider: "github", appUrl: "http://localhost" },
				986_601,
				{
					scmOrigin: "https://github.com",
					scmId: 986_619,
					scmLogin: "available-actor",
				},
			);
			const linked = await database.query<{ account_id: string }>(
				"SELECT account_id::text FROM identity WHERE server_id=$1 AND provider_user_key='986619' AND disabled_at IS NULL",
				[serverId],
			);
			assert.deepEqual(linked.rows, [{ account_id: "986601" }]);
			const actor = await database.query<{ login: string }>(
				"SELECT login FROM provider_user WHERE id=$1",
				[userId],
			);
			assert.deepEqual(actor.rows, [{ login: "available-actor" }]);
		});
		for (const [index, refusal] of ["disabled", "erased", "foreign"].entries()) {
			await context.test(
				`refuses ${refusal} identities without changing their stored facts`,
				async () => {
					const scmId = 986_610 + index;
					await database.query(
						`INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES($1,$2,$3,'USER')`,
						[scmId, serverId, `retained-${scmId}`],
					);
					if (refusal === "erased") {
						await database.query(
							"INSERT INTO identity_restriction(id,server_id,provider_user_key,kind) VALUES($1,$2,$3,'ERASED')",
							[randomUUID(), serverId, String(scmId)],
						);
					} else {
						await database.query(
							`INSERT INTO identity(account_id,server_id,provider_user_key,linked_via,disabled_at)
						 VALUES($1,$2,$3,'SIGN_IN',CASE WHEN $4 THEN now() END)`,
							[
								refusal === "foreign" ? 986_602 : 986_601,
								serverId,
								String(scmId),
								refusal === "disabled",
							],
						);
					}
					const facts = async () =>
						database.query<{ kind: string; facts: string }>(`
					SELECT 'identity' AS kind,to_jsonb(i)::text AS facts FROM identity i
					UNION ALL SELECT 'restriction',to_jsonb(r)::text FROM identity_restriction r
					UNION ALL SELECT 'actor',to_jsonb(u)::text FROM provider_user u
					ORDER BY kind,facts
				`);
					const before = await facts();
					await assert.rejects(
						seedIdentity(database, { provider: "github", appUrl: "http://localhost" }, 986_601, {
							scmOrigin: "https://github.com",
							scmId,
							scmLogin: "changed-actor",
						}),
					);
					const after = await facts();
					assert.deepEqual(after.rows, before.rows);
				},
			);
		}
	} finally {
		await database.end();
	}
});
