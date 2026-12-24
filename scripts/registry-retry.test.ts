import assert from "node:assert/strict";
import { test } from "node:test";

import {
	isTransientRegistryFailure,
	readImageIndex,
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

await test("a dropped connection, a 5xx, a rate limit and a hung read are transient", () => {
	for (const stderr of [
		"502 Bad Gateway",
		"received unexpected HTTP status: 500 Internal Server Error",
		"unexpected status code 503",
		// A CDN's own status, which has no standard text.
		"ERROR: unexpected status from GET request to https://ghcr.io/v2/o/app/manifests/v1: 520 ",
		// Docker Hub's rate limit, as `docker buildx imagetools inspect` and Trivy report it.
		"ERROR: unexpected status from HEAD request to https://registry-1.docker.io/v2/library/traefik/manifests/sha256:06: 429 Too Many Requests",
		"GET https://index.docker.io/v2/library/traefik/manifests/sha256:06: TOOMANYREQUESTS: You have reached your unauthenticated pull rate limit.",
		"read tcp: connection reset by peer",
		"i/o timeout",
		// The ghcr.io manifest read that a closed connection ends, as `docker run` reports it.
		'Error response from daemon: Get "https://ghcr.io/v2/o/postgres/manifests/sha256:49": EOF',
		// A layer read that a closed connection ends, as `docker pull` reports it.
		'failed to copy: httpReadSeeker: failed open: failed to do request: Get "https://ghcr.io/v2/o/agent/blobs/sha256:40": EOF',
		"unexpected EOF",
		"failed to copy: httpReadSeeker: failed open: failed to do request: context deadline exceeded",
		// A layer read that the registry's side breaks off, as Trivy reports it.
		"2026-12-24T09:24:23Z\tFATAL\tFatal error\trun error: image scan error: scan error: scan failed: failed analysis: analyze error: pipeline error: failed to analyze layer (sha256:64): walk error: failed to process the file: failed to analyze file: failed to copy file to temp: file open error: failed to open: unable to read the file: stream error: stream ID 29; PROTOCOL_ERROR; received from peer",
		// A layer read that a registry's CDN ends with a TLS alert, as Trivy reports it.
		'failed to get the layer content (sha256:a8): Get "https://cdn01.quay.io/quayio-production-s3/sha256/f0/f0": remote error: tls: internal error',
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
		// The text around these also stands around a dropped connection or a manifest that is not served yet.
		"failed to copy: httpReadSeeker: failed open: unexpected status from GET request to https://ghcr.io/v2/o/agent/blobs/sha256:40: 403 Forbidden",
		"httpReadSeeker: failed open: unexpected status code https://ghcr.io/v2/o/agent/blobs/sha256:40: 400 Bad Request",
		"httpReadSeeker: failed open: failed to do request: tls: failed to verify certificate: x509: certificate signed by unknown authority",
		"error getting credentials - err: credentials not found in native keychain",
		'exec: "docker-credential-gcloud": executable file not found in $PATH',
		'error getting credentials - err: exec: "docker-credential-gcloud": executable file not found in $PATH, out: ``',
		// A tag and a timestamp with the number are no rate limit.
		"ERROR: docker.io/o/app:429: unauthorized: authentication required",
		"2026-12-19T08:07:13.429+0000 FATAL unauthorized",
		// Nor is a tag or a timestamp an HTTP 5xx.
		"HEAD request to https://ghcr.io/v2/o/app/manifests/503: 400 Bad Request",
		"2026-12-19T08:07:13.503+0000 FATAL no space left on device",
		"HEAD request to https://ghcr.io/v2/o/app/manifests/503: 403 Forbidden",
		"2026-12-19T08:07:13.503+0000 FATAL unauthorized",
		// A count in a scanner's progress line is no HTTP 5xx.
		"2026-12-19T08:07:13Z\tINFO\tNumber of language-specific files\tnum=512\nFATAL\tno space left on device",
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

await test("a refused read fails at once, without a wait", async () => {
	const waits: number[] = [];
	let calls = 0;
	const refused = failure("failed open: unexpected status from GET request: 403 Forbidden");
	await assert.rejects(
		retryRegistryRead(
			"registry.k8s.io/o/controller:v1",
			async () => {
				calls += 1;
				throw refused;
			},
			async (milliseconds) => waits.push(milliseconds),
		),
		refused,
	);
	assert.equal(calls, 1);
	assert.deepEqual(waits, []);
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

const alertmanager = `docker.io/prom/alertmanager@sha256:${"4".repeat(64)}`;

await test("an image index is read again after a Docker Hub 502", async () => {
	const answers = [
		failure(
			`ERROR: unexpected status from HEAD request to https://registry-1.docker.io/v2/prom/alertmanager/manifests/sha256:44: 502 Bad Gateway`,
		),
		'{"manifests":[]}',
	];
	const waits: number[] = [];
	const index = await readImageIndex(
		alertmanager,
		async (reference) => {
			assert.equal(reference, alertmanager);
			const answer = answers.shift();
			if (answer instanceof Error) {
				throw answer;
			}
			return answer ?? "";
		},
		async (milliseconds) => waits.push(milliseconds),
	);
	assert.deepEqual(index, { manifests: [] });
	assert.deepEqual(waits, [REGISTRY_RETRY_DELAYS_MS[0]]);
});

for (const stderr of [
	"ERROR: unexpected status: 401 Unauthorized",
	"ERROR: denied: requested access to the resource is denied",
	"ERROR: digest mismatch",
]) {
	await test(`an image index read fails at once on: ${stderr}`, async () => {
		let reads = 0;
		await assert.rejects(
			readImageIndex(
				alertmanager,
				async () => {
					reads += 1;
					throw failure(stderr);
				},
				async () => undefined,
			),
			/Command failed/u,
		);
		assert.equal(reads, 1);
	});
}
