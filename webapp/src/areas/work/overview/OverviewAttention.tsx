import { Duration } from "@/components/patterns/metrics/Duration";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";

import type {
	OverviewAttention as Attention,
	OverviewFact,
	OverviewLinks,
	OverviewSince,
} from "./work-overview";

export interface OverviewAttentionProps extends Pick<OverviewLinks, "listLink"> {
	attention: readonly Attention[];
}

/**
 * What waits for the reader, by its state in the tool and under the tool's own words. Each state
 * opens its work, oldest first. The list has no heading of its own: its entries name themselves.
 */
export function OverviewAttention({ attention, listLink }: OverviewAttentionProps) {
	return (
		<ul
			aria-label={attention.map((entry) => entry.label).join(", ")}
			className="flex flex-wrap gap-3"
		>
			{attention.map((entry) => (
				<li key={entry.key} className="min-w-64 flex-1 @2xl:flex-none">
					<Entry entry={entry} listLink={listLink} />
				</li>
			))}
		</ul>
	);
}

function Entry({ entry, listLink }: { entry: Attention } & Pick<OverviewLinks, "listLink">) {
	const Icon = useWorkGlyph(entry.kind ?? "tool", entry.provider);
	const now = useNow();
	return (
		<div className="flex items-center justify-between gap-3 rounded-xl border bg-card px-4 py-3">
			<p className="flex min-w-0 items-center gap-2 text-sm font-medium">
				<Icon aria-hidden className="size-4 shrink-0 text-highlight" />
				<InlineLink tone="inherit" lines={1} render={listLink?.(entry.query)}>
					{entry.label}
				</InlineLink>
			</p>
			<p className="flex shrink-0 items-baseline gap-2">
				{entry.oldest !== undefined && (
					<span className="text-xs text-muted-foreground tabular-nums">
						Oldest <Duration ms={Math.max(0, now - entry.oldest.getTime())} />
					</span>
				)}
				<span className="text-lg leading-none font-semibold tabular-nums">
					{formatNumber(entry.count)}
					{entry.more === true && (
						<>
							<span aria-hidden>+</span>
							<span className="sr-only"> or more</span>
						</>
					)}
				</span>
			</p>
		</div>
	);
}

export interface OverviewSinceLineProps extends Pick<OverviewLinks, "listLink"> {
	since: OverviewSince;
}

/** What happened since the reader last looked, as counts in each tool's own words. Each opens its work. */
export function OverviewSinceLine({ since, listLink }: OverviewSinceLineProps) {
	const facts = since.facts.filter((fact) => fact.count > 0);
	if (facts.length === 0) {
		return null;
	}
	return (
		<section aria-label={since.label} className="flex flex-wrap items-baseline gap-x-5 gap-y-1.5">
			<h2 className="text-sm text-muted-foreground">{since.label}</h2>
			<ul className="flex flex-wrap items-baseline gap-x-5 gap-y-1.5">
				{facts.map((fact) => (
					<li key={fact.key}>
						<Fact fact={fact} listLink={listLink} />
					</li>
				))}
			</ul>
		</section>
	);
}

function Fact({ fact, listLink }: { fact: OverviewFact } & Pick<OverviewLinks, "listLink">) {
	const Icon = useWorkGlyph(fact.kind ?? "tool", fact.provider);
	return (
		<span className="inline-flex items-center gap-1.5">
			<Icon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />
			<InlineLink
				tone="muted"
				size="sm"
				render={fact.query === undefined ? undefined : listLink?.(fact.query)}
			>
				<span className="font-semibold text-foreground tabular-nums">
					{formatNumber(fact.count)}
				</span>{" "}
				{fact.count === 1 ? fact.noun.one : fact.noun.many}
			</InlineLink>
		</span>
	);
}
