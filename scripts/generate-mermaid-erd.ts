import fs from "node:fs/promises";
import path from "node:path";
import process from "node:process";
import { parseArgs } from "node:util";

import { Client } from "pg";

type LogLevel = "debug" | "info" | "silent";

interface Logger {
	debug: (message: string) => void;
	info: (message: string) => void;
	error: (message: string) => void;
}

function createLogger(level: LogLevel): Logger {
	return {
		debug: (msg) => {
			if (level === "debug") {
				console.log(msg);
			}
		},
		info: (msg) => {
			if (level !== "silent") {
				console.log(msg);
			}
		},
		error: (msg) => console.error(msg),
	};
}

export interface ColumnInfo {
	name: string;
	type: string;
	constraints: string[];
	comment: string;
	isPrimaryKey: boolean;
	isForeignKey: boolean;
}

type RelationshipCardinality = "||--||" | "||--o{" | "}o--o{";

export interface RelationshipInfo {
	childTable: string;
	childColumn: string;
	parentTable: string;
	parentColumn: string;
	constraintName: string;
	label: string;
	cardinality: RelationshipCardinality;
}

interface DatabaseConfig {
	host: string;
	port: number;
	database: string;
	username: string;
	password: string;
}

interface JdbcInfo {
	host: string;
	port: number;
	database: string;
}

interface GeneratorOptions {
	includeLiquibase: boolean;
	logger: Logger;
}

const DEFAULT_OUTPUT_DIR = "docs/contributor/erd";
const DEFAULT_SOURCE_ROOT = "server/application/src/main/java/de/tum/cit/aet/hephaestus";

/** Mermaid's default `maxTextSize`: a longer diagram renders only an error. */
export const MERMAID_MAX_TEXT_SIZE = 50_000;

const UNOWNED_MODULE = { id: "without-entity", displayName: "Tables without an entity" };
const PARTIAL_FILE = "_modules.mdx";

export interface Module {
	id: string;
	displayName: string;
}

export interface ModuleOwnership {
	/** In the order the page shows them. */
	modules: Module[];
	/** Table name to the id of the module whose entity maps it. */
	owners: Map<string, string>;
}

/** Rendered in the order they appear, each heading its own section of the diagram. */
const CARDINALITY_NAMES = [
	["||--||", "One-to-One"],
	["||--o{", "One-to-Many"],
	["}o--o{", "Many-to-Many"],
] as const satisfies readonly (readonly [RelationshipCardinality, string])[];

/** `public`, and one schema for each tool. An extension, the operator or the server's own functions use the others. */
const OWN_SCHEMAS = String.raw`n.nspname NOT LIKE 'pg\_%' AND n.nspname NOT IN ('information_schema', 'partman', 'monitoring', 'diagnosis', 'lifecycle_private')`;

/** The name of a table in the diagrams: with its schema, unless that is `public`. */
const tableNameSql = (relation: string, namespace: string): string =>
	`CASE ${namespace}.nspname WHEN 'public' THEN '' ELSE ${namespace}.nspname || '.' END || ${relation}.relname`;

/** The name and the schema of a table, as parameters of a query. */
function nameAndSchema(tableName: string): [name: string, schema: string] {
	const point = tableName.indexOf(".");
	return point === -1
		? [tableName, "public"]
		: [tableName.slice(point + 1), tableName.slice(0, point)];
}

const messageOf = (error: unknown): string =>
	error instanceof Error ? error.message : String(error);

function generateRelationshipLabel(
	childTable: string,
	parentTable: string,
	childColumn: string,
): string {
	const cleanColumn = childColumn.replace("_id", "").replace("id", "");

	if (childTable.includes("assignee")) {
		return "assigned_to";
	}
	if (childTable.includes("comment")) {
		return "commented_on";
	}
	if (childTable.includes("review")) {
		return "reviewed";
	}
	if (childTable.includes("label")) {
		return "labeled";
	}
	if (childTable.includes("member")) {
		return "belongs_to";
	}
	if (childTable.includes("repository") && childTable.includes("monitor")) {
		return "monitors";
	}
	if (parentTable === "provider_user" && childColumn.includes("author")) {
		return "authored_by";
	}
	if (parentTable === "provider_user" && childColumn.includes("creator")) {
		return "created_by";
	}
	if (parentTable === "provider_user" && childColumn.includes("merged_by")) {
		return "merged_by";
	}
	if (childColumn.includes(parentTable) || parentTable.includes(cleanColumn)) {
		return "has";
	}
	return "references";
}

