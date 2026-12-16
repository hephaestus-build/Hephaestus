import assert from "node:assert/strict";
import { test } from "node:test";

import {
	isTransientRegistryFailure,
	REGISTRY_RETRY_DELAYS_MS,
	retryRegistryRead,
} from "./lib/registry.ts";

const failure = (stderr: string) => Object.assign(new Error("Command failed"), { stderr });

/** What `execFile` rejects with when its `AbortSignal` fires: a timeout, or another abort. */
const aborted = (reason: Error) =>
	Object.assign(new Error("The operation was aborted"), {
		name: "AbortError",
		code: "ABORT_ERR",
		cause: reason,
	});

await test("a dropped connection, a 5xx and a hung read are transient", () => {
	for (const stderr of [
		"502 Bad Gateway",
		"read tcp: connection reset by peer",
		"i/o timeout",
		// The ghcr.io manifest read that a closed connection ends, as `docker run` reports it.
		'Error response from daemon: Get "https://ghcr.io/v2/o/postgres/manifests/sha256:49": EOF',
		// A layer read that a closed connection ends, as `docker pull` reports it.
		'failed to copy: httpReadSeeker: failed open: failed to do request: Get "https://ghcr.io/v2/o/agent/blobs/sha256:40": EOF',
		"unexpected EOF",
		// A layer read that a registry's CDN ends with a TLS alert, as Trivy reports it.
		'failed to get the layer content (sha256:a8): Get "https://cdn01.quay.io/quayio-production-s3/sha256/f0/f0": remote error: tls: internal error',
		// Docker Hub's token service failing an anonymous pull, as `docker pull` reports it.
		"Error response from daemon: authentication required - incorrect username or password",
		// Docker Hub's token service rate-limiting a runner, as `docker buildx imagetools` reports it.
		"ERROR: failed to authorize: failed to fetch oauth token: unexpected status from POST request to https://auth.docker.io/token: 429 Too Many Requests",
		"toomanyrequests: You have reached your unauthenticated pull rate limit.",
	]) {
		assert.equal(isTransientRegistryFailure(failure(stderr)), true, stderr);
	}
	assert.equal(isTransientRegistryFailure(aborted(new DOMException("t", "TimeoutError"))), true);
});

await test("a changed digest, a refused login or a cancelled read is not repeated", () => {
	for (const stderr of [
		"ERROR: digest mismatch",
		"failed commit on ref: unexpected digest sha256:1 not found, expected sha256:2",
		"ERROR: unauthorized: authentication required",
	]) {
		assert.equal(isTransientRegistryFailure(failure(stderr)), false, stderr);
	}
	assert.equal(isTransientRegistryFailure(new Error("no stderr")), false);
	assert.equal(isTransientRegistryFailure(aborted(new DOMException("c", "AbortError"))), false);
});

await test("a read that hangs twice is tried a third time, after the documented waits", async () => {
	const waits: number[] = [];
	let calls = 0;
	const read = await retryRegistryRead(
		"ghcr.io/o/server@sha256:cd",
		async () => {
			calls += 1;
			if (calls < 3) {
				throw aborted(new DOMException("t", "TimeoutError"));
			}
			return "sha256:cd";
		},
		async (milliseconds) => waits.push(milliseconds),
	);
	assert.equal(read, "sha256:cd");
	assert.equal(calls, 3);
	assert.deepEqual(waits, REGISTRY_RETRY_DELAYS_MS);
});

await test("a failure that stays transient fails after three reads", async () => {
	let calls = 0;
	await assert.rejects(
		retryRegistryRead(
			"ghcr.io/o/postgres@sha256:49",
			async () => {
				calls += 1;
				throw failure("Get https://ghcr.io/v2/o/postgres/manifests/sha256:49: EOF");
			},
			async () => undefined,
		),
		/Command failed/u,
	);
	assert.equal(calls, 3);
});
