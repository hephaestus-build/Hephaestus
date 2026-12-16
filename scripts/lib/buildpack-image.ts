/**
 * Reads the `buildpack.toml` of a Paketo buildpack from the buildpack image that a builder ships.
 *
 * The builder's metadata names a buildpack id and a version, and the image
 * `docker.io/paketobuildpacks/<name>:<version>` holds exactly that buildpack. A source repository does not:
 * the Liberica buildpack moved into a monorepo whose tags carry another version number, and the old
 * repository has no tag for its newer versions. The image is the one source that every buildpack has and
 * that the builder itself points at.
 */
import { createHash } from "node:crypto";
import { gunzipSync } from "node:zlib";

import { asArray, asRecord, asString, parseJson } from "./json.ts";

const REGISTRY = "https://registry-1.docker.io/v2";
const AUTH = "https://auth.docker.io/token?service=registry.docker.io";
const MANIFEST_TYPES = [
	"application/vnd.oci.image.index.v1+json",
	"application/vnd.oci.image.manifest.v1+json",
	"application/vnd.docker.distribution.manifest.list.v2+json",
	"application/vnd.docker.distribution.manifest.v2+json",
].join(", ");
const MANIFEST_LIMIT_BYTES = 1024 * 1024;
const LAYER_LIMIT_BYTES = 128 * 1024 * 1024;
const TOML_LIMIT_BYTES = 4 * 1024 * 1024;
const BLOCK = 512;

/** The content of the first regular file of a tar whose path ends with `suffix`. */
export function tarFile(tar: Uint8Array, suffix: string): Buffer | undefined {
	const bytes = Buffer.from(tar.buffer, tar.byteOffset, tar.byteLength);
	for (let offset = 0; offset + BLOCK <= bytes.length;) {
		const header = bytes.subarray(offset, offset + BLOCK);
		if (header.every((byte) => byte === 0)) {
			return undefined;
		}
		const field = (from: number, to: number) =>
			(header.toString("utf8", from, to).split("\0")[0] ?? "").trim();
		const sizeField = field(124, 136);
		const size = Number.parseInt(sizeField === "" ? "0" : sizeField, 8);
		if (!Number.isSafeInteger(size) || size < 0) {
			throw new Error(`a tar entry has the size ${sizeField}`);
		}
		const prefix = field(345, 500);
		const name = `${prefix === "" ? "" : `${prefix}/`}${field(0, 100)}`;
		const start = offset + BLOCK;
		const type = header[156];
		if ((type === 0 || type === 0x30) && name.endsWith(suffix)) {
			return bytes.subarray(start, start + size);
		}
		offset = start + Math.ceil(size / BLOCK) * BLOCK;
	}
	return undefined;
}

async function readBody(response: Response, url: string, limit: number): Promise<Buffer> {
	if (response.status !== 200 || response.body === null) {
		throw new Error(`${url} answered ${response.status}`);
	}
	const chunks: Uint8Array[] = [];
	let size = 0;
	for await (const chunk of response.body) {
		size += chunk.byteLength;
		if (size > limit) {
			throw new Error(`${url} exceeds ${limit} bytes`);
		}
		chunks.push(chunk);
	}
	return Buffer.concat(chunks);
}

/** The image of a buildpack id such as `paketo-buildpacks/syft`, which Paketo publishes without the dash. */
const buildpackImage = (id: string, version: string): string =>
	`paketobuildpacks/${id.slice(id.indexOf("/") + 1)}:${version}`;

/**
 * The `buildpack.toml` that the image `paketobuildpacks/<name>:<version>` holds for the buildpack `id`.
 * Throws a message that names the buildpack, the version and the image when the image lacks it.
 */
export async function buildpackToml(
	id: string,
	version: string,
	fetcher: typeof fetch = fetch,
): Promise<string> {
	const [repository = "", tag = ""] = buildpackImage(id, version).split(":");
	const where = `docker.io/${repository}:${tag}`;
	try {
		const tokenResponse = await fetcher(`${AUTH}&scope=repository:${repository}:pull`, {
			signal: AbortSignal.timeout(30_000),
		});
		const tokenBody = await readBody(tokenResponse, AUTH, MANIFEST_LIMIT_BYTES);
		const token = asString(
			asRecord(parseJson(tokenBody.toString("utf8")), "registry token").token,
			"registry token",
		);
		const get = async (path: string, limit: number, accept?: string) => {
			const url = `${REGISTRY}/${repository}/${path}`;
			return readBody(
				await fetcher(url, {
					headers:
						accept === undefined
							? { authorization: `Bearer ${token}` }
							: { authorization: `Bearer ${token}`, accept },
					signal: AbortSignal.timeout(120_000),
				}),
				url,
				limit,
			);
		};
		const json = async (path: string) => {
			const body = await get(path, MANIFEST_LIMIT_BYTES, MANIFEST_TYPES);
			return asRecord(parseJson(body.toString("utf8")), path);
		};
		let manifest = await json(`manifests/${tag}`);
		if (manifest.manifests !== undefined) {
			const amd64 = asArray(manifest.manifests, "image index")
				.map((entry) => asRecord(entry, "image index entry"))
				.find((entry) => {
					const platform = asRecord(entry.platform, "image platform");
					return platform.os === "linux" && platform.architecture === "amd64";
				});
			if (amd64 === undefined) {
				throw new Error("the image has no linux/amd64 manifest");
			}
			manifest = await json(`manifests/${asString(amd64.digest, "manifest digest")}`);
		}
		for (const layer of asArray(manifest.layers, "image layers")) {
			const digest = asString(asRecord(layer, "image layer").digest, "layer digest");
			const blob = await get(`blobs/${digest}`, LAYER_LIMIT_BYTES);
			if (`sha256:${createHash("sha256").update(blob).digest("hex")}` !== digest) {
				throw new Error(`the layer ${digest} does not match its digest`);
			}
			const file = tarFile(
				gunzipSync(blob, { maxOutputLength: LAYER_LIMIT_BYTES }),
				`/${version}/buildpack.toml`,
			);
			if (file !== undefined) {
				if (file.length > TOML_LIMIT_BYTES) {
					throw new Error(`buildpack.toml exceeds ${TOML_LIMIT_BYTES} bytes`);
				}
				return file.toString("utf8");
			}
		}
		throw new Error(`no layer holds .../${version}/buildpack.toml`);
	} catch (error) {
		throw new Error(
			`cannot read buildpack.toml of ${id} ${version} from ${where}: ${error instanceof Error ? error.message : String(error)}`,
			{ cause: error },
		);
	}
}
