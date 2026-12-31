export const issueColors = [
	"gray",
	"blue",
	"green",
	"yellow",
	"orange",
	"red",
	"pink",
	"purple",
] as const;
type Hue = (typeof issueColors)[number];
export interface GitHubIssueTypeData {
	name: string;
	color: Hue | Uppercase<Hue> | null;
}
