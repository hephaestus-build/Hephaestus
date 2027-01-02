/** All promises use the same stand-in. */
import { startStandIn } from "./stand-in.ts";

let stop: (() => void) | undefined;

export async function globalSetup(): Promise<void> {
	stop = await startStandIn();
}

export function globalTeardown(): void {
	stop?.();
}
