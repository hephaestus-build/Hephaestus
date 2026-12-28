import { setTimeout as sleep } from "node:timers/promises";

import { GATEWAY_RECONNECT_MS, untilGatewayTakes } from "./gateway-connection.ts";
import { diagnose, errorKind } from "./pi-diagnostics.ts";
import { errorText } from "./pi-error-text.ts";
import {
	answerText,
	causeText,
	isRetryableStatus,
	isTimeoutAbort,
	retrying,
} from "./pi-runner-retry.ts";
import { OUTCOMES } from "./work/practice-scripts/lib/core/contract.ts";
import { z } from "./work/practice-scripts/lib/core/practice-script.ts";

/** Validate admission identity and outcome. */
export const admittedResultSchema = z
	.looseObject({
		resultId: z.uuid(),
		practiceSlug: z.string().min(1),
		outcome: z.enum(OUTCOMES),
		evidence: z.looseObject({ citations: z.array(z.looseObject({})) }),
		problems: z.array(
			z.looseObject({ id: z.string().min(1), citations: z.array(z.looseObject({})) }),
		),
	})
	.refine((result) => (result.outcome === "NOT_MET") === result.problems.length > 0, {
		error: "Only NOT_MET results have problems",
	});

export const admissionResponseSchema = z.looseObject({
	contractVersion: z.literal(4),
	admissionDigest: z.string().regex(/^[0-9a-f]{64}$/u),
	admitted: z.array(admittedResultSchema),
	withheld: z.array(z.object({ practiceSlug: z.string(), reason: z.string() })),
});

export function parseAdmission(value: unknown) {
	const response = admissionResponseSchema.parse(value);
	if (response.withheld.length > 0) {
		const reasons = [...new Set(response.withheld.map((entry) => entry.reason))].toSorted();
		diagnose("admission.withheld", {
			withheld: response.withheld.length,
			reasons: reasons.join(","),
		});
	}
	return { results: response.admitted, digest: response.admissionDigest };
}
type Admission = ReturnType<typeof parseAdmission>;

// A timeout can leave verification active; retry only interrupted transport or retryable HTTP responses.
const ADMISSION_ATTEMPT_TIMEOUT_MS = 10 * 60_000;
const ADMISSION_ATTEMPTS = 4;
export function isAdmissionRefusal(error: unknown): boolean {
	return error instanceof Error && error.name === "AdmissionRefusedError";
}
export class AdmissionUnreachableError extends Error {
	name = "AdmissionUnreachableError";
}
const SERVER_ERROR = "AdmissionServerError";

/** The server answered with its own error. That is a defect to report, not an outage to wait out. */
export function isAdmissionServerError(error: unknown): error is Error {
	return error instanceof Error && error.name === SERVER_ERROR;
}

function admissionServerError(message: string): Error {
	const error = new Error(message);
	error.name = SERVER_ERROR;
	return error;
}
export type AdmissionFetch = (body: string, signal: AbortSignal) => Promise<Response>;
async function postAdmission(
	body: string,
	send: AdmissionFetch,
	patience: AbortSignal,
): Promise<unknown> {
	let response: Response;
	for (let busy = 1; ; busy += 1) {
		try {
			// A refused connection reached no server; each new connection gets its own attempt timeout. The end of the
			// work also ends a call in flight, so the sandbox's deadline never stops the runner mid-call.
			response = await untilGatewayTakes(
				async () =>
					send(
						body,
						AbortSignal.any([AbortSignal.timeout(ADMISSION_ATTEMPT_TIMEOUT_MS), patience]),
					),
				patience,
				(waits) => {
					if (Number.isInteger(Math.log2(waits))) {
						diagnose("gateway.waiting", { waits });
					}
				},
			);
		} catch (error) {
			if (patience.aborted) {
				// The work ended before the gateway took or answered the call. The attempt ends retryable, and the next one
				// sends the same recorded request again.
				throw new AdmissionUnreachableError(
					`result admission did not reach the gateway before the work ended: ${errorText(error)}`,
				);
			}
			if (isTimeoutAbort(error)) {
				// The server is still verifying; a second attempt would only queue the same work behind it.
				throw new Error(
					`result admission did not answer within ${ADMISSION_ATTEMPT_TIMEOUT_MS}ms`,
					{
						cause: error,
					},
				);
			}
			// Node reports every transport failure as `TypeError: fetch failed`; only the cause says which
			// one it was, and a report that has just the message cannot tell a restart from a wrong URL.
			throw new AdmissionUnreachableError(
				`result admission could not be sent: ${errorText(error)}${causeText(error)}`,
			);
		}
		// A 503 says the server could not finish the call: a write waited past its lock bound, or the server lost its
		// database connection. Each route accepts an identical replay, so like a refused connection the call is sent again
		// every second until the work ends.
		if (response.status !== 503 || patience.aborted) {
			break;
		}
		// The status is known; a body that already failed must not turn the wait into another failure.
		await response.body?.cancel().catch(() => undefined);
		if (Number.isInteger(Math.log2(busy))) {
			diagnose("gateway.waiting", { waits: busy });
		}
		try {
			await sleep(GATEWAY_RECONNECT_MS, undefined, { signal: patience });
		} catch {
			break;
		}
	}
	if (isRetryableStatus(response.status)) {
		throw new AdmissionUnreachableError(`result admission failed: HTTP ${response.status}`);
	}
	if (response.status >= 500) {
		throw admissionServerError(
			`result admission failed on the server: HTTP ${response.status} — ${await answerText(response)}`,
		);
	}
	if (!response.ok) {
		// The server has decided, and it said why. Asking again puts the same question, so the run ends
		// here — with the reason in the transcript, which is the only place a reader can find it.
		const error = new Error(
			`result admission was refused: HTTP ${response.status} — ${await answerText(response)}`,
		);
		if (response.status === 422) {
			error.name = "AdmissionRefusedError";
		}
		throw error;
	}
	try {
		return await response.json();
	} catch (error) {
		// A server that dies while writing its answer ends the body mid-stream. The admission may well
		// have been recorded; asking again replays it rather than admitting it twice.
		throw new AdmissionUnreachableError(
			`result admission answer was cut short: ${errorText(error)}${causeText(error)}`,
		);
	}
}

