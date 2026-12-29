/** A person whom the page introduces before the contributors. */
export interface TeamMember {
	/** The ID and the name of the GitHub account. */
	id: number;
	login: string;
	name: string;
	role: string;
	avatarUrl: string;
	/** Brings the face to the size that it has in the other portrait. */
	crop?: string;
	htmlUrl: string;
	websiteUrl: string;
}

export const TEAM: readonly TeamMember[] = [
	{
		id: 5_898_705,
		login: "felixtjdietrich",
		name: "Felix T.J. Dietrich",
		role: "Project lead",
		avatarUrl: "https://avatars.githubusercontent.com/u/5898705?s=160",
		crop: "origin-[52%_42%] scale-[1.14]",
		htmlUrl: "https://github.com/felixtjdietrich",
		websiteUrl: "https://aet.cit.tum.de/people/dietrich/",
	},
	{
		id: 744_067,
		login: "krusche",
		name: "Prof. Dr. Stephan Krusche",
		role: "Research group lead",
		avatarUrl: "https://avatars.githubusercontent.com/u/744067?s=160",
		htmlUrl: "https://github.com/krusche",
		websiteUrl: "https://aet.cit.tum.de/people/krusche/",
	},
];
