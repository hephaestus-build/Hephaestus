import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";

const WEB_ADDRESS = /https?:\/\/[^\s<>"]+/giu;
/** Punctuation that ends a sentence after an address rather than belonging to it. */
const TRAILING_PUNCTUATION = /[.,;:!?)\]'"]+$/u;

type Part = { kind: "text"; text: string } | { kind: "link"; href: string };

/** Splits plain text into its words and its `http` and `https` addresses. */
function plainTextParts(text: string): Part[] {
	const parts: Part[] = [];
	let rest = 0;
	for (const match of text.matchAll(WEB_ADDRESS)) {
		const href = match[0].replace(TRAILING_PUNCTUATION, "");
		const start = match.index;
		if (start > rest) {
			parts.push({ kind: "text", text: text.slice(rest, start) });
		}
		parts.push({ kind: "link", href });
		rest = start + href.length;
	}
	if (rest < text.length) {
		parts.push({ kind: "text", text: text.slice(rest) });
	}
	return parts;
}

export interface PlainTextWithLinksProps {
	text: string;
	className?: string;
}

/**
 * Text that a person wrote, shown as written with its line breaks. Only its `http` and `https` addresses become links.
 *
 * **Use it** for a short text from an admin or a member that has no formatting, such as a notice.
 * **Not for** Markdown: use `UntrustedMarkdown`. Not for a link that the app writes: use `InlineLink`.
 *
 * No markup in the text is rendered. Each link opens in a new tab.
 */
export function PlainTextWithLinks({ text, className }: PlainTextWithLinksProps) {
	return (
		<p className={cn("text-sm break-words whitespace-pre-line", className)}>
			{plainTextParts(text).map((part, index) =>
				part.kind === "link" ? (
					// The parts of one text never reorder, so the position is a stable key.
					<InlineLink key={index} href={part.href} external>
						{part.href}
					</InlineLink>
				) : (
					<span key={index}>{part.text}</span>
				),
			)}
		</p>
	);
}
