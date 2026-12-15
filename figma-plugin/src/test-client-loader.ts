import { registerHooks } from "node:module";

export function generatedClientLoader() {
	// Vite resolves the generated client's .js imports to TypeScript in the panel build.
	return registerHooks({
		resolve(specifier, context, next) {
			const fromApi = context.parentURL?.startsWith(new URL("api/", import.meta.url).href) === true;
			return next(
				fromApi && specifier.endsWith(".js") ? `${specifier.slice(0, -3)}.ts` : specifier,
				context,
			);
		},
	});
}
