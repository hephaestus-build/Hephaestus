import { foldedReviewOptions } from "./bounded-text.ts";
import type { Candidate, ReviewOptions } from "./contract.ts";
import { registerDomainAccess } from "./domain-access.ts";
import {
	MAX_LOG_CHARS,
	type ChildJob,
	type ProgramJob,
	type ReadRequest,
	type ReadValues,
} from "./ipc.ts";
import type { DeclaredInputs, Evidence, PracticeScriptContext } from "./practice-script.ts";

export interface ProgramPort {
	read: <R extends ReadRequest>(request: R) => Promise<ReadValues[R["op"]]>;
	review: (options: ReviewOptions | undefined) => Promise<Candidate>;
	log: (text: string) => void;
	abortSignal: AbortSignal;
}

/** Names each input instead of copying them all: a script is foreign code, and the host holds more than it declares. */
export function declaredInputs(inputs: DeclaredInputs): DeclaredInputs {
	const { contractVersion, kind, item, about, practice, scope, review } = inputs;
	return { contractVersion, kind, item, about, practice, scope, review };
}

export const evidenceOf = (read: ProgramPort["read"]): Evidence => ({
	record: async (name) => read({ op: "record", name }),
	citeRecord: async (name, startLine, endLine) =>
		read({
			op: "cite",
			source: "record",
			name,
			startLine,
			...(endLine === undefined ? {} : { endLine }),
		}),
});

export function programContext(
	job: ProgramJob | ChildJob,
	port: ProgramPort,
): PracticeScriptContext {
	const context: PracticeScriptContext = {
		...declaredInputs(job.inputs),
		evidence: evidenceOf(port.read),
		now: job.now,
		abortSignal: port.abortSignal,
		log: (text) => port.log(text.slice(0, MAX_LOG_CHARS)),
		review: Object.assign(
			async (options?: ReviewOptions): Promise<Candidate> =>
				port.review(foldedReviewOptions(options)),
			job.inputs.review,
		),
	};
	registerDomainAccess(context, job.files, port);
	return context;
}
