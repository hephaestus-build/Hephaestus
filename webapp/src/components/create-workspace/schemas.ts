import { z } from "zod";

/** Step 1: the GitLab access token. */
export const connectionSchema = z.object({
	personalAccessToken: z
		.string()
		.transform((v) => v.trim())
		.pipe(z.string().min(1, "Enter an access token")),
});

/**
 * What a typed slug means: lowercase, with spaces and underscores as hyphens, so "My Team" and
 * "Team_A" are accepted. The field keeps what was typed until the reader leaves it, so the caret
 * never jumps; the checks below and the request read this form.
 */
export function normalizeTypedSlug(typed: string): string {
	return typed
		.trim()
		.toLowerCase()
		.replaceAll(/[\s_]+/gu, "-");
}

// The server's `ReadableName` rule: it refuses hidden formatting, such as direction overrides and
// zero-width characters, control characters, line breaks, and letters that render as blank space. A
// zero-width joiner between two emoji stays. A joiner or non-joiner between two letters of one script
// stays where it changes how they join. Without this copy, the server refuses the name and the form
// marks no field.
const EMOJI_JOINER = String.raw`(?<=\p{Extended_Pictographic}(?:[\u{1F3FB}-\u{1F3FF}]|\uFE0F)?)\u200D(?=\p{Extended_Pictographic})`;
const JOINER_SCRIPTS = [
	"Arabic",
	"Syriac",
	"Nko",
	"Mongolian",
	"Adlam",
	"Devanagari",
	"Bengali",
	"Gurmukhi",
	"Gujarati",
	"Oriya",
	"Tamil",
	"Telugu",
	"Kannada",
	"Malayalam",
	"Sinhala",
];
const LETTER_JOINERS = JOINER_SCRIPTS.map(
	(script) =>
		String.raw`(?<=[\p{L}\p{M}])(?<=\p{Script=${script}})[\u200C\u200D](?=[\p{L}\p{M}])(?=\p{Script=${script}})`,
);
const KEPT_JOINER = new RegExp([EMOJI_JOINER, ...LETTER_JOINERS].join("|"), "gu");
const HIDDEN_OR_BLANK =
	/[\u034F\u17B4\u17B5\u115F\u1160\u2800\u3164\uFFA0\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u;

function isReadableName(name: string): boolean {
	return !HIDDEN_OR_BLANK.test(name.replaceAll(KEPT_JOINER, ""));
}

/**
 * Step 3: Workspace display name and slug. The form shows the first problem with each field, so the
 * checks go from the most general to the most specific.
 */
export const workspaceDetailsSchema = z.object({
	displayName: z
		.string()
		.transform((v) => v.trim())
		.pipe(
			z
				.string()
				.min(1, "Enter a display name")
				.max(120, "Use 120 characters or fewer")
				.refine(isReadableName, "Remove the hidden or blank-looking characters from the name"),
		),
	workspaceSlug: z
		.string()
		.transform(normalizeTypedSlug)
		.pipe(
			z
				.string()
				.min(3, "Enter a short name of 3 to 51 characters: a to z, 0 to 9, or hyphens")
				.max(51, "Use 51 characters or fewer")
				.regex(/^[a-z0-9-]+$/u, "Use only lowercase letters, digits, and hyphens")
				.regex(/^[a-z0-9]/u, "Start with a lowercase letter or digit")
				.regex(/[a-z0-9]$/u, "End with a lowercase letter or digit")
				.refine((s) => !s.includes("--"), "Do not use two hyphens in a row"),
		),
});
export type WorkspaceDetailsData = z.infer<typeof workspaceDetailsSchema>;
