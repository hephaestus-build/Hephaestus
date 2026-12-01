import { afterEach, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import { deferred } from "@/test/async";
import { FakeEventSource } from "@/test/fake-event-source";

import { openEventStream } from "./event-stream";

/** Longer than the longest backoff, jitter included. */
const PAST_BACKOFF_MS = 31_000;

function open(canReconnect?: () => Promise<boolean>) {
	const onPausedChange = vi.fn();
	onTestFinished(
		openEventStream("https://hephaestus.test/events", {
			events: {},
			onPausedChange,
			...(canReconnect === undefined ? {} : { canReconnect }),
		}),
	);
	return onPausedChange;
}

describe("openEventStream after the server refuses it", () => {
	beforeEach(() => {
		vi.useFakeTimers();
	});

	afterEach(() => {
		vi.useRealTimers();
	});

	it("reconnects when nothing says it cannot", async () => {
		open();
		FakeEventSource.instances[0]?.fail();

		await vi.advanceTimersByTimeAsync(PAST_BACKOFF_MS);

		expect(FakeEventSource.instances).toHaveLength(2);
	});

	it("reconnects when a reconnect can succeed", async () => {
		open(async () => true);
		FakeEventSource.instances[0]?.fail();

		await vi.advanceTimersByTimeAsync(PAST_BACKOFF_MS);

		expect(FakeEventSource.instances).toHaveLength(2);
	});

	it("reconnects when the check itself fails", async () => {
		open(async () => {
			throw new Error("Network down");
		});
		FakeEventSource.instances[0]?.fail();

		await vi.advanceTimersByTimeAsync(PAST_BACKOFF_MS);

		expect(FakeEventSource.instances).toHaveLength(2);
	});

	it("stays closed, and stops reporting itself paused, when no reconnect can succeed", async () => {
		const onPausedChange = open(async () => false);
		FakeEventSource.instances[0]?.fail();

		await vi.advanceTimersByTimeAsync(PAST_BACKOFF_MS);

		expect(FakeEventSource.instances).toHaveLength(1);
		expect(onPausedChange).toHaveBeenLastCalledWith(false);
	});

	it("does not reconnect after it was closed while the check ran", async () => {
		const check = deferred<boolean>();
		const onPausedChange = vi.fn();
		const close = openEventStream("https://hephaestus.test/events", {
			events: {},
			onPausedChange,
			canReconnect: async () => check.promise,
		});
		FakeEventSource.instances[0]?.fail();

		close();
		check.resolve(true);
		await vi.advanceTimersByTimeAsync(PAST_BACKOFF_MS);

		expect(FakeEventSource.instances).toHaveLength(1);
	});
});
