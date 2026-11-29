#!/usr/bin/env node
/**
 * TEAM_PROOF_SQL of the team-proof drill (learning-fund/TEAM-PROOF.md § Harness, "Evidence interface"): one query
 * from stdin, run on the drill release's PostgreSQL in read-only transactions, and its rows as a JSON array on stdout.
 * The query becomes a subquery, so it is one SELECT or WITH statement with no semicolon.
 */
import { text } from "node:stream/consumers";

import { NAMESPACE, RELEASE } from "./kubernetes-cluster.ts";
import { output } from "./lib/process.ts";

const input = await text(process.stdin);
const query = input.trim().replace(/;\s*$/u, "");
if (query === "" || query.includes(";")) {
	throw new Error("TEAM_PROOF_SQL reads one query with no semicolon on stdin");
}
const rows = await output("kubectl", [
	"-n",
	NAMESPACE,
	"exec",
	`${RELEASE}-postgresql-0`,
	"-c",
	"postgresql",
	"--",
	"psql",
	"-U",
	"postgres",
	"-d",
	"hephaestus",
	"-v",
	"ON_ERROR_STOP=1",
	"-q",
	"-At",
	// Every later transaction of the session is read-only, so a write in the query fails.
	"-c",
	"SET default_transaction_read_only = on",
	"-c",
	`SELECT coalesce(json_agg(row_to_json(q)), '[]'::json) FROM (${query}) q`,
]);
process.stdout.write(`${rows.trim()}\n`);
