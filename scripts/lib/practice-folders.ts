import { parse } from "yaml";
import { z } from "zod";

const slug = z.string().regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/u);
// The server ignores a key that it does not know, so a mistyped key is refused here.
const identity = z.strictObject({
	domain: z.string().optional(),
	key: z.string().optional(),
	classes: z.array(z.array(z.string())).optional(),
	related: z.array(z.string()).optional(),
	formerly: z.array(z.string()).optional(),
});
const index = z.strictObject({
	version: z.string(),
	groups: z.array(
		z.strictObject({
			slug,
			name: z.string(),
			description: z.string().nullish(),
			icon: z.string().nullish(),
			color: z.string().nullish(),
			practices: z.array(z.strictObject({ slug, identity: identity.optional() })),
		}),
	),
	retiredIdentities: z.array(z.unknown()).optional(),
});
const header = z.object({
	format: z.literal("hephaestus.practice/1"),
	group: slug,
	kind: z.string(),
	name: z.string(),
	reviewOn: z.object({ events: z.array(z.string()) }),
	reads: z.object({ contract: z.string() }),
	reviewedBy: z.object({ by: z.string() }),
	lineNotes: z.boolean().default(false),
	scan: z.unknown().optional(),
	guidance: z
		.object({
			whyItMatters: z.string().nullable().default(null),
			whatGoodLooksLike: z.string().nullable().default(null),
			goingWell: z.string().nullable().default(null),
			visualAlt: z.string().optional(),
		})
		.prefault({}),
});

/** Read the fields used by repository checks and previews. The server validates the complete folder. */
export function practiceIndex(text: string) {
	return index.parse(parse(text));
}

export function practiceText(group: string, slugName: string, text: string) {
	const source = text.replaceAll("\r\n", "\n");
	const end = source.indexOf("\n---\n", 4);
	if (!source.startsWith("---\n") || end === -1) {
		throw new Error(`${group}/${slugName}/practice.md needs front matter`);
	}
	const { group: declared, kind, ...fields } = header.parse(parse(source.slice(4, end)));
	if (group !== declared) {
		throw new Error(`${group}/${slugName}/practice.md names group ${declared}`);
	}
	const folder = `practices/${group}/${slugName}`;
	const alt = fields.guidance.visualAlt;
	return {
		slug: slugName,
		kind,
		definition: { ...fields, criteria: source.slice(end + 5).replace(/\n$/u, "") },
		visualResource: alt === undefined ? undefined : { file: `${folder}/visual.svg`, alt },
	};
}
