/**
 * The house filename rule writes an acronym as a word (`LlmUsage`, `admin/workspace-llm/`) and a
 * brand with an interior capital as two (`ConnectGitLabStep`), so start case alone would put "Llm"
 * and "Git Lab" in the sidebar. These read as the product spells them.
 */
const SPELLINGS: Record<string, string> = {
	ai: "AI",
	api: "API",
	css: "CSS",
	html: "HTML",
	id: "ID",
	json: "JSON",
	mcp: "MCP",
	oidc: "OIDC",
	rtl: "RTL",
	sso: "SSO",
	svg: "SVG",
	url: "URL",
	cta: "CTA",
	faq: "FAQ",
	git: "Git",
	github: "GitHub",
	gitlab: "GitLab",
	llm: "LLM",
	otp: "OTP",
	scm: "SCM",
	ui: "UI",
	xp: "XP",
};

export const startCase = (input: string): string =>
	input
		.replaceAll(/(?<lower>[a-z])(?<upper>[A-Z])/gu, "$<lower> $<upper>")
		.replaceAll(/[_-]+/gu, " ")
		.replaceAll(/Git (?<brand>Hub|Lab)/gu, "Git$<brand>")
		.trim()
		.split(/\s+/u)
		.map((word) => SPELLINGS[word.toLowerCase()] ?? word.charAt(0).toUpperCase() + word.slice(1))
		.join(" ");

/** Keep deliberate sentence case in story names. */
export function storyName(name: string) {
	return name
		.replaceAll(/\bGit (?<brand>Hub|Lab)\b/gu, "Git$<brand>")
		.replaceAll(/\b[A-Z][a-z]+\b/gu, (word) => SPELLINGS[word.toLowerCase()] ?? word);
}
