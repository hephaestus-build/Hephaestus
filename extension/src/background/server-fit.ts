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

// Only published candidates can identify a server that predates the use field.
const LEGACY_DISCOVERY_VERSIONS = new Set(
	[
		1, 3, 4, 5, 8, 9, 10, 12, 13, 14, 15, 16, 17, 19, 20, 21, 22, 23, 24, 25, 26, 28, 29, 30, 31,
	].map((candidate) => `1.0.0-rc.${candidate}`),
);

/**
 * Chrome can update before the server. Candidates through rc.31 advertised the registered
 * types without their use. Apply that release contract only to a wholly unclassified list
 * from those versions. A missing value in newer discovery never grants a sign-in option.
 */
export async function signInProviders(apiBase: string) {
	const rows = await publicApi.identityProviders(apiBase);
	if (rows.length === 0 || rows.some((row) => Object.hasOwn(row, "use"))) {
		return rows;
	}
	const config = discoverySchema.safeParse(
		await publicApi.runtimeConfig(new URL(apiBase).origin, AbortSignal.timeout(READ_TIMEOUT_MS)),
	);
	if (!LEGACY_DISCOVERY_VERSIONS.has(config.data?.version ?? "")) {
		return rows;
	}
	return rows.map((row): typeof row => {
		switch (row.providerType ?? "") {
			case "GITHUB":
			case "GITLAB":
			case "OIDC":
			case "FIGMA": {
				return { ...row, use: "SIGN_IN" };
			}
			case "DEV": {
				return { ...row, use: "DEV_SIGN_IN" };
			}
			default: {
				return row;
			}
		}
	});
}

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
