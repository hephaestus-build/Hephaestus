import type { ReactNode } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import type { NativeProps } from "@/domain/integrations/contract/native";
import type { CitationViews } from "@/domain/integrations/contract/views";
import { ItemReference } from "@/domain/items/ItemReference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { Badge } from "@/integrations/outline/components/Badge";
import { Highlight } from "@/integrations/outline/components/Highlight";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { DocumentPreview } from "./DocumentPreview";

import { adapter } from "@/integrations/outline/artwork";
import { Surface } from "@/integrations/outline/components/Surface";
import { DocumentPath } from "@/integrations/outline/examples/DocumentPath";
import { QuestionMark } from "@/integrations/outline/foundations/glyphs";
import styles from "@/integrations/outline/foundations/Colors.module.css";

function visiblePath(item: NativeProps["to"]) {
	if (item.place !== undefined && !isAvailableReference(item.place)) {
		return;
	}
	return item.path;
}

function name(item: NativeProps["to"]) {
	return [item.title, item.nativeLabel, visiblePath(item)].find(
		(value) => value !== undefined && value.trim() !== "",
	);
}

function identity(to: NativeProps["to"]) {
	const place = isAvailableReference(to.place) ? name(to.place) : undefined;
	const title = name(to);
	const path = [
		...new Set(
			[place, visiblePath(to)].filter(
				(part): part is string => part !== undefined && part.trim() !== "" && part !== title,
			),
		),
	];
	return { title, path };
}

function ReferenceMetadata({ to, facts }: NativeProps) {
	const status = to.state === undefined ? undefined : adapter.state(to.kind, to.state.code);
	const StateIcon = status?.icon ?? QuestionMark;
	const label = to.state?.name ?? status?.label;
	return (
		<div className={styles.meta}>
			{label !== undefined &&
				(to.kind === "outline.document" && to.state?.code === "DRAFT" ? (
					<Badge>{label}</Badge>
				) : (
					<span className={styles.row}>
						<StateIcon size={iconSize.metadata} className={status?.ink} />
						<bdi>{label}</bdi>
					</span>
				))}
			{facts?.people?.map(({ person, role }) => {
				if (!isAvailableReference(person)) {
					return null;
				}
				const personName = name(person);
				return (
					personName !== undefined && (
						<span key={`${person.origin.sourceKey}-${person.id}-${role.code}`}>
							{role.name} <ItemReference to={person} level="named" interactive={false} quiet />
						</span>
					)
				);
			})}
		</div>
	);
}

function highlight(text: string, quote?: string) {
	if (quote === undefined || quote.trim() === "") {
		return text;
	}
	const start = text.indexOf(quote);
	// A second occurrence can overlap the first.
	if (start === -1 || text.includes(quote, start + 1)) {
		return text;
	}
	return (
		<>
			{text.slice(0, start)}
			<Highlight>{quote}</Highlight>
			{text.slice(start + quote.length)}
		</>
	);
}

export function Passage({
	text,
	location,
	quote,
	annotation,
}: {
	annotation?: ReactNode;
	text: string;
	location?: string;
	quote?: string;
}) {
	return (
		<div className={styles.passage}>
			{location !== undefined && (
				<h2 className={styles.excerptHeading} dir="auto">
					{location}
				</h2>
			)}
			<p dir="auto">{highlight(text, quote)}</p>
			{annotation}
		</div>
	);
}

export function ReferencePage({ to, facts, children }: NativeProps & { children?: ReactNode }) {
	if (!isAvailableReference(to)) {
		return null;
	}
	const { title, path } = identity(to);
	return (
		<div className={styles.paper}>
			{path.length > 0 && <DocumentPath path={path} />}
			{title !== undefined && (
				<h2 className={styles.pageTitle} dir="auto">
					<bdi>{title}</bdi>
				</h2>
			)}
			<ReferenceMetadata to={to} facts={facts} />
			{children}
		</div>
	);
}

export function DocumentExcerpt({
	to,
	headings,
	text,
	quote,
	annotation,
	register = "native",
}: {
	annotation?: ReactNode;
	register?: Register;
	to: NativeProps["to"];
	headings: readonly string[];
	text: string;
	quote: string;
}) {
	if (!isAvailableReference(to)) {
		return null;
	}
	return (
		<Surface register={register}>
			<ReferencePage to={to}>
				<Passage
					location={headings.length > 0 ? headings.join(" / ") : undefined}
					text={text}
					quote={quote}
					annotation={annotation}
				/>
			</ReferencePage>
		</Surface>
	);
}

/** Source, timestamp, omission notice and navigation belong to the enclosing reference. */
export function NativePreview({
	to,
	facts,
	register = "native",
}: NativeProps & { register?: Register }) {
	if (!isAvailableReference(to)) {
		return null;
	}
	const { title, path } = identity(to);
	return (
		<Surface register={register}>
			<DocumentPreview page={{ title }} path={path}>
				<ReferenceMetadata to={to} facts={facts} />
			</DocumentPreview>
		</Surface>
	);
}

export function NativeEvidence({
	to,
	facts,
	register = "native",
}: NativeProps & { register?: Register }) {
	if (!isAvailableReference(to)) {
		return null;
	}
	const evidence = facts?.evidence;
	return (
		<Surface register={register}>
			<ReferencePage to={to} facts={facts}>
				{evidence?.text !== undefined &&
					evidence.text !== "" &&
					(evidence.kind === "passage" ? (
						<Passage {...evidence} />
					) : (
						<div className={evidence.kind === "comment" ? styles.commentBody : styles.passage}>
							{evidence.location !== undefined && <strong dir="auto">{evidence.location}</strong>}
							<p dir="auto">{evidence.text}</p>
						</div>
					))}
			</ReferencePage>
		</Surface>
	);
}

export const citations = {
	Passage: ({ headings, text, quote, annotation }) => (
		<Surface register="native">
			<Passage
				location={headings.length > 0 ? headings.join(" / ") : undefined}
				text={text}
				quote={quote}
				annotation={annotation}
			/>
		</Surface>
	),
} satisfies CitationViews;
