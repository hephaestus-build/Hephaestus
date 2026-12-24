/** What all promises share: the stand-in, and an instance that may write to a provider. */
import { Person } from "./server.ts";
import { startStandIn } from "./stand-in.ts";

let stop: (() => void) | undefined;

export async function globalSetup(): Promise<void> {
	stop = await startStandIn();
	// An instance starts in Silent Mode, and then no comment would leave it. The setting is one for all workspaces, so a
	// promise about silence turns off its own workspace.
	const admin = await Person.signIn("silence", { instanceAdmin: true });
	await admin.change("/admin/settings", { engaged: false }, "/silent-mode");
}

export function globalTeardown(): void {
	stop?.();
}
