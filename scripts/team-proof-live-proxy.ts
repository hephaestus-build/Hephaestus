/**
 * The team proof's LIVE pass model route (learning-fund/TEAM-PROOF.md § Harness, "Live passes"). It records each
 * model request, then forwards it unchanged to `--upstream` and streams the answer back. `/requests` serves the
 * records in the shape of the replay fake's (scripts/capacity-provider.ts), so the drill and the journey read both
 * alike. It holds no key: the release's server sends its own Authorization header, which this passes through and never
 * records, logs or echoes. A record keeps only the allowlisted headers. The drill starts one forwarder for each LIVE
 * pass, so its records and call numbers are that pass's. Once the gateway answers 401 or 403, the key is bad or
 * revoked: the forwarder refuses every further call of the pass, so a bad key stops the pass at its first call.
 */
import { createHash } from "node:crypto";
import { createServer, request as httpRequest, type IncomingHttpHeaders } from "node:http";
import { request as httpsRequest } from "node:https";
import { parseArgs } from "node:util";

/** The upstream base URL: HTTPS and ending in `/v1`; plain HTTP only on loopback, for the tests' local upstream. */
export function liveUpstream(value: string): URL {
	const url = URL.canParse(value) ? new URL(value) : undefined;
	const loopback = url?.hostname === "127.0.0.1" || url?.hostname === "localhost";
	if (
		url === undefined ||
		!(url.protocol === "https:" || (url.protocol === "http:" && loopback)) ||
		!url.pathname.replace(/\/$/u, "").endsWith("/v1") ||
		url.search !== "" ||
		url.username !== "" ||
		url.password !== ""
	) {
		throw new Error("the live upstream must be an https:// base URL that ends in /v1");
	}
	return url;
}

/** Headers that belong to one connection, not to the request or answer that this forwards. */
const HOP_BY_HOP = new Set([
	"connection",
	"keep-alive",
	"proxy-authenticate",
	"proxy-authorization",
	"te",
	"trailer",
	"transfer-encoding",
	"upgrade",
	"host",
	"content-length",
]);

/**
 * The only headers a record keeps. An allowlist, so that a credential in any header, under any name, never reaches a
 * record, `/requests` or the evidence.
 */
const RECORDED_HEADERS = ["content-type", "x-request-id"] as const;

/** The allowlisted headers of a request, for its record. */
export function recordedHeaders(headers: IncomingHttpHeaders): Record<string, string> {
	return Object.fromEntries(
		RECORDED_HEADERS.flatMap((name) => {
			const value = headers[name];
			return typeof value === "string" ? [[name, value]] : [];
		}),
	);
}

function forwardable(headers: IncomingHttpHeaders): IncomingHttpHeaders {
	return Object.fromEntries(
		Object.entries(headers).filter(([name]) => !HOP_BY_HOP.has(name.toLowerCase())),
	);
}