export function formatDataType(
	dataType: string,
	charMaxLen: number | null,
	numPrecision: number | null,
	numScale: number | null,
): string {
	const typeMapping: Record<string, string> = {
		"character varying": "VARCHAR",
		character: "CHAR",
		text: "TEXT",
		integer: "INTEGER",
		bigint: "BIGINT",
		smallint: "SMALLINT",
		boolean: "BOOLEAN",
		"timestamp without time zone": "TIMESTAMP",
		"timestamp with time zone": "TIMESTAMPTZ",
		date: "DATE",
		// information_schema spells each type out; an ERD attribute type must be one word.
		"time without time zone": "TIME",
		"time with time zone": "TIMETZ",
		numeric: "NUMERIC",
		decimal: "DECIMAL",
		real: "REAL",
		"double precision": "DOUBLE",
		oid: "OID",
		uuid: "UUID",
		json: "JSON",
		jsonb: "JSONB",
	};

	let formattedType = typeMapping[dataType] ?? dataType.toUpperCase();

	if (
		charMaxLen !== null &&
		charMaxLen > 0 &&
		(formattedType === "VARCHAR" || formattedType === "CHAR")
	) {
		formattedType = `${formattedType}(${charMaxLen})`;
	} else if (
		numPrecision !== null &&
		numPrecision > 0 &&
		(formattedType === "NUMERIC" || formattedType === "DECIMAL")
	) {
		formattedType =
			numScale !== null && numScale > 0
				? `${formattedType}(${numPrecision},${numScale})`
				: `${formattedType}(${numPrecision})`;
	}

	return formattedType;
}

function toEntityName(tableName: string): string {
	let singular = tableName;
	if (tableName.endsWith("ies")) {
		singular = `${tableName.slice(0, -3)}y`;
	} else if (tableName.endsWith("s") && !tableName.endsWith("ss")) {
		singular = tableName.slice(0, -1);
	}

	return singular
		.split(/[._]/u)
		.map((word) => word.charAt(0).toUpperCase() + word.slice(1))
		.join("");
}

function getEntityStyleClass(tableName: string): string | null {
	const primaryEntities = [
		"provider_user",
		"workspace",
		"repository",
		"project",
		"issue",
		"pull_request",
		"merge_request",
		"milestone",
		"label",
		"team",
		"group",
	];

	const associationEntities = [
		"issue_assignee",
		"issue_label",
		"pull_request_assignee",
		"pull_request_label",
		"merge_request_assignee",
		"merge_request_label",
		"team_member",
		"team_repository",
		"group_member",
	];

	const metadataEntities = ["session", "message", "connected_repository", "connected_project"];

	// Each tool has its tables in a schema of its own.
	const table = tableName.slice(tableName.indexOf(".") + 1);

	if (primaryEntities.includes(table)) {
		return "primaryEntity";
	}
	if (associationEntities.includes(table)) {
		return "associationEntity";
	}
	if (metadataEntities.includes(table)) {
		return "metadataEntity";
	}
	return null;
}

