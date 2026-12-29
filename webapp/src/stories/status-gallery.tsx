import { type StatusDefs, statusValues } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

/**
 * Every value of one registry as a badge beside its description. A gallery is where the two registry
 * rules are checkable by eye: badge variants collapse, so the icon is the channel left when colour is
 * unavailable, and within one enum no two entries may share an icon.
 */
export function StatusGallery<TValue extends string>({
	heading,
	defs,
}: {
	heading: string;
	defs: StatusDefs<TValue>;
}) {
	return (
		<section className="space-y-2">
			<h3 className="text-sm font-semibold">{heading}</h3>
			<dl className="space-y-1.5">
				{statusValues(defs).map((value) => (
					<div key={value} className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
						<dt className="shrink-0">
							<StatusBadge def={defs[value]} />
						</dt>
						<dd className="text-sm text-muted-foreground">{defs[value].description}</dd>
					</div>
				))}
			</dl>
		</section>
	);
}
