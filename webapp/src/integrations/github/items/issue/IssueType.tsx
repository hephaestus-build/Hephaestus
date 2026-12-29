import { cn } from "cn";
import s from "@/integrations/github/foundations/Primer.module.css";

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
export function GitHubIssueType({ type }: { type: GitHubIssueTypeData }) {
	const hue = type.color?.toLowerCase();
	return (
		<bdi
			className={cn(
				s.base,
				hue !== undefined && issueColors.some((name) => name === hue) ? s.issueType : s.pill,
			)}
			data-color={hue}
		>
			<span className="sr-only">Issue type </span>
			{type.name}
		</bdi>
	);
}
