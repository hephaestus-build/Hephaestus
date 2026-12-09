import { defineConfig, type UserConfig } from "@hey-api/openapi-ts";
import { discriminatedUnionDates } from "./discriminated-union-dates.ts";

interface GeneratedSymbol {
	name: string;
	meta?: Readonly<Record<string, unknown>>;
}

/**
 * The generated API of Hephaestus, in two outputs from one run (ADR 0183):
 *
 * - `sdk` writes `packages/sdk/src/generated/`, which is headless: types, SDK functions with the date
 *   transformers, schemas and zod. No TanStack plugin, because the package imports no React.
 * - `query` writes `packages/ui/src/generated/query/`, which is the React layer: only the
 *   `@tanstack/react-query` factories. Their imports of the SDK functions and the types point at
 *   `@tumaet/hephaestus-sdk` (`package-imports.ts`), never at a second copy.
 *
 * Never a third output, and never an alias into another package's generated files.
 *
 * A bundler keeps a module in one chunk. Each operation therefore has its own module, so a page
 * loads only the operations it calls. `sdk.gen.ts` and `@tanstack/react-query.gen.ts` stay as
 * re-exports. The query modules import `createQueryKey` and `createInfiniteParams` from the second
 * one. An owned patch exports both (`patches/NOTICE.md`).
 */
/** The query key and infinite query helpers carry their operation only in their name. */
const NAMED_HELPER = /^(?<operation>.+?)(?:Infinite)?(?:QueryKey|Options)$/u;

function operationOf(symbol: GeneratedSymbol) {
	const { meta } = symbol;
	if (meta?.resource === "operation" && typeof meta.resourceId === "string") {
		return meta.resourceId;
	}
	return meta?.category === undefined
		? NAMED_HELPER.exec(symbol.name)?.groups?.operation
		: undefined;
}

/** Each plugin writes its operations to a directory of its own. */
const DIRECTORY_OF_PLUGIN: Readonly<Record<string, string>> = {
	"@hey-api/sdk": "sdk",
	"@tanstack/react-query": "@tanstack/react-query",
};

/** The module of an operation in its plugin's directory, or `undefined` for a shared symbol. */
function operationModule(plugins: readonly string[], symbol: GeneratedSymbol) {
	const plugin = String(symbol.meta?.plugin);
	const directory = plugins.includes(plugin) ? DIRECTORY_OF_PLUGIN[plugin] : undefined;
	const operation = directory === undefined ? undefined : operationOf(symbol);
	return directory === undefined || operation === undefined
		? undefined
		: { directory, file: `${directory}/${operation}` };
}

const operationModules = (plugins: readonly string[]) => ({
	getFilePath: (symbol: GeneratedSymbol) => operationModule(plugins, symbol)?.file,
	getExportFromFilePath: (symbol: GeneratedSymbol) => {
		const module = operationModule(plugins, symbol);
		return module === undefined ? undefined : [module.directory];
	},
});

const output = (path: string, steps: readonly { command: string; args: string[] }[] = []) => ({
	path,
	entryFile: false,
	postProcess: [
		...steps,
		{
			command: "oxfmt",
			args: ["--config", "./oxfmt.generated.json", "--disable-nested-config", "{{path}}"],
		},
	],
});

const input = "../../server/openapi.yaml";

const sdk = {
	input,
	output: output("../../packages/sdk/src/generated"),
	parser: { hooks: { symbols: operationModules(["@hey-api/sdk"]) } },
	plugins: [
		"@hey-api/typescript",
		"@hey-api/schemas",
		"@hey-api/client-fetch",
		{
			dates: true,
			bigInt: false,
			name: "@hey-api/transformers",
			transformers: [discriminatedUnionDates],
		},
		// Apply generated date transformers so SDK values match their Date types.
		{
			name: "@hey-api/sdk",
			transformer: true,
		},
		// Schemas for payloads that bypass the SDK, such as server-sent events. The resolvers make the
		// parsed output match the generated types: int64 stays a `number`, dates become `Date`s as the
		// transformers above make them, and an open object keeps its unknown keys.
		{
			name: "zod",
			requests: false,
			responses: false,
			$resolvers: {
				object: (ctx) => {
					const { $, nodes, plugin, schema } = ctx;
					const { additionalProperties, properties } = schema;
					return additionalProperties !== false &&
						additionalProperties?.type === "unknown" &&
						properties !== undefined &&
						Object.keys(properties).length > 0
						? nodes.base(ctx).attr("catchall").call($(plugin.imports.z).attr("unknown").call())
						: undefined;
				},
				number: ({ $, schema, plugin }) =>
					schema.format === "int64" ? $(plugin.imports.z).attr("int").call() : undefined,
				string: ({ $, schema, plugin }) => {
					const iso =
						schema.format === "date-time"
							? $(plugin.imports.z)
									.attr("iso")
									.attr("datetime")
									.call($.object().prop("offset", $.literal(true)))
							: $(plugin.imports.z).attr("iso").attr("date").call();
					return schema.format === "date" || schema.format === "date-time"
						? iso.attr("pipe").call($(plugin.imports.z).attr("coerce").attr("date").call())
						: undefined;
				},
			},
		},
	],
} satisfies UserConfig;

const query = {
	input,
	output: output("../../packages/ui/src/generated/query", [
		{ command: "node", args: ["./package-imports.ts", "{{path}}"] },
	]),
	parser: {
		hooks: {
			symbols: operationModules(["@hey-api/sdk", "@tanstack/react-query"]),
		},
	},
	plugins: [{ name: "@tanstack/react-query", queryKeys: { tags: true } }],
} satisfies UserConfig;

export default defineConfig([sdk, query]);
