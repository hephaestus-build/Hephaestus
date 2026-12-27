import { cn } from "cn";
import type { PracticeDefinition, PracticeDefinitionOptions } from "@/api/types.gen";
import {
	appliesWhenLines,
	READ_NEED_LABELS,
	reviewedByLines,
	scanLines,
} from "@/areas/practices/admin/practices/practice-definition-fields";
import { PracticeGuideMarkdown } from "@/areas/practices/practice-guidance/PracticeGuideMarkdown";
import { PracticeIntro } from "@/areas/practices/practice-guidance/PracticeIntro";
import { aboutLabel } from "@/areas/practices/vocabulary/about-role-labels";
import { WorkTypeLabel } from "@/areas/practices/vocabulary/WorkTypeLabel";
import { UNTRUSTED_MARKDOWN_PROSE, UntrustedMarkdown } from "@/components/common/UntrustedMarkdown";
import { LabelledBlock } from "@/components/layout/LabelledBlock";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { CodeBlock, CodeBlockActions, CodeBlockContent } from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Separator } from "@/components/ui/separator";
import { ITEM_KIND } from "@/lib/item-kinds";

export interface WorkspacePracticeDefinitionPreviewProps {
	slug: string;
	/** The kind of item the practice reviews, which the definition itself does not carry. */
	kind: string;
	definition: PracticeDefinition;
	options: PracticeDefinitionOptions;
	version?: number;
	/**
	 * `4` where the definition sits under a record sheet's `h3` section: its labels and folds take
	 * `h4`, and the headings of the guide and of the criteria `h5`. Left out, it keeps the levels of
	 * the practice pages.
	 */
	headingLevel?: 4;
}

function Lines({ lines }: { lines: readonly string[] }) {
	return lines.length === 1 ? (
		lines[0]
	) : (
		<ul className="space-y-0.5">
			{lines.map((line) => (
				<li key={line}>{line}</li>
			))}
		</ul>
	);
}

