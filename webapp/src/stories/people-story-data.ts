import type { Contributor } from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { ProjectManager } from "@/components/site/about/ProjectManagerCard";

const AVATAR_FILLS = ["#2563eb", "#0d9488", "#9333ea", "#ea580c", "#db2777", "#4d7c0f"] as const;

/**
 * An avatar that a story can show with no network: an inline SVG silhouette on one of six fills,
 * picked by `seed`. A remote avatar makes the story wait on a third-party host, and it shows the
 * face of a real person who never agreed to appear in the catalog.
 */
export function storyAvatar(seed: number): string {
	const fill = AVATAR_FILLS[seed % AVATAR_FILLS.length] ?? AVATAR_FILLS[0];
	const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" fill="${fill}"/><circle cx="32" cy="25" r="11" fill="#fff" fill-opacity=".85"/><path d="M12 64c1-13 9-20 20-20s19 7 20 20z" fill="#fff" fill-opacity=".85"/></svg>`;
	return `data:image/svg+xml,${encodeURIComponent(svg)}`;
}

const contributor = (id: number, login: string, name: string): Contributor => ({
	id,
	login,
	name,
	avatarUrl: storyAvatar(id),
	htmlUrl: `https://github.com/${login}`,
});

/** One fictional GitHub contributor, the first of `STORY_CONTRIBUTORS`. */
export const STORY_CONTRIBUTOR = contributor(1, "ada-lindqvist", "Ada Lindqvist");

/** Fictional GitHub contributors, in the order the contributors endpoint returns them. */
export const STORY_CONTRIBUTORS: Contributor[] = [
	STORY_CONTRIBUTOR,
	contributor(2, "bo-okafor", "Bo Okafor"),
	contributor(3, "chen-wei-dev", "Chen Wei"),
	contributor(4, "dana-reyes", "Dana Reyes"),
	contributor(5, "emeka-nwosu", "Emeka Nwosu"),
	contributor(6, "farah-haddad", "Farah Haddad"),
	contributor(7, "gus-moreau", "Gus Moreau"),
	contributor(8, "hana-sato", "Hana Sato"),
];

/** The longest name and login that a contributor card must still lay out. */
export const STORY_LONG_NAME_CONTRIBUTOR = contributor(
	9,
	"maximilian-friedrich-longername",
	"Dr. Maximilian Friedrich von Hohenberg-Schönberg",
);

/** A fictional project lead for the About page. Production reads the real one from its route. */
export const STORY_PROJECT_LEAD = {
	id: 101,
	login: "robin-hale",
	name: "Robin Hale",
	title: "Project lead",
	description:
		"Robin started Hephaestus as a research project and leads the open-source project. The research studies how feedback on day-to-day software work can support developer learning.",
	avatarUrl: storyAvatar(101),
	htmlUrl: "https://github.com/robin-hale",
	websiteUrl: "https://example.com/robin-hale",
} satisfies ProjectManager;
