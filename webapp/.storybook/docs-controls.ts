export interface ExampleArgs {
	originalStoryFn?: { length: number };
	initialArgs: Record<string, unknown>;
	argTypes: Record<
		string,
		{ control?: unknown; options?: readonly unknown[]; table?: { disable?: boolean } } | undefined
	>;
	parameters: {
		docs?: { story?: { inline?: boolean; height?: string } };
		controls?: { disable?: boolean; include?: string[] | RegExp; exclude?: string[] | RegExp };
	};
}

function matches(filter: string[] | RegExp, name: string) {
	return Array.isArray(filter) ? filter.includes(name) : filter.test(name);
}

/** Docgen also finds callbacks, refs and JSX. Keep those in the prop reference. */
export function editableArgs({ initialArgs, argTypes, parameters, originalStoryFn }: ExampleArgs) {
	const { include, exclude, disable } = parameters.controls ?? {};
	// Storybook also uses the render function’s arity to recognize an args story.
	if (disable === true || originalStoryFn?.length === 0) {
		return [];
	}
	const names = new Set([...Object.keys(initialArgs), ...Object.keys(argTypes)]);
	if (Array.isArray(include)) {
		for (const name of include) {
			names.add(name);
		}
	}
	return [...names].filter((name) => {
		const { control, options, table } = argTypes[name] ?? {};
		if (
			control === false ||
			(typeof control === "object" &&
				control !== null &&
				"disable" in control &&
				control.disable === true) ||
			table?.disable === true ||
			(exclude && matches(exclude, name))
		) {
			return false;
		}
		const value = initialArgs[name];
		if (typeof value === "function" || (name === "children" && typeof value === "object")) {
			return false;
		}
		if (include) {
			return matches(include, name);
		}
		if (options !== undefined || (control !== undefined && control !== null)) {
			return true;
		}
		if (
			/^(?:on[A-Z]|aria-|data-)|^(?:id|key|ref|className|style|debug|controller|render|open|checked|defaultOpen|defaultValue|defaultChecked|value|href|src|url)$/u.test(
				name,
			)
		) {
			return false;
		}
		return typeof value === "boolean" || typeof value === "number" || typeof value === "string";
	});
}
