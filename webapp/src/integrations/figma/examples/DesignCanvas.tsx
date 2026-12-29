import { cn } from "cn";
import type { ReactNode } from "react";
import type { Handoff } from "@/integrations/figma/components/states";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import { DevStatus, LayerRow, type Layer, type Surface } from "./Design";
import d from "./DesignCanvas.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function LayerPanel({
	layers,
	pages,
	register = "native",
}: Surface & {
	layers: readonly Layer[];
	pages?: readonly { name: string; selected?: boolean }[];
}) {
	return (
		<div
			className={cn(s.root, d.layers, register === "native" && s.panel)}
			data-register={register}
		>
			{pages && (
				<div className={d.pages}>
					<strong className={s.inline}>
						Pages <SymbolIcon name="plus" className={s.trailing} />
					</strong>
					{pages.map((page) => (
						<LayerRow key={page.name} register={register} layer={{ ...page, kind: "page" }} />
					))}
				</div>
			)}
			<strong className={s.inline}>
				Layers <SymbolIcon name="collapse" className={s.trailing} />
			</strong>
			{layers.map((layer, index) => (
				<LayerRow layer={layer} key={`${layer.name}/${index}`} register={register} />
			))}
		</div>
	);
}

export function DesignCanvas({ children }: { children: ReactNode }) {
	return <div className={cn(s.root, d.canvas)}>{children}</div>;
}

interface Frame {
	name: string;
	handoff?: Handoff;
}
export function DesignFrame({
	frame,
	register = "native",
	children,
}: Surface & { frame: Frame; children: ReactNode }) {
	return (
		<div className={cn(s.root, d.frame)} data-register={register}>
			<div className={d.legend}>
				<LayerRow layer={{ kind: "frame", name: frame.name }} register="compact" />
				{frame.handoff && <DevStatus handoff={frame.handoff} register={register} />}
			</div>
			<div className={d.artboard}>{children}</div>
		</div>
	);
}

export function Selection({
	width,
	height,
	kind = "frame",
	children,
}: {
	width: number;
	height: number;
	kind?: "frame" | "component" | "instance";
	children: ReactNode;
}) {
	return (
		<div className={cn(s.root, d.selection)} data-kind={kind}>
			{children}
			<span aria-hidden />
			<span aria-hidden />
			<span aria-hidden />
			<span aria-hidden />
			<bdi dir="ltr">
				{formatNumber(width)} × {formatNumber(height)}
			</bdi>
		</div>
	);
}

export interface Property {
	name: string;
	value: string;
	previous?: string;
}
export function Properties({
	title,
	items,
	register = "native",
}: Surface & { title: string; items: readonly Property[] }) {
	return (
		<div
			className={cn(s.root, d.properties, register === "native" && s.panel)}
			data-register={register}
		>
			<strong>
				<bdi>{title}</bdi>
			</strong>
			<dl>
				{items.map((item) => (
					<div key={item.name}>
						<dt>{item.name}</dt>
						<dd>
							{item.previous !== undefined && (
								<>
									<del>
										<bdi>{item.previous}</bdi>
									</del>
									<span> → </span>
								</>
							)}
							<bdi>{item.value}</bdi>
						</dd>
					</div>
				))}
			</dl>
		</div>
	);
}

export function ComponentSet({
	name,
	register = "native",
	children,
}: Surface & { name: string; children: ReactNode }) {
	return (
		<div className={cn(s.root, d.set)} data-register={register}>
			<span className={cn(s.inline, s.purple)}>
				<SymbolIcon name="set" size={14} />
				<bdi>{name}</bdi>
			</span>
			<div>{children}</div>
		</div>
	);
}
