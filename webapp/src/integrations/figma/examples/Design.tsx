import { cn } from "cn";
import type { ReactNode } from "react";
import type { NativeState, Register } from "@/domain/integrations/contract/define-integration";
import {
	branchStates,
	changed,
	devStates,
	type Handoff,
} from "@/integrations/figma/components/states";
import { SymbolIcon, type SymbolName } from "@/integrations/figma/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Surface {
	register?: Register;
}

export function State({ value, register = "native" }: Surface & { value: NativeState }) {
	const Icon = value.icon;
	return (
		<span className={cn(s.root, s.status, value.ink)} data-register={register}>
			<Icon aria-hidden size={14} />
			<span>{value.label}</span>
		</span>
	);
}

export function DevStatus({ handoff, register = "native" }: Surface & { handoff: Handoff }) {
	const { status } = handoff;
	const edited = status !== "NONE" && handoff.changed === true;
	const current = devStates[status];
	const Icon = (edited ? changed : current).icon;
	return (
		<span className={cn(s.root, s.handoff)} data-register={register}>
			<span className={cn(s.inline, edited ? changed.ink : current.ink)}>
				<span className={s.devIcon} data-state={edited ? "CHANGED" : status}>
					<Icon aria-hidden size={13} />
				</span>
				<span>
					{current.label}
					{edited && <> · {changed.label}</>}
				</span>
			</span>
			{status !== "NONE" && handoff.note !== undefined && (
				<bdi className={s.subtitle}>{handoff.note}</bdi>
			)}
		</span>
	);
}

type LayerKind =
	| "page"
	| "section"
	| "frame"
	| "component"
	| "instance"
	| "set"
	| "variant"
	| "layout"
	| "text"
	| "box"
	| "vector"
	| "variable";
const layerNames: Partial<Record<LayerKind, string>> = {
	set: "component set",
	layout: "auto layout",
	box: "rectangle",
};
export interface Layer {
	kind: LayerKind;
	name: string;
	depth?: 0 | 1 | 2 | 3;
	selected?: boolean;
	expanded?: boolean;
	visibility?: "hidden" | "locked";
}

export function LayerRow({ layer, register = "native" }: Surface & { layer: Layer }) {
	const component = ["component", "instance", "set", "variant"].includes(layer.kind);
	return (
		<span
			className={cn(s.root, s.layer, component && s.purple)}
			data-register={register}
			data-depth={layer.depth}
			data-kind={layer.kind}
			data-selected={layer.selected}
			data-component={component}
			data-visibility={layer.visibility}
		>
			{register === "native" && layer.expanded !== undefined && (
				<span className={s.disclosure}>
					<SymbolIcon name={layer.expanded ? "down" : "right"} size={11} />
					<span className="sr-only">{layer.expanded ? "Expanded" : "Collapsed"}</span>
				</span>
			)}
			<span className="sr-only">
				{layerNames[layer.kind] ?? layer.kind}, level {formatNumber((layer.depth ?? 0) + 1)}
				{layer.selected === true && ", selected"}
			</span>
			<SymbolIcon name={layer.kind} size={15} />
			<bdi>{layer.name}</bdi>
			{layer.visibility && (
				<span className={s.trailing}>
					<SymbolIcon name={layer.visibility === "hidden" ? "hidden" : "lock"} size={14} />
					<span className="sr-only">{layer.visibility}</span>
				</span>
			)}
		</span>
	);
}

export interface Branch {
	name: string;
	main: string;
	changes: number;
	state: keyof typeof branchStates;
}
export function BranchReview({ branch, register = "native" }: Surface & { branch: Branch }) {
	const value = branchStates[branch.state];
	const badge =
		branch.state === "IN_REVIEW" ||
		branch.state === "CHANGES_SUGGESTED" ||
		branch.state === "APPROVED";
	return (
		<div className={cn(s.root, s.branch)} data-register={register}>
			<strong className={s.inline}>
				<SymbolIcon name="branch" />
				<bdi>{branch.name}</bdi>
			</strong>
			<span className={s.subtitle}>
				<bdi>{branch.main}</bdi> · {formatNumber(branch.changes)}{" "}
				{branch.changes === 1 ? "change" : "changes"}
			</span>
			{badge && register === "native" ? (
				<span className={cn(s.branchBadge, value.ink)} data-state={branch.state}>
					<span>{value.label}</span>
				</span>
			) : (
				<State value={value} register={register} />
			)}
		</div>
	);
}

export interface FileInfo {
	name: string;
	type: "design" | "jam";
	edited?: string;
	branches?: number;
	starred?: boolean;
}
export function FileCard({
	file,
	register = "native",
	children,
}: Surface & { file: FileInfo; children?: ReactNode }) {
	return (
		<div className={cn(s.root, s.file)} data-register={register}>
			{register === "native" && children !== undefined && (
				<div className={s.thumbnail}>
					{children}
					{file.branches !== undefined && file.branches > 0 && (
						<span className={cn(s.inline, s.main)}>
							<SymbolIcon name="branch" size={14} />
							Main
							<SymbolIcon name="down" size={12} />
						</span>
					)}
					{file.starred === true && (
						<span className={s.favorite}>
							<SymbolIcon name="star" className={s.star} />
							<span className="sr-only">Starred</span>
						</span>
					)}
				</div>
			)}
			<div className={s.inline}>
				<SymbolIcon name={file.type} size={register === "native" ? 24 : 16} />
				<div className={s.stack}>
					<strong>
						<bdi>{file.name}</bdi>
					</strong>
					{(file.edited !== undefined || file.branches !== undefined) && (
						<div className={cn(s.inline, s.muted)}>
							{file.branches !== undefined && (
								<span className={s.inline}>
									{formatNumber(file.branches)} {file.branches === 1 ? "branch" : "branches"}{" "}
									{file.edited !== undefined && "·"}
								</span>
							)}
							{file.edited}
						</div>
					)}
				</div>
				{file.starred === true && (register === "compact" || children === undefined) && (
					<span className={s.trailing}>
						<SymbolIcon name="star" className={s.star} />
						<span className="sr-only">Starred</span>
					</span>
				)}
			</div>
		</div>
	);
}

export interface PathPart {
	icon: SymbolName;
	name: string;
}
export function FigmaPath({
	parts,
	register = "native",
}: Surface & { parts: readonly PathPart[] }) {
	return (
		<span className={cn(s.root, s.path)} data-register={register}>
			{parts.map(({ icon, name }, index) => (
				<span className={s.inline} key={`${icon}/${index}`}>
					{index > 0 && <span className={s.muted}>/</span>}
					<SymbolIcon name={icon} size={14} />
					<bdi>{name}</bdi>
				</span>
			))}
		</span>
	);
}
