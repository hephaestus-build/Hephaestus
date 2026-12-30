import { cn } from "cn";
import type { FigJamDetail } from "@/api/types.gen";
import { JamCanvas, JamSection, StickyNote } from "@/integrations/figma/items/board/FigJam";
import { ItemReference } from "@/integrations/items/ItemReference";
import { asDate } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/figma/foundations/tokens.module.css";

interface WorkContentProps {
	detail: FigJamDetail;
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const { submittedBy } = detail;
	const hasSubmitter =
		isAvailableReference(submittedBy) &&
		(hasText(submittedBy.title?.trim()) || hasText(submittedBy.nativeLabel?.trim()));
	const submitted = asDate(detail.submittedAt);
	const sections = detail.sections
		.map(({ title, notes }) => ({
			title: hasText(title?.trim()) ? title : undefined,
			notes: notes.filter((note) => note.trim() !== ""),
		}))
		.filter(({ title, notes }) => hasText(title) || notes.length > 0);
	const hasSubmission = hasSubmitter || submitted !== undefined;
	if (!hasSubmission && sections.length === 0) {
		return null;
	}
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section data-agent-hidden className={cn(styles.root, "grid gap-3")}>
			<Heading className="sr-only">Board submission</Heading>
			{hasSubmission && (
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground">
					{hasSubmitter ? (
						<span>
							Submitted by <ItemReference to={submittedBy} level="named" quiet />
						</span>
					) : (
						<span>Submitted</span>
					)}
					{submitted && <Timestamp at={submitted} />}
				</div>
			)}
			{sections.length > 0 && (
				<JamCanvas>
					<div className="grid gap-4">
						{sections.map(({ title, notes }, index) => (
							<JamSection key={index} name={title}>
								{notes.length > 0 ? (
									<ul
										aria-label={title}
										className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,12.5rem),1fr))] gap-3"
									>
										{notes.map((note, position) => (
											<li key={position}>
												<StickyNote note={{ text: note }} />
											</li>
										))}
									</ul>
								) : undefined}
							</JamSection>
						))}
					</div>
				</JamCanvas>
			)}
		</section>
	);
}
