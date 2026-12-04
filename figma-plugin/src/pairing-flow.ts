import type {
	Connection,
	HostKind,
	HostResult,
	PairingRequest,
	PendingPairing,
} from "./pairing-data.ts";
import { canWait, POLL_INTERVAL_MS, pollStep, type CodePair } from "./pairing.ts";

export type PairingState =
	| {
			kind:
				| "IDLE"
				| "CREATING"
				| "CREATE_FAILED"
				| "RATE_LIMITED"
				| "NO_WEB_CRYPTO"
				| "EXPIRED"
				| "ENDED"
				| "FAILED";
	  }
	| { kind: "WAITING"; pending: PendingPairing }
	| { kind: "CONNECTED"; grant: Connection };

interface PairingFlowOptions {
	codePair: () => Promise<CodePair>;
	create: (hostKind: HostKind, challenge: string) => Promise<HostResult<PairingRequest>>;
	redeem: (pending: PendingPairing) => Promise<HostResult<Connection>>;
	now: () => number;
	schedule: (run: () => void | Promise<void>, delay: number) => () => void;
	open: (id: string) => void;
	render: (state: PairingState) => void;
}

export function createPairingFlow(options: PairingFlowOptions) {
	let state: PairingState = { kind: "IDLE" };
	let clearTimer: (() => void) | undefined;

	function show(next: PairingState) {
		clearTimer?.();
		state = next;
		options.render(state);
	}

	function wait(waiting: Extract<PairingState, { kind: "WAITING" }>, delay: number) {
		const expiresAt = Date.parse(waiting.pending.expiresAt);
		const now = options.now();
		clearTimer?.();
		clearTimer = canWait(now, delay, expiresAt)
			? options.schedule(async () => poll(waiting), delay)
			: options.schedule(() => show({ kind: "EXPIRED" }), Math.max(0, expiresAt - now));
	}

	async function poll(waiting: Extract<PairingState, { kind: "WAITING" }>) {
		if (state !== waiting) {
			return;
		}
		const expiresAt = Date.parse(waiting.pending.expiresAt);
		const remaining = expiresAt - options.now();
		if (remaining <= 0) {
			show({ kind: "EXPIRED" });
			return;
		}
		clearTimer = options.schedule(() => show({ kind: "EXPIRED" }), remaining);
		try {
			const answer = await options.redeem(waiting.pending);
			if (state !== waiting) {
				return;
			}
			if (options.now() >= expiresAt) {
				show({ kind: "EXPIRED" });
			} else if (answer.kind === "OK") {
				show({ kind: "CONNECTED", grant: answer.data });
			} else {
				const step = pollStep(answer.status, answer.type, answer.retryAfter, options.now());
				if (step.kind === "WAIT") {
					wait(waiting, step.afterMs);
				} else {
					show({ kind: step.kind === "ENDED" ? "ENDED" : "FAILED" });
				}
			}
		} catch {
			if (state === waiting) {
				show({ kind: "FAILED" });
			}
		}
	}

	return {
		async start(hostKind: HostKind) {
			if (
				state.kind === "CREATING" ||
				state.kind === "WAITING" ||
				state.kind === "CONNECTED" ||
				state.kind === "RATE_LIMITED"
			) {
				return;
			}
			show({ kind: "CREATING" });
			try {
				const { verifier, challenge } = await options.codePair();
				const answer = await options.create(hostKind, challenge);
				if (answer.kind === "PROBLEM") {
					const step = pollStep(answer.status, answer.type, answer.retryAfter, options.now());
					if (answer.status === 429 && step.kind === "WAIT") {
						show({ kind: "RATE_LIMITED" });
						clearTimer = options.schedule(() => show({ kind: "CREATE_FAILED" }), step.afterMs);
					} else {
						show({ kind: "CREATE_FAILED" });
					}
					return;
				}
				if (options.now() >= Date.parse(answer.data.expiresAt)) {
					show({ kind: "EXPIRED" });
					return;
				}
				const waiting = { kind: "WAITING", pending: { ...answer.data, verifier } } as const;
				show(waiting);
				options.open(waiting.pending.pairingId);
				wait(waiting, POLL_INTERVAL_MS);
			} catch (error) {
				show({
					kind:
						error instanceof Error && error.message === "NO_WEB_CRYPTO"
							? "NO_WEB_CRYPTO"
							: "CREATE_FAILED",
				});
			}
		},
		reopen() {
			if (state.kind === "WAITING") {
				options.open(state.pending.pairingId);
			}
		},
		cancel() {
			if (state.kind === "WAITING") {
				show({ kind: "IDLE" });
			}
		},
	};
}
