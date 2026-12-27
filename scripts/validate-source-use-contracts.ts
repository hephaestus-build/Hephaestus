/** Validates the shipped source-use approvals and practice policies. Folder proofs are tested by the JVM. */
import { createHash } from "node:crypto";
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";
import addFormats from "ajv-formats";
import Ajv2020 from "ajv/dist/2020.js";
import { asRecord, asString, at, isRecord, parseJson, readJsonFile } from "./lib/json.ts";
import { shippedPractices } from "./lib/shipped-practices.ts";

const root = path.resolve(import.meta.dirname, "..");
const contractsRoot = path.join(root, "server/application/src/main/resources/contracts/source-use");
const contractEntries = await readdir(contractsRoot, { withFileTypes: true });
const contractVersions = contractEntries
	.filter((entry) => entry.isDirectory())
	.map((entry) => entry.name)
	.toSorted();
if (contractVersions.length === 0) {
	throw new Error("No source-use contract versions found");
}
const schemaIds = new Map<string, string>();
const catalogSchemaIds = new Map<string, string>();
const schemaId = (version: string, file: string): string => {
	const id = schemaIds.get(`${version}/${file}`);
	if (id === undefined) {
		throw new Error(`Missing source-use schema ${version}/${file}`);
	}
	return id;
};

const requireDescription = (value: unknown, label: string): void => {
	const description = isRecord(value) ? value.description : undefined;
	if (typeof description !== "string" || description.trim() === "") {
		throw new Error(`${label} needs a description`);
	}
};

/** A schema's `properties`, or nothing when it declares none. */
const propertyEntries = (value: unknown): [string, unknown][] => {
	const properties = isRecord(value) ? value.properties : undefined;
	return isRecord(properties) ? Object.entries(properties) : [];
};

/**
 * Every published name explains itself.
 *
 * A source contract is read by practice authors and by whoever has to decide, months later, whether a
 * field still means what it says. An undocumented property is the first step of the rot this whole
 * contract exists to prevent.
 */
const validateSchemaDocumentation = (schema: Record<string, unknown>, label: string): void => {
	const { title } = schema;
	if (typeof title !== "string" || title.trim() === "") {
		throw new Error(`${label} needs a title`);
	}
	requireDescription(schema, label);
	for (const [name, property] of propertyEntries(schema)) {
		requireDescription(property, `${label} property '${name}'`);
	}
	const defs = schema.$defs;
	for (const [name, definition] of isRecord(defs) ? Object.entries(defs) : []) {
		requireDescription(definition, `${label} definition '${name}'`);
		for (const [propertyName, property] of propertyEntries(definition)) {
			requireDescription(property, `${label} definition '${name}.${propertyName}'`);
		}
	}
};

const ajv = new Ajv2020({ allErrors: true, strict: true });
addFormats(ajv);

const readSchema = async (file: string, label: string): Promise<Record<string, unknown>> =>
	asRecord(await readJsonFile(file), label);

for (const version of contractVersions) {
	const versionDir = path.join(contractsRoot, version);
	for (const file of await readdir(versionDir)) {
		if (!file.endsWith(".schema.json")) {
			continue;
		}
		const label = `${version}/${file}`;
		const schema = await readSchema(path.join(versionDir, file), label);
		validateSchemaDocumentation(schema, label);
		schemaIds.set(label, asString(schema.$id, `${label} $id`));
		if (file.endsWith("-source-catalog.schema.json")) {
			if (catalogSchemaIds.has(version)) {
				throw new Error(`${version} declares multiple source catalog schemas`);
			}
			catalogSchemaIds.set(version, asString(schema.$id, `${label} $id`));
		}
		ajv.addSchema(schema);
	}
}

const validate = (id: string, value: unknown, label: string): void => {
	if (!ajv.validate(id, value)) {
		throw new Error(`${label} violates ${id}: ${ajv.errorsText(ajv.errors)}`);
	}
};

const expectRejection = (id: string, value: unknown, label: string): void => {
	if (ajv.validate(id, value)) {
		throw new Error(label);
	}
};

