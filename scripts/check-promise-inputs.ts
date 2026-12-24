/**
 * Fails when `scripts/promises/workspace-inputs.ts` does not say what an input of a workspace route names. The promise
 * test that other workspaces stay hidden needs a running server, so it runs late. This check needs only
 * `server/openapi.yaml`. docs/contributor/e2e-testing.mdx § Promises says how to add an entry.
 */
import { inAWorkspace, unnamedInputs } from "./promises/workspace-inputs.ts";

if (import.meta.main) {
	const unnamed = unnamedInputs(inAWorkspace);
	for (const input of unnamed) {
		process.stderr.write(`${input}: say what it names in scripts/promises/workspace-inputs.ts\n`);
	}
	if (unnamed.length > 0) {
		process.stderr.write(
			"KIND or AT for a record, NAMES_NOTHING for anything else: docs/contributor/e2e-testing.mdx, Promises.\n",
		);
		process.exitCode = 1;
	} else {
		process.stdout.write(
			"check-promise-inputs: each input of a workspace route says what it names.\n",
		);
	}
}