export function buildMermaidContent(
	tableData: Map<string, ColumnInfo[]>,
	relationships: RelationshipInfo[],
	/** Parent tables drawn in another module's diagram, with that module's name. */
	references = new Map<string, string>(),
): string {
	const lines: string[] = [
		"---",
		"config:",
		"    layout: elk",
		"---",
		"erDiagram",
		"    %% Generated automatically from PostgreSQL database schema",
		"    %% using scripts/generate-mermaid-erd.ts",
		"    %% To regenerate: vp run db:generate-erd-docs",
		"",
		"    direction LR",
		"",
	];

	for (const [tableName, columns] of tableData.entries()) {
		const entityName = toEntityName(tableName);
		lines.push(`    ${entityName} {`);

		for (const column of columns) {
			let typeAndName = `${column.type} ${column.name}`;
			if (column.constraints.length > 0) {
				typeAndName += ` ${column.constraints.join(",")}`;
			}
			if (column.comment) {
				typeAndName += ` "${column.comment}"`;
			}
			lines.push(`        ${typeAndName}`);
		}

		lines.push("    }", "");
	}

	for (const [tableName, moduleName] of references) {
		const entityName = toEntityName(tableName);
		lines.push(`    ${entityName}["${entityName} · ${moduleName}"]`);
	}
	if (references.size > 0) {
		lines.push("");
	}

	lines.push("    %% Relationships");

	const relationshipGroups: Record<RelationshipCardinality, RelationshipInfo[]> = {
		"||--||": [],
		"||--o{": [],
		"}o--o{": [],
	};

	for (const rel of relationships) {
		relationshipGroups[rel.cardinality].push(rel);
	}

	// Disambiguate FKs that would render as identical edges (e.g. account_id + acting_account_id
	// both -> Account): only colliding lines get qualified by column; all other labels unchanged.
	const renderedLine = (rel: RelationshipInfo) =>
		`${toEntityName(rel.parentTable)} ${rel.cardinality} ${toEntityName(
			rel.childTable,
		)} : ${rel.label || "has"}`;
	const lineCounts = new Map<string, number>();
	for (const rel of relationships) {
		lineCounts.set(renderedLine(rel), (lineCounts.get(renderedLine(rel)) ?? 0) + 1);
	}

	for (const [cardinality, cardinalityName] of CARDINALITY_NAMES) {
		const rels = relationshipGroups[cardinality];
		if (rels.length === 0) {
			continue;
		}
		lines.push(`    %% ${cardinalityName} relationships`);

		for (const rel of rels) {
			const parentEntity = toEntityName(rel.parentTable);
			const childEntity = toEntityName(rel.childTable);
			const label =
				(lineCounts.get(renderedLine(rel)) ?? 0) > 1 ? rel.childColumn : rel.label || "has";
			lines.push(`    ${parentEntity} ${cardinality} ${childEntity} : ${label}`);
		}
		lines.push("");
	}

	lines.push(
		// No colour: the site's monochrome Mermaid themes colour every diagram, and a fixed colour breaks one of them.
		"    %% Styling",
		"    classDef primaryEntity stroke-width:2px",
		"    classDef associationEntity stroke-width:1px",
		"    classDef metadataEntity stroke-width:1px",
		"    classDef referenceEntity stroke-dasharray:5 5",
		"",
	);

	for (const tableName of references.keys()) {
		lines.push(`    class ${toEntityName(tableName)} referenceEntity`);
	}

	for (const tableName of tableData.keys()) {
		const entityName = toEntityName(tableName);
		const styleClass = getEntityStyleClass(tableName);
		if (styleClass !== null) {
			lines.push(`    class ${entityName} ${styleClass}`);
		}
	}

	return `${lines.join("\n")}\n`;
}

async function javaFiles(directory: string): Promise<string[]> {
	const entries = await fs.readdir(directory, { recursive: true, withFileTypes: true });
	return entries
		.filter((entry) => entry.isFile() && entry.name.endsWith(".java"))
		.map((entry) => path.join(entry.parentPath, entry.name))
		.toSorted();
}

/** The names given at the top level of each `@Table`, `@JoinTable` or `@CollectionTable` in a source. */
export function tableNames(source: string): string[] {
	const names: string[] = [];
	for (const start of source.matchAll(/@(?:Table|JoinTable|CollectionTable)\s*\(/gu)) {
		// Keep only the annotation's own arguments: a nested `@JoinColumn(name = …)` is a column.
		let depth = 1;
		let topLevel = "";
		for (
			let index = start.index + start[0].length;
			index < source.length && depth > 0;
			index += 1
		) {
			const char = source.charAt(index);
			if (char === '"') {
				const end = /^"(?:[^"\\]|\\.)*"/u.exec(source.slice(index))?.[0] ?? '"';
				if (depth === 1) {
					topLevel += end;
				}
				index += end.length - 1;
				continue;
			}
			if (char === "(") {
				depth += 1;
			} else if (char === ")") {
				depth -= 1;
			}
			if (depth === 1 && char !== "(" && char !== ")") {
				topLevel += char;
			}
		}
		const name = /\bname\s*=\s*"(?<name>(?:[^"\\]|\\.)*)"/u.exec(topLevel)?.groups?.name;
		if (name !== undefined) {
			// `"\"user\""` names the quoted identifier `user`.
			const table = name.replaceAll(String.raw`\"`, "");
			const schema = /\bschema\s*=\s*"(?<schema>[^"]+)"/u.exec(topLevel)?.groups?.schema;
			names.push(schema === undefined || schema === "public" ? table : `${schema}.${table}`);
		}
	}
	return names;
}

/**
 * Each direct package under the source root is a Spring Modulith module; its `package-info.java`
 * names it. A table belongs to the module whose sources name it in `@Table`, `@JoinTable` or
 * `@CollectionTable`. Use the direct subpackages of Context and the integrations package
 * of other modules to keep the diagrams below Mermaid's size limit.
 */
