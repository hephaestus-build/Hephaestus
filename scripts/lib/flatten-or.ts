const OR = " OR ";

/** A term of an `OR`. `nested` holds the terms of a group that is the whole term, and is empty for any other term. */
interface Term {
	text: string;
	nested: readonly string[];
}

/** The texts of the terms. A term that is an `OR` in parentheses gives its own terms, if another term is beside it. */
function flatTerms(terms: readonly Term[]): string[] {
	return terms.flatMap(({ text, nested }) =>
		terms.length > 1 && nested.length > 1 ? nested : [text],
	);
}

/**
 * The definition with `((a OR b) OR c)` as `(a OR b OR c)`. PostgreSQL stores a row comparison, such as
 * `(x, y) IN ((1, 2), (3, 4))`, as nested pairs, and a dump and restore or pg_upgrade parses the printed form as one
 * `OR`. Both mean the same. Only an `OR` directly inside an `OR` loses its parentheses, so a changed grouping with
 * `AND` or `NOT` still prints differently.
 */
export function flattenOr(definition: string): string {
	const outer: Term[][] = [];
	let terms: Term[] = [{ text: "", nested: [] }];
	// Quoted text is one token, so a parenthesis or an OR inside it changes nothing.
	for (const [token] of definition.matchAll(/'[^']*'|"[^"]*"| OR |[\s\S]/gu)) {
		if (token === "(") {
			outer.push(terms);
			terms = [{ text: "", nested: [] }];
		} else if (token === OR) {
			terms.push({ text: "", nested: [] });
		} else {
			let added = token;
			let nested: string[] = [];
			if (token === ")") {
				const parent = outer.pop();
				if (parent === undefined) {
					throw new Error(`The definition closes a group that it did not open: ${definition}`);
				}
				nested = flatTerms(terms);
				added = `(${nested.join(OR)})`;
				terms = parent;
			}
			const term = terms.at(-1);
			if (term !== undefined) {
				term.nested = term.text === "" ? nested : [];
				term.text += added;
			}
		}
	}
	if (outer.length > 0) {
		throw new Error(`The definition does not close each group: ${definition}`);
	}
	return flatTerms(terms).join(OR);
}
