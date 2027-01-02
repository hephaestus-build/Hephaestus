import type { ReactNode } from "react";

/** Whose part of the work a question is about: the role that the question names, and the people in it. */
export interface Responsible {
	role: string;
	/** The people, who need no account here. */
	people: ReactNode;
}

export interface SubjectChecksProps {
	/**
	 * What the Checks were asked about: "Comment", "File src/Members.java", or the work itself where
	 * the page does not name it (`ItemReference`). Absent for the work as a whole on its own page.
	 */
	subject?: ReactNode;
	/**
	 * What tells this subject from the next one of its kind, after its name: "“Fix this.”", or "by Ada
	 * Lovelace". A screen reader hears it in the heading. It is not shown, because the words stand below.
	 */
	distinction?: string;
	/** Where a Finding leads to the subject. */
	id?: string;
	/** Absent where the questions are about the work only, or name different people. */
	responsible?: Responsible;
	/** The words of the subject that the answers rest on (`WorkEvidenceList`), once for all of them. */
	evidence?: ReactNode;
	/** One `CheckRecord` for each question that was asked about the subject. */
	children: ReactNode;
	/** One step below the heading that the subject stands under. Its Checks take the next step. */
	headingLevel?: 3 | 4;
}

/**
 * Everything that a review asked about one part of the work: the part with its words and its author
 * once, and below it each question with its answer.
 */
export function SubjectChecks({
	subject = "The work",
	distinction,
	id,
	responsible,
	evidence,
	children,
	headingLevel = 3,
}: SubjectChecksProps) {
	const Heading = `h${headingLevel}` as const;
	return (
		<article id={id} className="flex min-w-0 scroll-mt-4 flex-col rounded-xl border bg-card">
			<header className="flex flex-col gap-2 p-4">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<Heading className="text-sm font-medium wrap-anywhere">
						{subject}
						{distinction !== undefined && (
							<span data-agent-hidden className="sr-only">
								{distinction}
							</span>
						)}
					</Heading>
					{responsible !== undefined && <ResponsiblePeople {...responsible} />}
				</div>
				{evidence}
			</header>
			<div className="flex flex-col divide-y border-t">{children}</div>
		</article>
	);
}

/** "Author: Ada Lovelace", for the part of the work that a Check or a Finding is about. */
export function ResponsiblePeople({ role, people }: Responsible) {
	return (
		<p className="flex flex-wrap items-center gap-x-1.5 gap-y-1 text-xs">
			<span className="text-muted-foreground">{role}:</span>
			{people}
		</p>
	);
}
