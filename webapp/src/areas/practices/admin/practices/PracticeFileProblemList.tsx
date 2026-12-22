import { cn } from "cn";
import type { PracticeFileProblem } from "@/api/types.gen";
import { hasText } from "@/lib/text";

/** Where in the folder a problem is: its file and, where known, its line and column. */
function problemPlace({ file = "", line, column }: PracticeFileProblem) {
	// `typeof`, because a problem the server places in no line can carry `null` there on the wire.
	if (typeof line !== "number") {
		return file;
	}
	return typeof column === "number"
		? `${file}, line ${line}, column ${column}`
		: `${file}, line ${line}`;
}

/**
 * The problems of a practice folder, each placed on its file and, where known, its line and column,
 * so the reader finds it in the repository.
 */
export function PracticeFileProblemList({
	problems,
	label,
	className,
}: {
	problems: readonly PracticeFileProblem[];
	/** The list's accessible name, such as the folder it is about. */
	label: string;
	className?: string;
}) {
	return (
		<ul aria-label={label} className={cn("list-disc space-y-1 pl-4", className)}>
			{problems.map((problem, index) => (
				// Replaced whole with each answer; one place can have two problems.
				<li key={`${index}:${problemPlace(problem)}`}>
					{hasText(problem.file) && (
						<>
							<code className="break-all">{problemPlace(problem)}</code>:{" "}
						</>
					)}
					{problem.message}
				</li>
			))}
		</ul>
	);
}
