import { fakeBrowser } from "@webext-core/fake-browser";
import { afterEach, describe, expect, it, vi } from "vitest";

import { versionMismatch } from "~/background/server-fit";
import { isOlderThanSupported, serverTooOldText } from "~/shared/server-version";

const manifest = vi.hoisted(() => ({ version: "1.0.0", version_name: "1.0.0-rc.9" }));
vi.mock("@wxt-dev/browser", () => ({
	browser: {
		storage: fakeBrowser.storage,
		runtime: { getManifest: () => manifest },
		management: { getSelf: async () => ({ installType: "development" }) },
	},
}));

const ORIGIN = "https://old.example.test";

const discovery = (body: Response | (() => never)) => {
	const asked: string[] = [];
	vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
		asked.push(new Request(input, init).url);
		return typeof body === "function" ? body() : body.clone();
	});
	return asked;
};

afterEach(() => {
	fakeBrowser.reset();
	vi.unstubAllGlobals();
});

describe("isOlderThanSupported", () => {
	it.each(["0.95.1", "0.99.99", "1.0.0-rc.2", "1.0.0-rc.31"])("says %s is older", (version) => {
		expect(isOlderThanSupported(version)).toBe(true);
	});

	it.each(["1.0.0", "1.4.2", "2.0.0", "DEV", "", "1.0"])("does not say %s is older", (version) => {
		expect(isOlderThanSupported(version)).toBe(false);
	});
});

describe("versionMismatch", () => {
	it("keeps a known block when discovery fails", async () => {
		discovery(Response.json({ version: "2.0.0", oldestExtensionVersion: "1.1.0" }));
		await versionMismatch(ORIGIN);
		discovery(() => {
			throw new TypeError("offline");
		});
		await expect(versionMismatch(ORIGIN)).resolves.toMatchObject({
			status: "extension-too-old",
			oldestExtension: "1.1.0",
		});
	});

	it.each(["1.0.0-rc.10", "1.0.0", "1.1.0"])(
		"requires an update for %s",
		async (oldestExtensionVersion) => {
			discovery(Response.json({ version: "1.0.0", oldestExtensionVersion }));
			await expect(versionMismatch(ORIGIN)).resolves.toStrictEqual({
				status: "extension-too-old",
				extensionVersion: "1.0.0-rc.9",
				oldestExtension: oldestExtensionVersion,
				installation: "unpacked",
			});
		},
	);

	it.each(["1.0.0-rc.9", "1.0.0-rc.2", "0.99.0", undefined, "invalid", "1".repeat(65), 42])(
		"allows the installed extension for minimum %s",
		async (oldestExtensionVersion) => {
			discovery(Response.json({ version: "1.0.0", oldestExtensionVersion }));
			await expect(versionMismatch(ORIGIN)).resolves.toBeUndefined();
		},
	);

	it("reads the discovery file at the instance's origin", async () => {
		const asked = discovery(Response.json({ version: "1.0.0" }));
		await expect(versionMismatch(ORIGIN)).resolves.toBeUndefined();
		expect(asked).toStrictEqual([`${ORIGIN}/.well-known/hephaestus.json`]);
	});

	it("names the version of an older server", async () => {
		discovery(Response.json({ version: "0.95.1" }));
		await expect(versionMismatch(ORIGIN)).resolves.toStrictEqual({
			status: "server-too-old",
			serverVersion: "0.95.1",
			oldestServer: "1.0.0",
		});
	});

	it("treats a discovery file without a version as from before 1.0", async () => {
		discovery(Response.json({ apexOrigin: ORIGIN }));
		await expect(versionMismatch(ORIGIN)).resolves.toStrictEqual({
			status: "server-too-old",
			oldestServer: "1.0.0",
		});
	});

	it.each([
		["a missing file", new Response(null, { status: 404 })],
		["a page instead of the file", new Response("<html></html>", { status: 200 })],
		["a version that is not a text", Response.json({ version: 1 })],
		["a version longer than any release", Response.json({ version: "1".repeat(65) })],
	])("claims nothing about age from %s", async (_label, response) => {
		discovery(response);
		await expect(versionMismatch(ORIGIN)).resolves.toBeUndefined();
	});

	it("claims nothing about age when the instance cannot be reached", async () => {
		discovery(() => {
			throw new TypeError("offline");
		});
		await expect(versionMismatch(ORIGIN)).resolves.toBeUndefined();
	});
});

describe("versionMismatch on a stalled host", () => {
	it("stops waiting and claims nothing about age", async () => {
		const never = Promise.withResolvers<Response>();
		vi.stubGlobal("fetch", async (input: Request) => {
			input.signal.addEventListener("abort", () => {
				never.reject(new DOMException("stalled", "AbortError"));
			});
			return never.promise;
		});
		await expect(versionMismatch(ORIGIN, 5)).resolves.toBeUndefined();
	});
});

describe("serverTooOldText", () => {
	it("does not guess a version that the server did not name", () => {
		expect(serverTooOldText({ instanceHost: "old.example.test", oldestServer: "1.0.0" })).toContain(
			"runs a version older than 1.0.0",
		);
	});
});
