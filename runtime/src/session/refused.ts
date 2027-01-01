// Java does not do what was asked. The same request again has the same answer.
export class RefusedError extends Error {
	override readonly name = "RefusedError";
	readonly reason: string;
	constructor(reason: string) {
		super(`Refused (${reason})`);
		this.reason = reason;
	}
}
