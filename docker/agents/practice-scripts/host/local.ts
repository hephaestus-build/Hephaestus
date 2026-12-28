/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { result, type Result } from "../lib/result.ts";
import { openCapture } from "./capture.ts";
import type { BegunCall, CallEnd, ReviewInput, Server, SourcesRead } from "./contract.ts";

/** The measurement checks captured quotes and read coverage. Production admission stays in the server. */
export async function localServer(input: ReviewInput, folder: string) {
	const capture = await openCapture(folder);
	const practices = new Map(input.practices.map((practice) => [practice.key, practice]));
	const calls = new Map<string, CallEnd>();
	const results = new Map<string, Parameters<Server["save"]>[1]>();
	const logs = new Map<string, readonly string[]>();
	let finished = false;

	function getPractice(key: string) {
		const found = practices.get(key);
		if (found === undefined) {
			throw new Error(`The review has no practice ${key}.`);
		}
		return found;
	}
	const server: Server = {
		begin: async ({ key }): Promise<BegunCall> => {
			const stored = calls.get(key);
			if (stored === undefined || !("answer" in stored)) {
				return { id: key };
			}
			return { id: key, answer: { value: stored.answer, searched: stored.searched } };
		},
		end: async (id, value) => {
			calls.set(id, value);
		},
		log: async (id, value) => {
			logs.set(id, value);
		},
		evidence: async (key, values) =>
			Promise.all(values.map(async (value) => capture.checkEvidence(getPractice(key), value))),
		check: async (key, value: Result, read: SourcesRead) => {
			const absence =
				value.outcome === "NOT_MET" && value.problems.some(({ missing }) => missing !== undefined);
			if (value.outcome === "NOT_MET" && !absence) {
				return;
			}
			// Nobody reads a whole repository: only a claim that something is missing needs a search over all of it.
			const missing = getPractice(key).sources.filter(
				({ kind, required }) =>
					required && read[kind] !== "WHOLE" && (absence || kind !== "scm.repository.tree"),
			);
			return missing.length === 0
				? undefined
				: `Read the whole required source: ${missing.map(({ kind }) => kind).join(", ")}.`;
		},
		save: async (key, value) => {
			if ("failure" in value) {
				results.set(key, value);
				return;
			}
			const outcome = result.parse(value.result);
			const evidence =
				outcome.outcome === "NOT_MET"
					? outcome.problems.flatMap((problem) => problem.evidence)
					: [
							...(outcome.evidence ?? []),
							...(outcome.outcome === "MET" && outcome.example ? [outcome.example.evidence] : []),
						];
			const checked = await server.evidence(key, evidence);
			const reason = await server.check(key, outcome, value.read);
			const failures = [
				...checked.flatMap((item) => ("refused" in item ? [item.refused] : [])),
				...(reason === undefined ? [] : [reason]),
			];
			results.set(
				key,
				failures.length === 0
					? value
					: { failure: { reason: "NOT_CAPTURED", message: failures.join("\n") } },
			);
		},
		finish: async () => {
			if (results.size !== practices.size) {
				throw new Error("The review has open practices.");
			}
			finished = true;
		},
	};
	return {
		server,
		calls,
		results,
		logs,
		get finished() {
			return finished;
		},
	};
}
