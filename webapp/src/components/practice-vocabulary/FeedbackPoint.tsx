import { ArrowRight } from "lucide-react";

import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { InlineLink } from "@/components/ui/inline-link";
import { hasText } from "@/lib/text";

export interface FeedbackPointData {
	kind?: "IMPROVE" | "ANSWER" | "KEEP";
	seen: string;
	why: string | null;
	next: string | null;
	example: string | null;
	practiceNames: string[];
	places: { label: string; quote: string | null; href: string | null }[];
}

export function FeedbackPoint({
	point,
	showHeadline = true,
}: {
	point: FeedbackPointData;
	showHeadline?: boolean;
}) {
	if (
		!showHeadline &&
		!hasText(point.why) &&
		!hasText(point.next) &&
		point.example === null &&
		point.places.length === 0
	) {
		return null;
	}

	return (
		<div className="space-y-3">
			{showHeadline && <p className="font-semibold">{point.seen}</p>}
			{hasText(point.why) && (
				<div className={`${UNTRUSTED_MARKDOWN_PROSE} [--tw-prose-body:var(--muted-foreground)]`}>
					<UntrustedMarkdown>{point.why}</UntrustedMarkdown>
				</div>
			)}
			{hasText(point.next) && (
				<div className="flex items-start gap-2 font-normal text-foreground">
					<ArrowRight className="mt-1 size-4 shrink-0" aria-hidden />
					<div className={UNTRUSTED_MARKDOWN_PROSE}>
						<UntrustedMarkdown>{point.next}</UntrustedMarkdown>
					</div>
				</div>
			)}
			{point.example !== null && (
				<pre className="overflow-auto rounded-md bg-muted p-3 text-xs">
					<code>{point.example}</code>
				</pre>
			)}
			{point.places.length > 0 && (
				<ul aria-label="Work referenced" className="divide-y rounded-md border">
					{point.places.map(({ label, quote, href }) => (
						<li key={href ?? label} className="space-y-1 px-3 py-2">
							{href === null ? <span>{label}</span> : <InlineLink href={href}>{label}</InlineLink>}
							{quote !== null && <blockquote className="text-muted-foreground">{quote}</blockquote>}
						</li>
					))}
				</ul>
			)}
			{showHeadline && point.practiceNames.length > 0 && (
				<p className="text-xs text-muted-foreground">{point.practiceNames.join(" · ")}</p>
			)}
		</div>
	);
}
