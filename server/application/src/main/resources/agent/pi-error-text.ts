/**
 * `catch` binds `unknown`, and every diagnostic in the runners wants a line. A rejected SDK promise
 * is often a message-carrying object rather than an Error, so reading `.message` off both is what
 * keeps a real reason out of `[object Object]`.
 */
export function errorText(e: unknown): string {
	if (e instanceof Error) {
		return e.message;
	}
	if (typeof e === "object" && e !== null && "message" in e && typeof e.message === "string") {
		return e.message;
	}
	return String(e);
}

/** The steps of a result check that read the host's files. The sandbox driver loads this module, so it imports none. */
export type VerificationStep = "verify_citation" | "prove_searches" | "measure_coverage";

/** A verification step that the host could not run, such as a read of a captured file. It says nothing about the result. */
export class HostCheckError extends Error {
	override name = "HostCheckError";
	readonly step: VerificationStep;

	constructor(step: VerificationStep, cause: unknown) {
		super(`host_check_failed (${step}). The host could not finish this check.`, { cause });
		this.step = step;
	}
}
