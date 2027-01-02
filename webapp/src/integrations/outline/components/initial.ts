const initials = new Intl.Segmenter("en", { granularity: "grapheme" });

export function initial(name: string) {
	return initials.segment(name.trim()).containing(0)?.segment.toLocaleUpperCase("en-US");
}
