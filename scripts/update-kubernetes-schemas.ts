/**
 * Writes the JSON Schemas that kubeconform needs for the resources of the chart and the platform files.
 * CI validates against these files, because a download in each run fails when the host refuses one request.
 * Run this again after a new kind of resource. For a new Kubernetes minor, first change `VERSIONS` here and the
 * versions in `ci-kubernetes.yml`. A minor that the pinned commit does not have needs a newer commit:
 *
 *   node scripts/update-kubernetes-schemas.ts
 *
 * A kind without a schema fails the check. The directory's NOTICE.md names the sources and their licenses.
 * `crd-schemas.ts` writes the schemas of the agent-sandbox kinds in CI, because no public catalog has them.
 */
import { mkdir, readFile, rm, writeFile } from "node:fs/promises";
import path from "node:path";

import { parseAllDocuments } from "yaml";

import { crdSchemas } from "./crd-schemas.ts";
import { render } from "./kubernetes-cluster.ts";
import { asString, isRecord, parseJson } from "./lib/json.ts";

const ROOT = path.resolve(import.meta.dirname, "..");
const DIRECTORY = path.join(ROOT, "scripts", "kubernetes-schemas");
/** The lowest and the latest minor that CI installs. */
const VERSIONS = ["1.35.0", "1.37.0"];
const KUBERNETES =
	"https://raw.githubusercontent.com/yannh/kubernetes-json-schema/f7d855e49c34b039c9ef2196444910275e31e09e";
const DEFINITIONS =
	"https://raw.githubusercontent.com/datreeio/CRDs-catalog/501527ab9c40c827144c8f45945b25a023e344ce";

/** The file name that kubeconform builds from `{{.ResourceKind}}{{.KindSuffix}}`. */
export function schemaFile(apiVersion: string, kind: string): string {
	const [group = "", version] = apiVersion.split("/");
	const suffix = version === undefined ? group : `${group.split(".")[0] ?? ""}-${version}`;
	return `${kind}-${suffix}.json`.toLowerCase();
}

/** A schema without its descriptions, which validate nothing and are most of its size. */
export function withoutDescriptions(schema: unknown): unknown {
	if (Array.isArray(schema)) {
		return schema.map(withoutDescriptions);
	}
	if (!isRecord(schema)) {
		return schema;
	}
	// A property can have the name `description`. Its value is a schema, not a text.
	return Object.fromEntries(
		Object.entries(schema)
			.filter(([key, value]) => key !== "description" || typeof value !== "string")
			.map(([key, value]) => [key, withoutDescriptions(value)]),
	);
}

/** The schema at an address, or nothing when the source does not have it. */
async function find(url: string): Promise<unknown> {
	const response = await fetch(url);
	if (response.status === 404) {
		return undefined;
	}
	if (!response.ok) {
		throw new Error(`${url} answered ${response.status}`);
	}
	return parseJson(await response.text());
}

async function download(url: string): Promise<unknown> {
	const schema = await find(url);
	if (schema === undefined) {
		throw new Error(`${url} does not exist`);
	}
	return schema;
}

async function save(file: string, schema: unknown) {
	const target = path.join(DIRECTORY, file);
	await mkdir(path.dirname(target), { recursive: true });
	await writeFile(target, `${JSON.stringify(withoutDescriptions(schema))}\n`);
}

async function update() {
	const platform = path.join(ROOT, "deploy", "platform");
	const manifests = [
		await render(),
		await readFile(path.join(platform, "hephaestus-cluster-admin.yaml"), "utf8"),
	].join("\n---\n");
	const own = crdSchemas(await readFile(path.join(platform, "k3s-agent-sandbox.yaml"), "utf8"));
	const kinds = new Map<string, { apiVersion: string; kind: string }>();
	for (const document of parseAllDocuments(manifests)) {
		const resource: unknown = document.toJS();
		if (isRecord(resource)) {
			const apiVersion = asString(resource.apiVersion, "apiVersion");
			const kind = asString(resource.kind, "kind");
			kinds.set(`${apiVersion}/${kind}`, { apiVersion, kind });
		}
	}
	for (const written of ["definitions", ...VERSIONS.map((version) => `v${version}`)]) {
		await rm(path.join(DIRECTORY, written), { recursive: true, force: true });
	}
	for (const { apiVersion, kind } of kinds.values()) {
		const [group = "", version = ""] = apiVersion.split("/");
		const definition = `${group}/${kind.toLowerCase()}_${version}.json`;
		if (own.has(definition)) {
			continue;
		}
		const file = schemaFile(apiVersion, kind);
		for (const release of VERSIONS) {
			const strict = await find(`${KUBERNETES}/v${release}-standalone-strict/${file}`);
			// A schema that contains itself is only in the catalog with references.
			const schema = strict ?? (await find(`${KUBERNETES}/v${release}-local/${file}`));
			if (schema !== undefined) {
				await save(`v${release}/${file}`, schema);
			}
			if (schema !== undefined && strict === undefined) {
				await save(
					`v${release}/_definitions.json`,
					await download(`${KUBERNETES}/v${release}-local/_definitions.json`),
				);
			}
			if (schema === undefined) {
				await save(`definitions/${definition}`, await download(`${DEFINITIONS}/${definition}`));
				break;
			}
		}
	}
}

if (import.meta.main) {
	await update();
}
