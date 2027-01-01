// The callback accepts 4 MiB. JSON escapes one UTF-16 unit into at most six bytes.
const size = 524_288;

export function partsOf(text: string) {
	const parts = [];
	for (let from = 0; from < text.length;) {
		let to = Math.min(from + size, text.length);
		// Half of a surrogate pair cannot be encoded as UTF-8.
		if (to < text.length && /[\uD800-\uDBFF]/u.test(text.charAt(to - 1))) {
			to -= 1;
		}
		parts.push(text.slice(from, to));
		from = to;
	}
	return parts;
}