export async function readModuleOwnership(sourceRoot: string): Promise<ModuleOwnership> {
	const modules: Module[] = [];
	const owners = new Map<string, string>();
	const entries = await fs.readdir(sourceRoot, { withFileTypes: true });
	const packages = entries
		.filter((entry) => entry.isDirectory())
		.map((entry) => entry.name)
		.toSorted();
	for (const id of packages) {
		const directory = path.join(sourceRoot, id);
		const packageInfo = await fs
			.readFile(path.join(directory, "package-info.java"), "utf8")
			.catch(() => "");
		const displayName =
			/displayName\s*=\s*"(?<name>[^"]+)"/u.exec(packageInfo)?.groups?.name ??
			id.charAt(0).toUpperCase() + id.slice(1);
		const owning = new Map<string, Module>();
		for (const file of await javaFiles(directory)) {
			const [folder = "", child] = path.relative(directory, file).split(path.sep);
			const separate = child !== undefined && (id === "context" || folder === "integrations");
			const part = separate ? `${id}-${folder}` : id;
			for (const table of tableNames(await fs.readFile(file, "utf8"))) {
				const owner = owners.get(table);
				if (owner !== undefined && owner !== part) {
					throw new Error(`Table ${table} is mapped in both the ${owner} and the ${part} module.`);
				}
				owners.set(table, part);
				owning.set(part, {
					id: part,
					displayName: separate ? `${displayName} ${folder}` : displayName,
				});
			}
		}
		modules.push(...[...owning.values()].toSorted((a, b) => a.id.localeCompare(b.id)));
	}
	return { modules, owners };
}

/** One diagram per module or part, keyed by file name, plus the partial that renders them in order. */
export function buildModuleDiagrams(
	tableData: Map<string, ColumnInfo[]>,
	relationships: RelationshipInfo[],
	ownership: ModuleOwnership,
): Map<string, string> {
	const moduleOf = (table: string) => ownership.owners.get(table) ?? UNOWNED_MODULE.id;
	const modules = [...ownership.modules, UNOWNED_MODULE];
	const nameOf = new Map(modules.map((module) => [module.id, module.displayName]));
	const files = new Map<string, string>();
	const shown: Module[] = [];
	for (const module of modules) {
		const tables = new Map([...tableData].filter(([table]) => moduleOf(table) === module.id));
		if (tables.size === 0) {
			continue;
		}
		// A foreign key is drawn once, in its child's module; a parent elsewhere is a reference.
		const owned = relationships.filter((rel) => tables.has(rel.childTable));
		const references = new Map(
			owned
				.filter((rel) => !tables.has(rel.parentTable))
				.map((rel) => rel.parentTable)
				.toSorted()
				.map((table) => [table, nameOf.get(moduleOf(table)) ?? moduleOf(table)]),
		);
		const diagram = buildMermaidContent(tables, owned, references);
		if (diagram.length >= MERMAID_MAX_TEXT_SIZE) {
			throw new Error(
				`The ${module.displayName} diagram has ${diagram.length} characters; Mermaid draws none from ${MERMAID_MAX_TEXT_SIZE}. Split the module's diagram.`,
			);
		}
		files.set(`${module.id}.mmd`, diagram);
		shown.push(module);
	}
	files.set(
		PARTIAL_FILE,
		[
			"{/* Generated by scripts/generate-mermaid-erd.ts. To regenerate: vp run db:generate-erd-docs */}",
			"",
			// Fumadocs MDX inlines each diagram as a `mermaid` code block at compile time.
			...shown.flatMap((module) => [
				`## ${module.displayName}`,
				"",
				`::include[./${module.id}.mmd]{lang=mermaid}`,
				"",
			]),
		].join("\n"),
	);
	return files;
}

class MermaidErdGenerator {
	private readonly client: Client;
	private readonly includeLiquibase: boolean;
	private readonly logger: Logger;

	constructor(config: DatabaseConfig, options: GeneratorOptions) {
		this.client = new Client({
			host: config.host,
			port: config.port,
			user: config.username,
			password: config.password,
			database: config.database,
		});
		this.includeLiquibase = options.includeLiquibase;
		this.logger = options.logger;
	}