const validateReviewedBySchema = (version: string): void => {
	const id = schemaId(version, "practice-automated-review-policy.schema.json");
	const reason = {
		code: "NEEDS_A_PERSON",
		description: "This practice needs context no source carries.",
	};
	const limit = {
		code: "RUNTIME_NOT_OBSERVED",
		description: "Captured evidence does not establish runtime behavior.",
	};
	const reviewed = { by: "HEPHAESTUS", humanReason: null, limits: [limit] };
	validate(id, reviewed, `${version} Hephaestus-reviewed practice`);
	validate(
		id,
		{ by: "PEOPLE", humanReason: reason, limits: [] },
		`${version} people-reviewed practice`,
	);
	validate(id, { by: "NOBODY", humanReason: null, limits: [] }, `${version} unreviewed practice`);
	const invalid: readonly (readonly [string, unknown])[] = [
		["an unknown reviewer", { ...reviewed, by: "LANGUAGE_MODEL" }],
		["a missing reviewer", { humanReason: null, limits: [] }],
		["a person review without a reason", { ...reviewed, by: "PEOPLE" }],
		["a human reason on an automated review", { ...reviewed, humanReason: reason }],
		[
			"a human reason on an unreviewed practice",
			{ ...reviewed, by: "NOBODY", humanReason: reason },
		],
		["a limit without a code", { ...reviewed, limits: [{ description: "Missing code" }] }],
		[
			"a retired automatedReview field",
			{ ...reviewed, automatedReview: { mode: "LANGUAGE_MODEL" } },
		],
	];
	for (const [label, value] of invalid) {
		expectRejection(
			id,
			value,
			`${version}/practice-automated-review-policy.schema.json accepted ${label}`,
		);
	}
};

for (const version of contractVersions) {
	const directory = path.join(contractsRoot, version);
	const bytes = await readFile(path.join(directory, "catalog.json"));
	const catalogSchemaId = catalogSchemaIds.get(version);
	if (catalogSchemaId === undefined) {
		throw new Error(`${version} has no source catalog schema`);
	}
	validate(catalogSchemaId, parseJson(bytes.toString("utf8")), `${version}/catalog.json`);
	validate(
		schemaId(version, "source-use-decisions.schema.json"),
		await readJsonFile(path.join(directory, "source-use-decisions.json")),
		`${version}/source-use-decisions.json`,
	);
	const schema = await readSchema(
		path.join(directory, "automated-review-readiness-report.schema.json"),
		version,
	);
	const digest = asString(
		at(schema, ["properties", "catalogDigest", "const"], version),
		`${version} catalog digest`,
	);
	if (digest !== createHash("sha256").update(bytes).digest("hex")) {
		throw new Error(`${version} readiness schema has a stale catalog digest`);
	}
	validateReviewedBySchema(version);
}

const practices = shippedPractices.groups.flatMap((group) => group.practices);
/**
 * Practices that left the bundled catalog. A workspace from before 1.0 can still hold a copy of such a script in its
 * database, so the script tests keep running each one against the current toolkit.
 */
const RETIRED_PRACTICES = [
	"avoids-crash-prone-swift-shortcuts",
	"covers-complex-views-with-previews",
	"describes-the-change-beyond-the-template",
	"gives-swiftui-state-one-clear-owner",
	"issue-closed-with-unmet-outcome",
	"keeps-credentials-out-of-source",
	"keeps-io-and-domain-logic-out-of-views",
	"keeps-swiftui-view-bodies-small",
	"labels-images-and-taps-for-assistive-technology",
	"names-swift-identifiers-by-convention",
	"removes-debug-output-and-leftover-code",
	"shows-loading-and-error-states-for-fetched-data",
	"surfaces-failures-instead-of-silencing-them",
	"titles-commits-and-requests-by-their-change",
	"triages-the-issue-with-labels-and-ownership",
];

const retired = await readdir(
	path.join(root, "server/application/src/main/resources/practices/scripts"),
);
if (
	retired.toSorted().join(",") !==
	RETIRED_PRACTICES.map((slug) => `${slug}.ts`)
		.toSorted()
		.join(",")
) {
	throw new Error("The retired practice scripts differ from their list.");
}
console.log(
	`Source-use contracts: ${contractVersions.length} version(s) validated (${contractVersions.join(", ")}); ${practices.length} bundled practices.`,
);
