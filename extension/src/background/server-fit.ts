import { browser } from "@wxt-dev/browser";
import { z } from "zod";

import { publicApi } from "~/background/api";
import { readExtensionBlock, writeExtensionBlock } from "~/background/storage";
import type { ServerTooOld } from "~/shared/rpc";
import {
	type ExtensionTooOld,
	extensionIsOlder,
	isOlderThanSupported,
	OLDEST_SERVER_VERSION,
} from "~/shared/server-version";

const discoverySchema = z.object({
	version: z.string().max(64).optional(),
	oldestExtensionVersion: z.preprocess(
		(value) => (typeof value === "string" && value.length <= 64 ? value : undefined),
		z.string().optional(),
	),
});

async function installation(): Promise<ExtensionTooOld["installation"]> {
	try {
		const { installType } = await browser.management.getSelf();
		if (installType === "admin") {
			return "managed";
		}
		if (installType === "development") {
			return "unpacked";
		}
	} catch {
		// Chrome can withhold installation details.
	}
	return "unknown";
}

type VersionMismatch = ExtensionTooOld | ({ status: "server-too-old" } & ServerTooOld);

const READ_TIMEOUT_MS = 3000;

/**
 * A missing server version dates the file to 1.0.0-rc.1 or earlier. A missing extension minimum
 * leaves the installed extension eligible. Keep a known block on a failed read until discovery
 * answers again. The wait is short because sign-in and the report wait for it.
 */
export async function versionMismatch(
	origin: string,
	timeoutMs = READ_TIMEOUT_MS,
): Promise<VersionMismatch | undefined> {
	let body: unknown;
	try {
		body = await publicApi.runtimeConfig(origin, AbortSignal.timeout(timeoutMs));
	} catch {
		return readExtensionBlock(origin);
	}
	const discovery = discoverySchema.safeParse(body);
	if (!discovery.success) {
		return readExtensionBlock(origin);
	}
	const { version, oldestExtensionVersion } = discovery.data;
	if (oldestExtensionVersion !== undefined) {
		const manifest = browser.runtime.getManifest();
		const extensionVersion = manifest.version_name ?? manifest.version;
		if (extensionIsOlder(extensionVersion, oldestExtensionVersion)) {
			const mismatch: ExtensionTooOld = {
				status: "extension-too-old",
				extensionVersion,
				oldestExtension: oldestExtensionVersion,
				installation: await installation(),
			};
			await writeExtensionBlock(origin, mismatch);
			return mismatch;
		}
	}
	await writeExtensionBlock(origin);
	if (version === undefined) {
		return { status: "server-too-old", oldestServer: OLDEST_SERVER_VERSION };
	}
	return isOlderThanSupported(version)
		? { status: "server-too-old", serverVersion: version, oldestServer: OLDEST_SERVER_VERSION }
		: undefined;
}