	async connect() {
		try {
			await this.client.connect();
			this.logger.info(`Connected to database: ${this.client.database ?? "(the user's default)"}`);
		} catch (error) {
			throw new Error(`Failed to connect to database: ${messageOf(error)}`, { cause: error });
		}
	}

	async disconnect() {
		try {
			await this.client.end();
			this.logger.debug("Database connection closed.");
		} catch (error) {
			this.logger.error(`Failed to close database connection: ${messageOf(error)}`);
		}
	}

	async generate(outputDir: string, sourceRoot: string) {
		const ownership = await readModuleOwnership(sourceRoot);
		const tables = await this.getTables();
		const tableData = new Map<string, ColumnInfo[]>();

		for (const tableName of tables) {
			const columns = await this.getTableColumns(tableName);
			tableData.set(tableName, columns);
		}

		const relationships = await this.getForeignKeyRelationships();
		const files = buildModuleDiagrams(tableData, relationships, ownership);

		// A module that loses its last table must lose its diagram too; nothing else there is touched.
		await fs.mkdir(outputDir, { recursive: true });
		for (const name of await fs.readdir(outputDir)) {
			if (name.endsWith(".mmd") || name === PARTIAL_FILE) {
				await fs.rm(path.join(outputDir, name));
			}
		}
		for (const [name, content] of files) {
			await fs.writeFile(path.join(outputDir, name), content, "utf8");
		}
		const diagrams = [...files.keys()].filter((name) => name.endsWith(".mmd")).length;
		this.logger.info(`ERD written to ${outputDir} (${diagrams} diagrams)`);
	}

	private async getTables(): Promise<string[]> {
		const excludedTables = this.includeLiquibase
			? []
			: ["databasechangelog", "databasechangeloglock"];

		const exclusionsClause =
			excludedTables.length > 0
				? `AND c.relname NOT IN (${excludedTables.map((_, idx) => `$${idx + 1}`).join(", ")})`
				: "";
		// pg_catalog, not information_schema: partition children (relispartition=true, e.g.
		// auth_event_p202605/_default) report as BASE TABLE and would each become an entity that
		// churns monthly. relkind IN ('r','p') AND NOT relispartition keeps tables + partitioned parents.
		const query = `
			SELECT ${tableNameSql("c", "n")} AS table_name
			FROM pg_class c
			JOIN pg_namespace n ON n.oid = c.relnamespace
			WHERE ${OWN_SCHEMAS}
			  AND c.relkind IN ('r', 'p')
			  AND c.relispartition = false
			  ${exclusionsClause}
			ORDER BY n.nspname <> 'public', n.nspname, c.relname
		`;
		const result = await this.client.query<{ table_name: string }>(query, excludedTables);
		return result.rows.map((row) => row.table_name);
	}

	private async getTableColumns(tableName: string): Promise<ColumnInfo[]> {
		const query = `
			SELECT
				c.column_name,
				c.data_type,
				c.character_maximum_length,
				c.numeric_precision,
				c.numeric_scale,
				c.is_nullable,
				CASE WHEN pk.column_name IS NOT NULL THEN 'YES' ELSE 'NO' END as is_primary_key,
				CASE WHEN fk.column_name IS NOT NULL THEN 'YES' ELSE 'NO' END as is_foreign_key,
				CASE WHEN uk.column_name IS NOT NULL THEN 'YES' ELSE 'NO' END as is_unique_key
			FROM information_schema.columns c
			LEFT JOIN (
				SELECT DISTINCT ku.column_name
				FROM information_schema.table_constraints tc
				JOIN information_schema.key_column_usage ku
				  ON tc.constraint_name = ku.constraint_name
				 AND tc.table_schema = ku.table_schema
				WHERE tc.table_name = $1
				  AND tc.table_schema = $2
				  AND tc.constraint_type = 'PRIMARY KEY'
			) pk ON c.column_name = pk.column_name
			LEFT JOIN (
				SELECT DISTINCT ku.column_name
				FROM information_schema.table_constraints tc
				JOIN information_schema.key_column_usage ku
				  ON tc.constraint_name = ku.constraint_name
				 AND tc.table_schema = ku.table_schema
				WHERE tc.table_name = $1
				  AND tc.table_schema = $2
				  AND tc.constraint_type = 'FOREIGN KEY'
			) fk ON c.column_name = fk.column_name
			LEFT JOIN (
				SELECT DISTINCT ku.column_name
				FROM information_schema.table_constraints tc
				JOIN information_schema.key_column_usage ku
				  ON tc.constraint_name = ku.constraint_name
				 AND tc.table_schema = ku.table_schema
				WHERE tc.table_name = $1
				  AND tc.table_schema = $2
				  AND tc.constraint_type = 'UNIQUE'
			) uk ON c.column_name = uk.column_name
			WHERE c.table_name = $1
			  AND c.table_schema = $2
			ORDER BY c.ordinal_position
		`;
		const result = await this.client.query<{
			column_name: string;
			data_type: string;
			character_maximum_length: number | null;
			numeric_precision: number | null;
			numeric_scale: number | null;
			is_nullable: "YES" | "NO";
			is_primary_key: "YES" | "NO";
			is_foreign_key: "YES" | "NO";
			is_unique_key: "YES" | "NO";
		}>(query, nameAndSchema(tableName));

		return result.rows.map((row) => {
			const formattedType = formatDataType(
				row.data_type,
				row.character_maximum_length,
				row.numeric_precision,
				row.numeric_scale,
			);

			const constraints: string[] = [];
			if (row.is_primary_key === "YES") {
				constraints.push("PK");
			}
			if (row.is_foreign_key === "YES") {
				constraints.push("FK");
			}
			if (row.is_unique_key === "YES") {
				constraints.push("UK");
			}

			const comment = row.is_nullable === "NO" && row.is_primary_key !== "YES" ? "NOT NULL" : "";

			return {
				name: row.column_name,
				type: formattedType,
				constraints,
				comment,
				isPrimaryKey: row.is_primary_key === "YES",
				isForeignKey: row.is_foreign_key === "YES",
			};
		});
	}

