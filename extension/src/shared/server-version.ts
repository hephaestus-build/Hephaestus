import { z } from "zod";

/**
 * The oldest server this extension supports. Chrome updates the extension on its own, ahead of a
 * self-hosted server, so a 1.y extension calls only what this release offers, or handles the 404.
 * `background/older-server.test.ts` holds it to that. Raise this only in a major release.
 */
export const OLDEST_SERVER_VERSION = "1.0.0";

const SERVER_RELEASE = /^(?<major>\d+)\.(?<minor>\d+)\.(?<patch>\d+)(?:[-+].*)?$/u;
const EXTENSION_RELEASE =
	/^(?<major>\d+)\.(?<minor>\d+)\.(?<patch>\d+)(?:-rc\.(?<candidate>\d+))?(?:\+[\w.-]+)?$/u;

function parts(version: string, countCandidates: boolean): number[] | undefined {
	const groups = (countCandidates ? EXTENSION_RELEASE : SERVER_RELEASE).exec(version)?.groups;
	if (groups === undefined) {
		return undefined;
	}
	const release = [Number(groups.major), Number(groups.minor), Number(groups.patch)];
	if (countCandidates) {
		release.push(groups.candidate === undefined ? Infinity : Number(groups.candidate));
	}
	return release;
}

function older(version: string, minimum: string, countCandidates: boolean): boolean {
	const found = parts(version, countCandidates);
	const oldest = parts(minimum, countCandidates);
	if (found === undefined || oldest === undefined) {
		return false;
	}
	const difference = found.map((part, index) => part - (oldest[index] ?? 0)).find(Boolean);
	return difference !== undefined && difference < 0;
}

/** A server candidate that names its version counts as its release. */
export function isOlderThanSupported(version: string): boolean {
	return older(version, OLDEST_SERVER_VERSION, false);
}

/** An extension candidate precedes its final release. */
export function extensionIsOlder(version: string, minimum: string): boolean {
	return older(version, minimum, true);
}

/** Says what is true about a server the extension does not support, and who can change it. */
export function serverTooOldText(facts: {
	instanceHost: string;
	serverVersion?: string;
	oldestServer: string;
}): string {
	const age =
		facts.serverVersion === undefined
			? `runs a version older than ${facts.oldestServer}`
			: `runs version ${facts.serverVersion}`;
	return `Hephaestus on ${facts.instanceHost} ${age}. This extension needs version ${facts.oldestServer} or newer. Chrome updates the extension on its own, so ask your instance operator to upgrade the server.`;
}

export const extensionTooOldSchema = z.object({
	status: z.literal("extension-too-old"),
	extensionVersion: z.string(),
	oldestExtension: z.string(),
	installation: z.enum(["managed", "unpacked", "unknown"]),
});
export type ExtensionTooOld = z.infer<typeof extensionTooOldSchema>;

export const EXTENSION_TOO_OLD = "This extension is too old for this server";

export function extensionTooOldText(facts: ExtensionTooOld & { instanceHost: string }): string {
	const version = `You have extension version ${facts.extensionVersion}. Hephaestus on ${facts.instanceHost} needs extension version ${facts.oldestExtension} or newer.`;
	switch (facts.installation) {
		case "managed": {
			return `${version} Ask your organization to update the extension in Chrome.`;
		}
		case "unpacked": {
			return `${version} Get a newer package from your Hephaestus admins. Replace the contents of the same folder and reload the extension on chrome://extensions.`;
		}
		case "unknown": {
			return `${version} If you loaded the package yourself, get a newer one from your Hephaestus admins and reload it in Chrome. If your organization manages the extension, ask them to update it.`;
		}
	}
}
