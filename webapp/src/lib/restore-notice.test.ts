import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { noteRestore } from "./restore-notice";

const FIRST = new Date("2026-12-01T10:00:00Z");
const SECOND = new Date("2026-12-08T10:00:00Z");

beforeEach(() => sessionStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe("noteRestore", () => {
	it("reports no change on the first read of a tab, with or without a restore", () => {
		expect(noteRestore(FIRST).changed).toBe(false);
		sessionStorage.clear();
		expect(noteRestore(undefined).changed).toBe(false);
	});

	it("reports no change while the restore stays the same", () => {
		noteRestore(FIRST);
		expect(noteRestore(FIRST).changed).toBe(false);
	});

	it("reports a change when a later restore is named", () => {
		noteRestore(FIRST);
		expect(noteRestore(SECOND).changed).toBe(true);
		expect(noteRestore(SECOND).changed).toBe(false);
	});

	it("reports a change when the first restore follows reads that named none", () => {
		noteRestore(undefined);
		expect(noteRestore(FIRST).changed).toBe(true);
	});

	it("keeps the last restore in memory when the browser refuses session storage", () => {
		vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
			throw new DOMException("denied", "SecurityError");
		});
		vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
			throw new DOMException("denied", "SecurityError");
		});
		noteRestore(FIRST);
		expect(noteRestore(FIRST).changed).toBe(false);
		expect(noteRestore(SECOND).changed).toBe(true);
	});

	it("decides from memory once the browser stops writing, so an older stored value drops nothing again", async () => {
		vi.resetModules();
		const fresh = await import("./restore-notice");
		fresh.noteRestore(FIRST);
		vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
			throw new DOMException("full", "QuotaExceededError");
		});
		expect(fresh.noteRestore(SECOND).changed).toBe(true);
		expect(fresh.noteRestore(SECOND).changed).toBe(false);
	});
});