	private async getForeignKeyRelationships(): Promise<RelationshipInfo[]> {
		const excludedTables = this.includeLiquibase
			? []
			: ["databasechangelog", "databasechangeloglock"];
		const exclusionsClause =
			excludedTables.length > 0
				? `AND conrel.relname NOT IN (${excludedTables.map((_, idx) => `$${idx + 1}`).join(", ")})
			   AND confrel.relname NOT IN (${excludedTables
						.map((_, idx) => `$${idx + 1 + excludedTables.length}`)
						.join(", ")})`
				: "";
		const params = [...excludedTables, ...excludedTables];
		// pg_constraint, not constraint_column_usage: conparentid=0 drops FKs cascaded onto partition
		// children (else every FK repeats per child); unnest(conkey,confkey) handles composite keys
		// without the ccu cross-join + DISTINCT.
		const query = `
			SELECT
				${tableNameSql("conrel", "n")} AS child_table,
				array_agg(att.attname ORDER BY k.ord)::text[] AS child_columns,
				${tableNameSql("confrel", "parentns")} AS parent_table,
				array_agg(fatt.attname ORDER BY k.ord)::text[] AS parent_columns,
				con.conname     AS constraint_name
			FROM pg_constraint con
			JOIN pg_class conrel ON conrel.oid = con.conrelid
			JOIN pg_namespace n ON n.oid = conrel.relnamespace
			JOIN pg_class confrel ON confrel.oid = con.confrelid
			JOIN pg_namespace parentns ON parentns.oid = confrel.relnamespace
			JOIN LATERAL unnest(con.conkey, con.confkey) WITH ORDINALITY
				AS k(conkey, confkey, ord) ON true
			JOIN pg_attribute att ON att.attrelid = con.conrelid AND att.attnum = k.conkey
			JOIN pg_attribute fatt ON fatt.attrelid = con.confrelid AND fatt.attnum = k.confkey
			WHERE con.contype = 'f'
			  AND con.conparentid = 0
			  AND conrel.relispartition = false
			  AND ${OWN_SCHEMAS}
			  ${exclusionsClause}
			GROUP BY n.nspname, conrel.relname, parentns.nspname, confrel.relname, con.conname
			ORDER BY n.nspname <> 'public', n.nspname, conrel.relname, con.conname
		`;
		const result = await this.client.query<{
			child_table: string;
			child_columns: string[];
			parent_table: string;
			parent_columns: string[];
			constraint_name: string;
		}>(query, params);

		const relationships: RelationshipInfo[] = [];
		for (const row of result.rows) {
			const childColumn = row.child_columns[0];
			const parentColumn = row.parent_columns[0];
			if (childColumn === undefined || parentColumn === undefined) {
				continue;
			}
			const label = generateRelationshipLabel(row.child_table, row.parent_table, childColumn);
			const cardinality = await this.detectRelationshipCardinality(
				row.child_table,
				row.child_columns,
				row.parent_table,
				row.parent_columns,
			);
			relationships.push({
				childTable: row.child_table,
				childColumn,
				parentTable: row.parent_table,
				parentColumn,
				constraintName: row.constraint_name,
				label,
				cardinality,
			});
		}

		return relationships;
	}