export function WorkspacePracticeDefinitionPreview({
	slug,
	kind,
	definition,
	options,
	version,
	headingLevel,
}: WorkspacePracticeDefinitionPreviewProps) {
	const itemType = options.itemTypes.find((candidate) => candidate.kind === kind);
	const eventLabel = (name: string) =>
		itemType?.events.find((event) => event.name === name)?.label ?? name;
	const sourceLabel = (source: string) =>
		itemType?.readSources.find((option) => option.source === source)?.label ?? source;
	const stateLines = Object.entries(definition.reviewOn.state).map(([name, values]) => {
		const dimension = itemType?.reviewOnStateDimensions.find(
			(candidate) => candidate.name === name,
		);
		const valueLabel = (value: string) =>
			dimension?.values.find((candidate) => candidate.value === value)?.label ?? value;
		return `${dimension?.label ?? name}: ${values.map(valueLabel).join(", ")}`;
	});
	// A stored practice is not checked again, so one can name what its kind does not offer. Hephaestus
	// never selects it; say so here, where an admin can change it.
	const unofferedEvents = definition.reviewOn.events.filter(
		(name) => itemType !== undefined && !itemType.events.some((event) => event.name === name),
	);
	const unofferedAbout =
		itemType !== undefined &&
		definition.about !== null &&
		!itemType.aboutRoles.includes(definition.about);
	const anyEventLabel = (name: string) =>
		options.itemTypes.flatMap((type) => type.events).find((event) => event.name === name)?.label ??
		name;
	const { guidance, script, scan } = definition;
	const questions = definition.questions ?? [];
	const scanSupported = itemType?.scanSupported === true;

	return (
		<div className="space-y-6">
			<PracticeIntro
				labelAs={headingLevel === 4 ? "h4" : "h2"}
				practice={guidance}
				guidance={{
					status: "ready",
					practiceSlug: slug,
					guide: guidance.guide,
					visual: guidance.visual,
				}}
			/>

			{guidance.guide !== null && (
				// One above the guide's own headings, as the outline may not skip a level.
				<LabelledBlock
					label="Guide"
					as={headingLevel === 4 ? "h4" : "h3"}
					className="flex flex-col gap-3"
				>
					<PracticeGuideMarkdown guide={guidance.guide} headingLevel={headingLevel === 4 ? 5 : 4} />
				</LabelledBlock>
			)}

			<Separator />

			{(unofferedEvents.length > 0 || unofferedAbout) && (
				<Alert variant="warning">
					<AlertTitle>Hephaestus does not run this practice</AlertTitle>
					<AlertDescription>
						{unofferedEvents.length > 0 &&
							`It reviews on ${unofferedEvents.map(anyEventLabel).join(", ")}, which this kind of work does not offer. `}
						{unofferedAbout &&
							`It is about the ${aboutLabel(definition.about).toLowerCase()}, a role this kind of work does not have. `}
						Change its review settings to ones that this kind of work offers.
					</AlertDescription>
				</Alert>
			)}

			<section aria-label="Review settings">
				<DescriptionList>
					<DescriptionListRow label="Reviews">
						<WorkTypeLabel itemKind={kind} />
					</DescriptionListRow>
					<DescriptionListRow label="Review on">
						<Lines
							lines={
								definition.reviewOn.events.length === 0 && stateLines.length === 0
									? ["Only when someone asks"]
									: [...definition.reviewOn.events.map(eventLabel), ...stateLines]
							}
						/>
					</DescriptionListRow>
					<DescriptionListRow label="Applies when">
						<Lines lines={appliesWhenLines(definition.appliesWhen)} />
					</DescriptionListRow>
					<DescriptionListRow label="About">{aboutLabel(definition.about)}</DescriptionListRow>
					<DescriptionListRow label="Reviewed by">
						<Lines lines={reviewedByLines(definition.reviewedBy)} />
					</DescriptionListRow>
					{definition.reads.sources.length > 0 && (
						<DescriptionListRow label="Reads">
							<Lines
								lines={definition.reads.sources.map(
									({ source, need }) => `${sourceLabel(source)} (${READ_NEED_LABELS[need]})`,
								)}
							/>
						</DescriptionListRow>
					)}
					<DescriptionListRow label="Script">
						{script === null ? "Built-in" : "Practice script"}
					</DescriptionListRow>
					<DescriptionListRow label="Repository reviews">
						{scanSupported || scan !== null || kind === ITEM_KIND.repository ? (
							<Lines lines={scanLines(scan, kind)} />
						) : (
							"Repository reviews do not cover this kind of work"
						)}
					</DescriptionListRow>
					{version !== undefined && (
						<DescriptionListRow label="Version">Version {version}</DescriptionListRow>
					)}
				</DescriptionList>
			</section>

			<Accordion aria-label="Practice review details">
				<AccordionItem value="review-rule">
					<AccordionTrigger headingLevel={headingLevel}>How it decides</AccordionTrigger>
					<AccordionContent>
						{/* The editor promises "Markdown is supported", and this is the one definition field
						    that uses it. `max-w-2xl` because the drawer reaches 62rem. */}
						<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "max-w-2xl")}>
							<UntrustedMarkdown headingLevel={headingLevel === 4 ? 5 : 4} authored>
								{definition.criteria}
							</UntrustedMarkdown>
						</div>
						{questions.length > 0 && (
							<div className="mt-4 max-w-2xl space-y-2">
								<p>
									{definition.reviewedBy.by === "HEPHAESTUS"
										? "Hephaestus asks these questions in order. The first answer that is not yes decides the outcome."
										: "Hephaestus asks these questions only while it reviews this practice."}
								</p>
								<ol aria-label="Questions" className="list-decimal space-y-1 pl-5">
									{questions.map((question) => (
										<li key={question.key}>{question.text}</li>
									))}
								</ol>
							</div>
						)}
					</AccordionContent>
				</AccordionItem>
				{script !== null && (
					<AccordionItem value="practice-script">
						<AccordionTrigger headingLevel={headingLevel}>Practice script</AccordionTrigger>
						<AccordionContent>
							<CodeBlock size="sm">
								<CodeBlockActions>
									<CopyButton value={script} aria-label="Copy practice script" />
								</CodeBlockActions>
								<CodeBlockContent lineNumbers className="max-h-80">
									{script}
								</CodeBlockContent>
							</CodeBlock>
						</AccordionContent>
					</AccordionItem>
				)}
			</Accordion>
		</div>
	);
}