/**
 * @param patience ends with the work that the call serves. Until then a refused connection waits for the gateway;
 * after it, a refused connection counts as one unreachable attempt.
 */
async function sendRecorded(
	request: unknown,
	send: AdmissionFetch,
	patience: AbortSignal,
): Promise<unknown> {
	const body = JSON.stringify(request);
	const response: unknown = await retrying(
		async () => postAdmission(body, send, patience),
		// After the work's end, every attempt would end the same way at once.
		(error) => error instanceof AdmissionUnreachableError && !patience.aborted,
		{ attempts: ADMISSION_ATTEMPTS },
		(attempt, error, delayMs) => {
			diagnose("admission.retrying", {
				attempt,
				attempts: ADMISSION_ATTEMPTS,
				error: errorKind(error),
				delay_ms: delayMs,
			});
		},
	);
	return response;
}

export async function admit(
	request: unknown,
	send: AdmissionFetch,
	patience: AbortSignal,
): Promise<Admission> {
	return parseAdmission(await sendRecorded(request, send, patience));
}

export async function stagePractice(
	practiceSlug: string,
	request: unknown,
	send: AdmissionFetch,
	patience: AbortSignal,
): Promise<void> {
	const receipt = z.object({
		practiceSlug: z.literal(practiceSlug),
		digest: z.string().regex(/^[0-9a-f]{64}$/u),
	});
	receipt.parse(await sendRecorded(request, send, patience));
}

/** The gateway records a replaced practice before the runner skips its session. */
export async function startPractice(
	practiceSlug: string,
	send: AdmissionFetch,
	patience: AbortSignal,
): Promise<boolean> {
	const receipt = z.object({ practiceSlug: z.literal(practiceSlug), current: z.boolean() });
	return receipt.parse(await sendRecorded({ practiceSlug }, send, patience)).current;
}

const resultCheckSchema = z.object({
	practiceSlug: z.string(),
	correctable: z.boolean(),
	refusals: z.array(z.object({ reason: z.string().min(1), message: z.string() })),
});

/** What admission would refuse of a result that one correction can answer, and whether this check grants it. */
export type ResultCheck = z.infer<typeof resultCheckSchema>;

/**
 * Asks admission, read-only, what it would refuse of one result before the runner keeps it. A check that gets no answer,
 * from a transport failure or its timeout, is sent once more: the server answers a repeat of the same result as it
 * answered the first, so a grant that a lost answer recorded is not lost. An answer that is not ok is final. A check
 * that does not answer leaves the result to staging, which admits or withholds it as before.
 */
export async function checkPractice(
	practiceSlug: string,
	request: unknown,
	send: AdmissionFetch,
	timeoutMs: number,
): Promise<ResultCheck> {
	const body = JSON.stringify(request);
	let response: Response;
	try {
		response = await send(body, AbortSignal.timeout(timeoutMs));
	} catch {
		response = await send(body, AbortSignal.timeout(timeoutMs));
	}
	if (!response.ok) {
		throw new Error(`result check answered ${response.status}`);
	}
	const check = resultCheckSchema.parse(await response.json());
	if (check.practiceSlug !== practiceSlug) {
		throw new Error("result check answered for another practice");
	}
	return check;
}
