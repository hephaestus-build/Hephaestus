// Figma's own rules for plugin code (https://github.com/figma/eslint-plugin-figma-plugins). They find the synchronous
// APIs that throw under the manifest's `"documentAccess": "dynamic-page"`, from the types of the official typings.
// Oxlint (`.oxlintrc.json`) owns every other rule, so this config enables nothing else.
// The rules read types through the TypeScript compiler API, which TypeScript 7 lacks: hence this package's
// TypeScript 6 pin. `gate:figma-plugin-typecheck` still runs the repository's TypeScript.
import figmaPlugins from "@figma/eslint-plugin-figma-plugins";
import parser from "@typescript-eslint/parser";

const config = [
	{ ignores: ["build/**", "src/api/**"] },
	{
		files: ["**/*.ts"],
		languageOptions: {
			parser,
			parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
		},
		// No `warn` tier: `--max-warnings 0` turns Figma's advice rules into errors too.
		...figmaPlugins.flatConfigs.recommended,
	},
];

export default config;