	private async detectRelationshipCardinality(
		childTable: string,
		childColumns: string[],
		_parentTable: string,
		_parentColumns: string[],
	): Promise<RelationshipCardinality> {
		const sortedChildColumns = [...childColumns].toSorted();
		const uniqueQuery = `
			SELECT COUNT(*) FROM (
				SELECT tc.constraint_name
				FROM information_schema.table_constraints tc
				JOIN information_schema.key_column_usage ku
				  ON tc.constraint_name = ku.constraint_name
				 AND tc.table_schema = ku.table_schema
				WHERE tc.table_name = $1
				  AND tc.table_schema = $2
				  AND tc.constraint_type IN ('PRIMARY KEY', 'UNIQUE')
				GROUP BY tc.constraint_name
				HAVING array_agg(ku.column_name::text ORDER BY ku.column_name) <@ $3::text[]
			) AS unique_constraints
		`;
		const uniqueResult = await this.client.query<{ count: string }>(uniqueQuery, [
			...nameAndSchema(childTable),
			sortedChildColumns,
		]);
		const isUnique = Number(uniqueResult.rows[0]?.count ?? 0) > 0;

		const fkCountResult = await this.client.query<{ count: string }>(
			`
				SELECT COUNT(*)
				FROM information_schema.table_constraints tc
				WHERE tc.table_name = $1
				  AND tc.table_schema = $2
				  AND tc.constraint_type = 'FOREIGN KEY'
			`,
			nameAndSchema(childTable),
		);
		const fkCount = Number(fkCountResult.rows[0]?.count ?? 0);

		const totalColumnsResult = await this.client.query<{ count: string }>(
			`
				SELECT COUNT(*)
				FROM information_schema.columns
				WHERE table_name = $1
				  AND table_schema = $2
			`,
			nameAndSchema(childTable),
		);
		const totalColumns = Number(totalColumnsResult.rows[0]?.count ?? 0);

		if (fkCount >= 2 && totalColumns <= fkCount + 2) {
			return "}o--o{";
		}
		if (isUnique) {
			return "||--||";
		}
		return "||--o{";
	}
}

function sanitizeJdbcUrl(jdbcUrl: string): string {
	// Strip query parameters that might contain credentials (defense-in-depth)
	return jdbcUrl.split("?")[0] ?? jdbcUrl;
}

function parseJdbcUrl(jdbcUrl: string): JdbcInfo {
	// Reject JDBC URLs with query parameters (credentials should be passed separately)
	if (jdbcUrl.includes("?")) {
		throw new Error(
			"JDBC URL must not contain query parameters. Pass credentials via --username and --password flags instead.",
		);
	}

	// Match: jdbc:postgresql://host[:port]/database
	const match = /^jdbc:postgresql:\/\/(?<host>[^:/]+)(?::(?<port>\d+))?\/(?<database>[^?]+)$/u.exec(
		jdbcUrl,
	);
	if (!match) {
		throw new Error(
			`Invalid JDBC URL format: ${sanitizeJdbcUrl(jdbcUrl)}. Expected jdbc:postgresql://host:port/database`,
		);
	}
	const host = match.groups?.host;
	const portText = match.groups?.port;
	const port = portText === undefined ? 5432 : Number.parseInt(portText, 10);
	const database = match.groups?.database;
	if (host === undefined || database === undefined || !Number.isFinite(port)) {
		throw new Error(`Invalid JDBC URL: ${sanitizeJdbcUrl(jdbcUrl)}`);
	}
	return { host, port, database };
}

function ensureNonEmpty(value: string | undefined, message: string): string {
	if (value === undefined || value.trim() === "") {
		throw new Error(message);
	}
	return value;
}

function maskSecret(value: string): string {
	if (value.length <= 4) {
		return "****";
	}
	return `${value.slice(0, 2)}****${value.slice(-2)}`;
}

function parseLogLevel(value: string): LogLevel {
	if (value === "debug" || value === "info" || value === "silent") {
		return value;
	}
	throw new Error(`Invalid log level: ${value}`);
}

