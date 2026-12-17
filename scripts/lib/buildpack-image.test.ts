import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { test } from "node:test";
import { gzipSync } from "node:zlib";

import { buildpackToml, tarFile } from "./buildpack-image.ts";

const entry = (name: string, content: string, type = "0"): Buffer => {
	const header = Buffer.alloc(512);
	header.write(name, 0, "utf8");
	header.write(`${Buffer.byteLength(content).toString(8).padStart(11, "0")}\0`, 124, "ascii");
	header.write(type, 156, "ascii");
	const body = Buffer.alloc(Math.ceil(Buffer.byteLength(content) / 512) * 512);
	body.write(content, "utf8");
	return Buffer.concat([header, body]);
};
const tar = (...entries: Buffer[]): Buffer => Buffer.concat([...entries, Buffer.alloc(1024)]);

const TOML = 'api = "0.10"\n[buildpack]\n  id = "paketo-buildpacks/bellsoft-liberica"\n';
const LAYER = gzipSync(
	tar(
		entry("/cnb/buildpacks/paketo-buildpacks_bellsoft-liberica/12.2.0/", "", "5"),
		entry("/cnb/buildpacks/paketo-buildpacks_bellsoft-liberica/12.2.0/README.md", "# readme"),
		entry("/cnb/buildpacks/paketo-buildpacks_bellsoft-liberica/12.2.0/buildpack.toml", TOML),
	),
);
const digest = (bytes: Uint8Array) => `sha256:${createHash("sha256").update(bytes).digest("hex")}`;
const MANIFEST_DIGEST = `sha256:${"1".repeat(64)}`;

interface Served {
	readonly layer?: Uint8Array;
	readonly layerDigest?: string;
}

/** A registry that serves one multi-architecture image, and answers 404 for any other tag. */
function registry({ layer = LAYER, layerDigest = digest(layer) }: Served = {}): {
	fetcher: typeof fetch;
	urls: string[];
} {
	const urls: string[] = [];
	const fetcher: typeof fetch = async (input) => {
		const url = input instanceof Request ? input.url : String(input);
		urls.push(url);
		if (url.startsWith("https://auth.docker.io/token")) {
			return Response.json({ token: "anonymous" });
		}
		if (url.endsWith("/manifests/12.2.0")) {
			return Response.json({
				manifests: [
					{ digest: `sha256:${"2".repeat(64)}`, platform: { os: "linux", architecture: "arm64" } },
					{ digest: MANIFEST_DIGEST, platform: { os: "linux", architecture: "amd64" } },
				],
			});
		}
		if (url.endsWith(`/manifests/${MANIFEST_DIGEST}`)) {
			return Response.json({ layers: [{ digest: layerDigest }] });
		}
		if (url.endsWith(`/blobs/${layerDigest}`)) {
			return new Response(new Uint8Array(layer));
		}
		return new Response("not found", { status: 404 });
	};
	return { fetcher, urls };
}

void test("a tar yields the first regular file whose path ends with the suffix", () => {
	const archive = tar(
		entry("a/12.2.0/buildpack.toml", "first"),
		entry("b/12.2.0/buildpack.toml", "second"),
	);
	assert.equal(tarFile(archive, "/12.2.0/buildpack.toml")?.toString("utf8"), "first");
	assert.equal(tarFile(archive, "/13.0.0/buildpack.toml"), undefined);
	assert.equal(
		tarFile(tar(entry("a/12.2.0/buildpack.toml", "x", "5")), "buildpack.toml"),
		undefined,
	);
});

void test("the buildpack.toml comes from the image that the builder names, for the amd64 manifest", async () => {
	const { fetcher, urls } = registry();
	assert.equal(await buildpackToml("paketo-buildpacks/bellsoft-liberica", "12.2.0", fetcher), TOML);
	assert.ok(
		urls.includes(
			"https://registry-1.docker.io/v2/paketobuildpacks/bellsoft-liberica/manifests/12.2.0",
		),
	);
	assert.ok(urls.every((url) => !url.includes("github")));
});

void test("a missing image names the buildpack, the version and where it looked", async () => {
	await assert.rejects(
		buildpackToml("paketo-buildpacks/bellsoft-liberica", "99.0.0", registry().fetcher),
		/cannot read buildpack\.toml of paketo-buildpacks\/bellsoft-liberica 99\.0\.0 from docker\.io\/paketobuildpacks\/bellsoft-liberica:99\.0\.0: .*answered 404/u,
	);
});

void test("a layer without the file, or with the wrong digest, is refused", async () => {
	const other = gzipSync(tar(entry("/cnb/buildpacks/x/12.2.0/README.md", "# readme")));
	await assert.rejects(
		buildpackToml(
			"paketo-buildpacks/bellsoft-liberica",
			"12.2.0",
			registry({ layer: other }).fetcher,
		),
		/no layer holds \.\.\.\/12\.2\.0\/buildpack\.toml/u,
	);
	await assert.rejects(
		buildpackToml(
			"paketo-buildpacks/bellsoft-liberica",
			"12.2.0",
			registry({ layerDigest: `sha256:${"3".repeat(64)}`, layer: LAYER }).fetcher,
		),
		/does not match its digest/u,
	);
});
