import { cn } from "cn";
import type { VisibleReference } from "@/api/types.gen";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { JamCanvas, JamSection } from "@/integrations/figma/items/board/FigJam";
import { asDate } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/figma/foundations/tokens.module.css";

interface WorkContentProps {
	detail: {
		submittedBy?: VisibleReference;
		submittedAt?: Date;
		sections: readonly { title?: string; notes: readonly string[] }[];
	};
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const { submittedBy } = detail;
	const name = isAvailableReference(submittedBy)
		? firstNonBlank(submittedBy.title?.trim(), submittedBy.nativeLabel?.trim())
		: undefined;
	const submitted = asDate(detail.submittedAt);
	const sections = detail.sections
		.map(({ title, notes }) => ({
			title: hasText(title?.trim()) ? title : undefined,
			notes: notes.filter((note) => note.trim() !== ""),
		}))
		.filter(({ title, notes }) => hasText(title) || notes.length > 0);
	const hasSubmission = hasText(name) || submitted !== undefined;
	if (!hasSubmission && sections.length === 0) {
		return null;
	}
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section data-agent-hidden className={cn(styles.root, "grid gap-3")}>
			<Heading className="sr-only">Board submission</Heading>
			{hasSubmission && (
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground">
					{hasText(name) ? (
						<span className={styles.inline}>
							<SymbolIcon name="author" />
							<span>
								Submitted by <bdi className="font-medium text-foreground">{name}</bdi>
							</span>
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
									<ul aria-label={title} className="grid gap-3 text-sm">
										{notes.map((note, position) => (
											<li key={position} className="flex items-start gap-2">
												<SymbolIcon name="sticky" className={cn(styles.muted, "mt-0.5")} />
												<bdi className="whitespace-pre-wrap">{note}</bdi>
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
