/** The engine lost a part of itself, for example while it stops. This says nothing about the reviewed work. */
export class InterruptedError extends Error {
	constructor(message: string, options?: ErrorOptions) {
		super(message, options);
		this.name = "InterruptedError";
	}
}
