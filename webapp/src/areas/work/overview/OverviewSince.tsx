import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";

import type { OverviewFact, OverviewLinks, OverviewSince as Since } from "./work-overview";

export interface OverviewSinceProps extends Pick<OverviewLinks, "listLink"> {
	since: Since;
}

/**
 * What happened since the reader last looked, as counted facts in each tool's own words. A fact
 * that asks something of the reader stands first. Each fact opens its items.
 */
export function OverviewSince({ since, listLink }: OverviewSinceProps) {
	const facts = since.facts.filter((fact) => fact.count > 0);
	const ordered = [
		...facts.filter((fact) => fact.forReader === true),
		...facts.filter((fact) => fact.forReader !== true),
	];
	return (
		<section
			aria-label={since.label}
			className="flex flex-wrap items-baseline gap-x-5 gap-y-2 rounded-xl border bg-card px-4 py-3"
		>
			<h2 className="text-sm font-medium text-muted-foreground">{since.label}</h2>
			{ordered.length === 0 ? (
				<p className="text-sm text-muted-foreground">Nothing new</p>
			) : (
				<ul className="flex flex-wrap items-baseline gap-x-5 gap-y-2">
					{ordered.map((fact) => (
						<li key={fact.key}>
							<Fact fact={fact} listLink={listLink} />
						</li>
					))}
				</ul>
			)}
		</section>
	);
}

function Fact({ fact, listLink }: { fact: OverviewFact } & Pick<OverviewLinks, "listLink">) {
	const Icon = useWorkGlyph(fact.kind ?? "tool", fact.provider);
	return (
		<span className="inline-flex items-center gap-1.5">
			<Icon
				aria-hidden
				className={cn(
					"size-3.5 shrink-0",
					fact.forReader === true ? "text-highlight" : "text-muted-foreground",
				)}
			/>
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
