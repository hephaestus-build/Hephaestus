#!/usr/bin/env node
/**
 * TEAM_PROOF_LOGS of the team-proof drill (learning-fund/TEAM-PROOF.md § Harness, "Evidence interface"): the logs so
 * far of every Pod of the release and its sandboxes, ended ones included, one file per Pod, into the directory in the
 * first argument. The drill follows each Pod's log from its start into TEAM_PROOF_LOG_STORE, because a sandbox Pod is
 * gone before the journey asks.
 */
import { cp, mkdir } from "node:fs/promises";

const [target] = process.argv.slice(2);
const store = process.env.TEAM_PROOF_LOG_STORE;
if (target === undefined || target === "" || store === undefined || store === "") {
	throw new Error("usage: TEAM_PROOF_LOGS <directory>, inside the team-proof drill");
}
await mkdir(target, { recursive: true });
await cp(store, target, { recursive: true });
