/**
 * A versioned S3 bucket in memory, for the suites that start the packaged server. It answers the requests that the
 * server's evidence storage sends, and it checks no signature.
 */
import { createServer, type Server, type ServerResponse } from "node:http";

interface Version {
	id: string;
	bytes: Buffer;
}

function versionsOf(objects: ReadonlyMap<string, Version>, url: URL): string {
	const prefix = url.searchParams.get("prefix") ?? "";
	const delimiter = url.searchParams.get("delimiter");
	const folders = new Set<string>();
	const versions: string[] = [];
	for (const [key, { id, bytes }] of objects) {
		if (key.startsWith(prefix)) {
			const end = delimiter === null ? -1 : key.indexOf(delimiter, prefix.length);
			if (end === -1) {
				versions.push(
					`<Version><Key>${key}</Key><VersionId>${id}</VersionId><Size>${bytes.length}</Size></Version>`,
				);
			} else {
				folders.add(key.slice(0, end + 1));
			}
		}
	}
	const common = [...folders].map(
		(folder) => `<CommonPrefixes><Prefix>${folder}</Prefix></CommonPrefixes>`,
	);
	return `<ListVersionsResult><IsTruncated>false</IsTruncated>${versions.join("")}${common.join("")}</ListVersionsResult>`;
}

const refuse = (response: ServerResponse, status: number, code: string) =>
	response
		.writeHead(status, { "content-type": "application/xml" })
		.end(`<Error><Code>${code}</Code></Error>`);

/** Serves the one bucket that its caller names. A key holds one version, because the server never replaces a copy. */
export function standInBucket(bucket: string): Server {
	const objects = new Map<string, Version>();
	return createServer((request, response) => {
		const chunks: Buffer[] = [];
		request.on("data", (part: Buffer) => {
			chunks.push(part);
		});
		request.on("end", () => {
			const url = new URL(request.url ?? "/", "http://bucket");
			const [, name, ...rest] = decodeURIComponent(url.pathname).split("/");
			const key = rest.join("/");
			const stored = objects.get(key);
			const version = url.searchParams.get("versionId");
			if (name !== bucket) {
				refuse(response, 404, "NoSuchBucket");
			} else if (request.method === "GET" && url.searchParams.has("versions")) {
				response
					.writeHead(200, { "content-type": "application/xml" })
					.end(versionsOf(objects, url));
			} else if (request.method === "PUT" && key !== "") {
				if (stored !== undefined) {
					refuse(response, 412, "PreconditionFailed");
					return;
				}
				const id = crypto.randomUUID();
				objects.set(key, { id, bytes: Buffer.concat(chunks) });
				response.writeHead(200, { etag: `"${id}"`, "x-amz-version-id": id }).end();
			} else if (request.method === "GET" && stored !== undefined && stored.id === version) {
				response
					.writeHead(200, {
						"content-length": stored.bytes.length,
						"x-amz-version-id": stored.id,
					})
					.end(stored.bytes);
			} else if (request.method === "DELETE" && version !== null) {
				if (stored?.id === version) {
					objects.delete(key);
				}
				response.writeHead(204).end();
			} else {
				refuse(response, 404, "NoSuchKey");
			}
		});
	});
}
