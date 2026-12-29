import { cn } from "cn";
import type { ReactNode } from "react";
import { Counter } from "@/integrations/figma/components/Counter";
import type { Handoff } from "@/integrations/figma/components/states";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import { DevStatus, FigmaPath, type Surface } from "./Design";
import d from "./ReadyForDev.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

const kinds = ["section", "frame", "component"] as const;
interface Design {
	kind: (typeof kinds)[number];
	page: string;
	name: string;
	status: Exclude<Handoff, { status: "NONE" }>;
	actor: string;
	action: "added a new version of the design" | "marked as ready for dev" | "marked as completed";
	when: string;
	preview: ReactNode;
}
export function ReadyForDev({
	designs,
	register = "native",
}: Surface & { designs: readonly Design[] }) {
	const scope = kinds
		.flatMap((kind) => {
			const count = designs.filter((design) => design.kind === kind).length;
			return count === 0 ? [] : [`${formatNumber(count)} ${kind}${count === 1 ? "" : "s"}`];
		})
		.join(", ");
	const pages = new Set(designs.map((design) => design.page)).size;
	const ready = designs.filter((design) => design.status.status === "READY_FOR_DEV").length;
	return (
		<div className={cn(s.root, d.feed, register === "native" && s.panel)}>
			<strong className={s.inline}>
				<SymbolIcon name="code" className={s.green} />
				Ready for dev
			</strong>
			{designs.length > 0 && (
				<span className={s.muted}>
					{scope} across {formatNumber(pages)} {pages === 1 ? "page" : "pages"}
				</span>
			)}
			<div className={s.split}>
				<span className={d.active}>All</span>
				<span className={s.inline}>
					Ready <Counter value={ready} />
				</span>
				<span className={s.inline}>
					Completed <Counter value={designs.length - ready} />
				</span>
				<span className={s.muted}>Recent activity</span>
			</div>
			{designs.length === 0 && <span className={s.muted}>No designs</span>}
			{designs.map(({ kind, page, name, status, actor, action, when, preview }) => (
				<div key={`${kind}/${page}/${name}`} className={d.entry}>
					<div>
						<strong>
							<bdi>{actor}</bdi>
						</strong>{" "}
						{action} <span className={s.subtitle}>· {when}</span>
						{status.note !== undefined && (
							<div className={s.muted} dir="auto">
								{status.note}
							</div>
						)}
					</div>
					<div className={s.split}>
						<FigmaPath
							register="compact"
							parts={[
								{ icon: "page", name: page },
								{ icon: kind, name },
							]}
						/>
						<DevStatus
							handoff={{ status: status.status, changed: status.changed }}
							register={register}
						/>
					</div>
					{preview}
				</div>
			))}
		</div>
	);
}
