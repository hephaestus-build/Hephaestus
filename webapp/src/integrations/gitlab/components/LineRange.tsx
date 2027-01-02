import { cn } from "cn";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export interface Selection {
	side: "OLD" | "NEW";
	startLine: number;
	endLine: number;
}
export function validRange(selection?: Selection): selection is Selection {
	return (
		selection !== undefined &&
		["NEW", "OLD"].includes(selection.side) &&
		Number.isSafeInteger(selection.startLine) &&
		Number.isSafeInteger(selection.endLine) &&
		selection.startLine > 0 &&
		selection.endLine >= selection.startLine
	);
}
export function GitLabLineRange({ selection }: { selection: Selection }) {
	if (!validRange(selection)) {
		return null;
	}
	const { startLine, endLine, side } = selection;
	const sign = side === "NEW" ? "+" : "-";
	return (
		<span
			dir="ltr"
			className={cn(css.base, parts.location)}
			data-side={side}
			role="img"
			aria-label={`${side === "NEW" ? "New" : "Old"} ${startLine === endLine ? `line ${startLine}` : `lines ${startLine} to ${endLine}`}`}
		>
			<bdi>
				{sign}
				{startLine}
			</bdi>
			{startLine !== endLine && (
				<>
					to{" "}
					<bdi>
						{sign}
						{endLine}
					</bdi>
				</>
			)}
		</span>
	);
}
