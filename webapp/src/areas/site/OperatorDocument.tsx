import { cn } from "cn";
import type {
	AnchorHTMLAttributes,
	HTMLAttributes,
	ImgHTMLAttributes,
	InputHTMLAttributes,
	OlHTMLAttributes,
	ReactNode,
	TdHTMLAttributes,
	ThHTMLAttributes,
} from "react";
import { defaultRemarkPlugins, Streamdown } from "streamdown";

import { isSafeLegalHref, isSafeLegalImageSrc } from "@/areas/site/lib/legal";
import { MarkdownCode } from "@/components/patterns/content/MarkdownCode";
import { sectionTitleVariants } from "@/components/patterns/page/Section";
import { OutboundMark } from "@/components/ui/inline-link";
import { hasText } from "@/lib/text";

import { DocumentTable } from "./DocumentTable";
import type { DocumentHeading, DocumentOutline, DocumentSection } from "./lib/document-outline";
import { remarkHeadingIds } from "./lib/remark-heading-ids";

// Treat host-supplied legal overrides as untrusted at the browser rendering boundary.
function SafeAnchor({ href, children, className }: AnchorHTMLAttributes<HTMLAnchorElement>) {
	if (!isSafeLegalHref(href)) {
		return <span className={className}>{children}</span>;
	}
	const isExternal = /^https?:/iu.test(href);
	return (
		<a
			href={href}
			className={className}
			rel={isExternal ? "noopener noreferrer" : undefined}
			target={isExternal ? "_blank" : undefined}
		>
			{children}
			{isExternal && <OutboundMark />}
		</a>
	);
}

function SafeImage({ src, alt, className }: ImgHTMLAttributes<HTMLImageElement>) {
	if (!isSafeLegalImageSrc(src)) {
		return null;
	}
	return <img src={src} alt={alt ?? ""} className={className} />;
}

/** The checkbox of a task list has no label, and its state is announced already. */
function TaskCheckbox(props: InputHTMLAttributes<HTMLInputElement>) {
	return <input {...props} aria-label="Task" />;
}

/**
 * The elements as they are, for the prose styles below. The renderer's own put the marker of a list
 * inside its text, and a frame with buttons around a table.
 */
const PLAIN = {
	ul: ({ children }: HTMLAttributes<HTMLUListElement>) => <ul>{children}</ul>,
	ol: ({ children, start }: OlHTMLAttributes<HTMLOListElement>) => (
		<ol start={start}>{children}</ol>
	),
	li: ({ children }: HTMLAttributes<HTMLLIElement>) => <li>{children}</li>,
	blockquote: ({ children }: HTMLAttributes<HTMLQuoteElement>) => (
		<blockquote>{children}</blockquote>
	),
	hr: () => <hr />,
	table: ({ children }: HTMLAttributes<HTMLTableElement>) => (
		<DocumentTable>{children}</DocumentTable>
	),
	thead: ({ children }: HTMLAttributes<HTMLTableSectionElement>) => <thead>{children}</thead>,
	tbody: ({ children }: HTMLAttributes<HTMLTableSectionElement>) => <tbody>{children}</tbody>,
	tr: ({ children }: HTMLAttributes<HTMLTableRowElement>) => <tr>{children}</tr>,
	th: ({ children, style }: ThHTMLAttributes<HTMLTableCellElement>) => (
		<th scope="col" style={style}>
			{children}
		</th>
	),
	td: ({ children, style }: TdHTMLAttributes<HTMLTableCellElement>) => (
		<td style={style}>{children}</td>
	),
};

interface HeadingProps {
	id?: string;
	children?: ReactNode;
}

/** Each heading inside a section of level 2. */
function Subheading3({ id, children }: HeadingProps) {
	return <h3 id={id}>{children}</h3>;
}

/** Each heading inside a section of level 3. */
function Subheading4({ id, children }: HeadingProps) {
	return <h4 id={id}>{children}</h4>;
}

function headings(Heading: typeof Subheading3) {
	return { h1: Heading, h2: Heading, h3: Heading, h4: Heading, h5: Heading, h6: Heading };
}

const SHARED = { ...PLAIN, a: SafeAnchor, code: MarkdownCode, img: SafeImage, input: TaskCheckbox };
const COMPONENTS = {
	2: { ...SHARED, ...headings(Subheading3) },
	3: { ...SHARED, ...headings(Subheading4) },
};

