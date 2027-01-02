import { displayHost } from "@/domain/integrations/tools";
import type { Source } from "./grammar";

/** A connected source, or a tool by itself. */
type NamedSource = Pick<Source, "name"> & Partial<Pick<Source, "mark" | "provider" | "server">>;

/** The name remains visible in forced colors. */
function SourceName({ source }: { source: NamedSource }) {
	const Mark = source.mark;
	return (
		<span className="inline-flex max-w-full shrink-0 items-center gap-1.5 text-xs font-normal text-foreground">
			{Mark && (
				<Mark
					aria-hidden
					size={14}
					className="shrink-0 text-black dark:text-white forced-colors:hidden"
				/>
			)}
			<bdi className="wrap-anywhere">{source.name}</bdi>
		</span>
	);
}

export function SourceLabel({ source }: { source: NamedSource }) {
	const host = displayHost(source.provider, source.server);
	return (
		<span className="inline-flex max-w-full flex-wrap items-center gap-x-1.5 gap-y-1 align-middle">
			<SourceName source={source} />
			{host !== undefined && (
				<bdi dir="ltr" className="text-xs wrap-anywhere text-muted-foreground">
					{host}
				</bdi>
			)}
		</span>
	);
}