if (import.meta.main) {
	const { values } = parseArgs({
		options: {
			upstream: { type: "string" },
			// The model calls of the pass; without it, the pass has no limit.
			"max-calls": { type: "string" },
			// 0 takes a free port. The line on stderr names the port in use.
			port: { type: "string", default: "8080" },
		},
	});
	const upstream = liveUpstream(values.upstream ?? "");
	const base = upstream.pathname.replace(/\/$/u, "");
	const limit = values["max-calls"];
	if (limit !== undefined && !/^[1-9]\d*$/u.test(limit)) {
		throw new Error("--max-calls must be a positive number");
	}
	const maxCalls = limit === undefined ? Infinity : Number(limit);
	const port = Number(values.port);
	if (!Number.isSafeInteger(port) || port < 0 || port > 65_535) {
		throw new Error("--port must be 0..65535");
	}
	// Every model request of the pass, synthetic by contract, for the drill's canary scans. Only `/requests` serves them.
	const records: {
		call: number;
		sha256: string;
		body: string;
		headers: Record<string, string>;
		refused: string | null;
		// The answer's HTTP status, so a pass whose calls failed upstream cannot read as a pass; null until it arrives.
		status: number | null;
	}[] = [];
	// The gateway's first 401 or 403: the key no longer works, and no later call goes out with it.
	let keyRefused: number | null = null;
	const server = createServer((request, response) => {
		const url = new URL(request.url ?? "/", "http://forwarder");
		if (request.method === "GET" && url.pathname === "/health") {
			response.end("ok");
			return;
		}
		if (request.method === "GET" && url.pathname === "/requests") {
			const after = Number(url.searchParams.get("after") ?? "0");
			response
				.writeHead(200, { "content-type": "application/json" })
				.end(JSON.stringify(records.filter((entry) => entry.call > after)));
			return;
		}
		if (!url.pathname.startsWith("/v1/")) {
			response.writeHead(404).end();
			return;
		}
		void (async () => {
			try {
				await forward();
			} catch {
				// The caller ended the request before its body arrived.
				if (!response.headersSent) {
					response.writeHead(400);
				}
				response.end();
			}
		})();
		async function forward() {
			const chunks: Buffer[] = [];
			for await (const part of request) {
				chunks.push(Buffer.isBuffer(part) ? part : Buffer.from(String(part)));
			}
			const raw = Buffer.concat(chunks);
			// A model request is on the record before it can leave; a read such as the connection probe carries no body.
			const call = request.method === "POST" ? records.length + 1 : null;
			let refused: string | null = null;
			if (keyRefused !== null) {
				refused = `the gateway refused the key (${String(keyRefused)})`;
			} else if (call !== null && call > maxCalls) {
				refused = "over the call limit";
			}
			const record =
				call === null
					? undefined
					: {
							call,
							sha256: createHash("sha256").update(raw).digest("hex"),
							body: raw.toString("utf8"),
							headers: recordedHeaders(request.headers),
							refused,
							status: refused === null ? null : 403,
						};
			if (record !== undefined) {
				records.push(record);
			}
			const log = (status: number | string) =>
				process.stdout.write(
					`${JSON.stringify({ call, method: request.method, status, at: new Date().toISOString() })}\n`,
				);
			if (refused !== null) {
				response
					.writeHead(403, { "content-type": "application/json" })
					.end(JSON.stringify({ error: { type: "refused", message: refused } }));
				log(403);
				return;
			}
			const target = new URL(`${base}${url.pathname.slice("/v1".length)}${url.search}`, upstream);
			const outgoing = (upstream.protocol === "https:" ? httpsRequest : httpRequest)(target, {
				method: request.method,
				headers: { ...forwardable(request.headers), "content-length": raw.length },
			});
			outgoing.once("response", (answer) => {
				if (record !== undefined) {
					record.status = answer.statusCode ?? 502;
				}
				if (answer.statusCode === 401 || answer.statusCode === 403) {
					keyRefused ??= answer.statusCode;
				}
				response.writeHead(answer.statusCode ?? 502, forwardable(answer.headers));
				answer.pipe(response);
				answer.once("end", () => {
					log(answer.statusCode ?? 502);
				});
			});
			outgoing.once("error", (error: NodeJS.ErrnoException) => {
				if (record !== undefined && record.status === null) {
					record.status = 502;
				}
				if (!response.headersSent) {
					response.writeHead(502, { "content-type": "application/json" });
				}
				response.end('{"error":{"type":"upstream_unreachable"}}');
				log(error.code ?? "error");
			});
			// A caller that gives up ends the upstream call too.
			response.once("close", () => {
				outgoing.destroy();
			});
			outgoing.end(raw);
		}
	});
	server.listen(port, "0.0.0.0", () => {
		const address = server.address();
		if (address === null || typeof address === "string") {
			throw new TypeError("no port");
		}
		process.stderr.write(`team proof live forwarder listening on ${address.port}\n`);
	});
	for (const signal of ["SIGTERM", "SIGINT"] as const) {
		process.once(signal, () => {
			server.close();
		});
	}
}
