import { cn } from "cn";
import { issueColors, type GitHubIssueTypeData } from "./issue-colors";
import s from "@/integrations/github/foundations/Primer.module.css";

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
