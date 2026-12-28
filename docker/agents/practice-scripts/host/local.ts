/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { DIFF_SOURCE } from "../kits/scm/sources.ts";
import { result, type Result } from "../lib/result.ts";
import { openCapture } from "./capture.ts";
import type {
	BegunCall,
	CallEnd,
	CheckedEvidence,
	ReviewInput,
	Server,
	SourcesRead,
} from "./contract.ts";

const MISSING_PART =
	"Only a part of this was captured, so nothing can be called missing. If it decides, answer COULD_NOT_DETERMINE and ask for it.";

/** The measurement checks captured quotes and read coverage. Production admission stays in the server. */
export async function localServer(input: ReviewInput, folder: string) {
	const capture = await openCapture(folder);
	const practices = new Map(input.practices.map((practice) => [practice.key, practice]));
	const calls = new Map<string, CallEnd>();
	const results = new Map<string, Parameters<Server["save"]>[1]>();
	const logs = new Map<string, Parameters<Server["log"]>[1]>();
	let finished = false;

	function getPractice(key: string) {
		const found = practices.get(key);
		if (found === undefined) {
			throw new Error(`The review has no practice ${key}.`);
		}
		return found;
	}
	function notRead(key: string, value: Result, read: SourcesRead): string | undefined {
		const absence =
			value.outcome === "NOT_MET" && value.problems.some(({ missing }) => missing !== undefined);
		const sources = getPractice(key).sources.filter(({ kind, required }) => {
			if (kind === "scm.repository.tree" && input.scope !== "SCAN") {
				return absence && required && (read[kind]?.searched?.length ?? 0) === 0;
			}
			const state = read[kind]?.state;
			if (kind === DIFF_SOURCE && state === "LISTED" && value.outcome === "DOES_NOT_APPLY") {
				return capture.entriesCutOff(kind);
			}
			return (
				(state !== undefined || (required && value.outcome !== "DOES_NOT_APPLY")) &&
				state !== "WHOLE"
			);
		});
		if (sources.length > 0) {
			return `Read the whole source: ${sources.map(({ kind }) => kind).join(", ")}.`;
		}
		if (
			value.outcome === "DOES_NOT_APPLY" &&
			!Object.entries(read).some(
				([kind, { state }]) =>
					state === "WHOLE" ||
					(state === "LISTED" && kind === DIFF_SOURCE && !capture.entriesCutOff(kind)),
			)
		) {
			return "Read at least one source.";
		}
		return undefined;
	}
	const server: Server = {
		begin: async ({ key, kind }): Promise<BegunCall> => {
			const stored = calls.get(key);
			if (kind === "WORKFLOW" || stored === undefined || !("answer" in stored)) {
				return { id: key };
			}
			return {
				id: key,
				answer: { value: stored.answer, searched: stored.searched, tokens: stored.tokens ?? 0 },
			};
		},
		start: async () => undefined,
		end: async (id, value) => {
			calls.set(id, value);
			return "answer" in value
				? { value: value.answer, searched: value.searched, tokens: value.tokens ?? 0 }
				: undefined;
		},
		log: async (id, value) => {
			logs.set(id, value);
		},
		evidence: async (key, values) => {
			const practice = getPractice(key);
			const read = new Map<string, Promise<CheckedEvidence>>();
			return Promise.all(
				values.map(async (value) => {
					const identity = JSON.stringify(value);
					const found = read.get(identity) ?? capture.checkEvidence(practice, value);
					read.set(identity, found);
					return found;
				}),
			);
		},
		check: async (key, value) => {
			if (value.outcome !== "NOT_MET") {
				return;
			}
			const missingEvidence = value.problems.flatMap(({ missing, evidence }) =>
				missing === undefined ? [] : evidence,
			);
			const places =
				missingEvidence.length === 0 ? [] : await server.evidence(key, missingEvidence);
			return places.some(
				(item) =>
					"place" in item &&
					item.place.source !== "scm.linked-work-items" &&
					capture.capturedPart(item.place.source),
			)
				? MISSING_PART
				: undefined;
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
			const refused = checked.flatMap((item) => ("refused" in item ? [item.refused] : []));
			const unread =
				(await server.check(key, outcome, value.read["scm.repository.tree"]?.searched ?? [])) ??
				notRead(key, outcome, value.read);
			if (refused.length > 0) {
				results.set(key, { failure: { reason: "NOT_CAPTURED", message: refused.join("\n") } });
			} else if (unread === undefined) {
				results.set(key, value);
			} else {
				results.set(key, { failure: { reason: "NOT_READ", message: unread } });
			}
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