const STRING_OPTIONS = {
	"jdbc-url": { type: "string" },
	username: { type: "string" },
	password: { type: "string" },
	"output-dir": { type: "string" },
	sources: { type: "string", default: DEFAULT_SOURCE_ROOT },
	"log-level": { type: "string", default: "info" },
} as const;

const HELP = `Usage: generate-mermaid-erd [options] [jdbcUrl] [username] [password] [outputDir]

Generate a Mermaid ERD from a PostgreSQL database schema

Arguments:
  jdbcUrl                JDBC URL (jdbc:postgresql://host:port/database)
  username               Database username
  password               Database password
  outputDir              Output directory

Options:
  --jdbc-url <url>       JDBC URL (overrides positional argument)
  --username <username>  Database username (overrides positional)
  --password <password>  Database password (overrides positional)
  --output-dir <dir>     Output directory, replaced on each run
  --sources <dir>        Java root whose packages are the modules (default:
                         "${DEFAULT_SOURCE_ROOT}")
  --include-liquibase    Include Liquibase metadata tables (default: false)
  --dry-run              Validate configuration and exit (default: false)
  --log-level <level>    Log verbosity (choices: "debug", "info", "silent",
                         default: "info")
  -h, --help             Display help for command`;

async function main() {
	const args = process.argv.slice(2);
	// A required string consumes the next argument even when it begins with a dash,
	// which matters for credentials supplied as separate arguments.
	for (let index = 0; index < args.length - 1; index += 1) {
		const flag = args[index];
		const value = args[index + 1];
		if (flag === undefined || value === undefined || flag === "--") {
			break;
		}
		if (flag.startsWith("--") && Object.hasOwn(STRING_OPTIONS, flag.slice(2))) {
			args.splice(index, 2, `${flag}=${value}`);
		}
	}
	const { values, positionals } = parseArgs({
		args,
		allowPositionals: true,
		options: {
			...STRING_OPTIONS,
			"include-liquibase": { type: "boolean", default: false },
			"dry-run": { type: "boolean", default: false },
			help: { type: "boolean", short: "h" },
		},
	});
	const logLevel = parseLogLevel(values["log-level"]);
	if (values.help === true) {
		console.log(HELP);
		return;
	}
	if (positionals.length > 4) {
		throw new Error(`Expected at most four positional arguments, received ${positionals.length}.`);
	}
	const [positionalUrl, positionalUser, positionalPassword, positionalOutput] = positionals;
	const jdbcUrl = values["jdbc-url"] ?? positionalUrl ?? process.env.HEPHAESTUS_DB_JDBC_URL;
	const username = values.username ?? positionalUser ?? process.env.POSTGRES_USER;
	const password = values.password ?? positionalPassword ?? process.env.POSTGRES_PASSWORD;
	const outputDir = values["output-dir"] ?? positionalOutput ?? DEFAULT_OUTPUT_DIR;
	const logger = createLogger(logLevel);
	const resolvedJdbcUrl = ensureNonEmpty(
		jdbcUrl,
		"JDBC URL is required. Provide --jdbc-url or positional argument.",
	);
	const resolvedUsername = ensureNonEmpty(
		username,
		"Database username is required. Provide --username or positional argument.",
	);
	const resolvedPassword = ensureNonEmpty(
		password,
		"Database password is required. Provide --password or positional argument.",
	);
	const resolvedOutput = ensureNonEmpty(
		outputDir,
		"Output directory is required. Provide --output-dir or positional argument.",
	);

	const parsedJdbc = parseJdbcUrl(resolvedJdbcUrl);
	const config: DatabaseConfig = {
		...parsedJdbc,
		username: resolvedUsername,
		password: resolvedPassword,
	};

	logger.debug(
		`Resolved configuration: jdbcUrl=${sanitizeJdbcUrl(resolvedJdbcUrl)}, username=${resolvedUsername}, password=${maskSecret(resolvedPassword)}, output=${resolvedOutput}`,
	);

	if (values["dry-run"]) {
		logger.info("Dry run enabled. Configuration validated successfully.");
		return;
	}

	const generator = new MermaidErdGenerator(config, {
		includeLiquibase: values["include-liquibase"],
		logger,
	});

	await generator.connect();
	try {
		await generator.generate(resolvedOutput, values.sources);
	} finally {
		await generator.disconnect();
	}
}

if (import.meta.main) {
	try {
		await main();
	} catch (error) {
		console.error(`ERD generation failed: ${messageOf(error)}`);
		process.exit(1);
	}
}