export interface OperatorDocumentProps {
	/** The level of the document's sections: 3 below a heading of the page, 2 below only its title. */
	level?: 2 | 3;
	/** The headings in the text, with their fragments. */
	headings?: readonly DocumentHeading[];
	/** The text of one part of the document. */
	children: string;
}

const NO_HEADINGS: readonly DocumentHeading[] = [];

/** A text of the operator, set for reading. */
export function OperatorDocument({
	level = 3,
	headings: inside = NO_HEADINGS,
	children,
}: OperatorDocumentProps) {
	return (
		<div
			lang="en"
			className="prose max-w-none text-base wrap-anywhere prose-headings:mt-6 prose-headings:mb-2 prose-headings:scroll-mt-20 prose-headings:text-base prose-headings:font-semibold prose-headings:text-balance prose-p:my-3 prose-p:text-pretty prose-blockquote:border-s-2 prose-blockquote:font-normal prose-blockquote:not-italic prose-ol:my-3 prose-ul:my-3 prose-li:my-1.5 prose-table:my-0 prose-th:text-start [&_blockquote_p]:before:content-none [&_blockquote_p]:after:content-none [&>div>:first-child]:mt-0 [&>div>:last-child]:mb-0"
		>
			{/* Empty `rehypePlugins` drops Streamdown's default rehype-raw, and its bundled
			    rehype-harden ships `allowedProtocols: ["*"]`, so COMPONENTS is the only
			    thing keeping `javascript:` and unknown schemes out of the DOM. */}
			<Streamdown
				mode="static"
				remarkPlugins={[
					...Object.values(defaultRemarkPlugins),
					[remarkHeadingIds, { headings: inside }],
				]}
				rehypePlugins={[]}
				remarkRehypeOptions={{ allowDangerousHtml: false }}
				parseIncompleteMarkdown={false}
				components={COMPONENTS[level]}
			>
				{children}
			</Streamdown>
		</div>
	);
}

export interface OperatorNoticeProps {
	outline: DocumentOutline;
	/** The title of the document. Absent where the title of the page says the same. */
	title?: string;
}

/** The whole text of the operator in one column. */
export function OperatorNotice({ outline, title }: OperatorNoticeProps) {
	const level = title === undefined ? 2 : 3;
	return (
		<div ref={scrollToFragment}>
			{title !== undefined && (
				<div className="mb-3">
					<NoticeTitle title={title} updated={outline.facts.updated} />
				</div>
			)}
			{outline.intro !== "" && (
				<OperatorDocument level={level} headings={outline.introHeadings}>
					{outline.intro}
				</OperatorDocument>
			)}
			{outline.sections.map((section) => (
				<OperatorSection key={section.id} section={section} level={level} />
			))}
		</div>
	);
}

/** The title of the document, with its date below. */
export function NoticeTitle({ title, updated }: { title: string; updated: string | undefined }) {
	return (
		<div className="space-y-1">
			<h2 className={sectionTitleVariants({ size: "lg" })}>{title}</h2>
			{hasText(updated) && <LastUpdated>{updated}</LastUpdated>}
		</div>
	);
}

export function LastUpdated({ children }: { children: string }) {
	return <p className="text-sm text-muted-foreground">Last updated: {children}</p>;
}

/**
 * The browser and the router look for the fragment of the address before the text has loaded. Attach to
 * the text, so that a link to one of its headings still leads there.
 */
export function scrollToFragment(element: HTMLElement | null) {
	const { hash } = window.location;
	if (element !== null && hash.length > 1) {
		document.getElementById(hash.slice(1))?.scrollIntoView();
	}
}

export interface OperatorSectionProps {
	section: DocumentSection;
	level?: 2 | 3;
}

/** One section of the document, at the address of its heading. */
export function OperatorSection({ section, level = 3 }: OperatorSectionProps) {
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section
			id={section.id}
			tabIndex={-1}
			aria-labelledby={`${section.id}-title`}
			className="scroll-mt-20 not-first:mt-8 focus-visible:outline-hidden"
		>
			<Heading
				id={`${section.id}-title`}
				className={cn(sectionTitleVariants({ size: level === 2 ? "lg" : "md" }), "mb-3")}
			>
				{section.label}
			</Heading>
			<OperatorDocument level={level} headings={section.headings}>
				{section.markdown}
			</OperatorDocument>
		</section>
	);
}
