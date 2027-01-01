// A tool gives no answer now. Nothing asks it again before this time.
export class AwayError extends Error {
	override readonly name = "AwayError";
	readonly until: number;
	constructor(until: number) {
		super("A tool gives no answer now");
		this.until = until;
	}
}
// Each try waits twice as long as the one before, up to five minutes.
export const waits = (tries: number) => Math.min(1000 * 2 ** tries, 300_000);

// Java does not do what was asked. The same request again has the same answer.
export class RefusedError extends Error {
	override readonly name = "RefusedError";
	readonly reason: string;
	constructor(reason: string) {
		super(`Refused (${reason})`);
		this.reason = reason;
	}
}
