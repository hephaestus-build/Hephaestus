import { cn } from "cn";
import {
	activities,
	branch,
	frameName,
	layers,
	pages,
	lea,
	historyTimes,
	ren,
	sol,
	trailFile,
} from "@/integrations/figma/foundations/fixtures";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import {
	CommentPin,
	Cursor,
	FigmaActivity,
	VersionHistory,
} from "@/integrations/figma/items/board/Collaboration";
import { ConflictList } from "./ConflictList";
import landscape from "./copper-pass.svg";
import { BranchReview, FileCard, LayerRow, type Surface } from "./Design";
import {
	ComponentSet,
	DesignCanvas,
	DesignFrame,
	LayerPanel,
	Properties,
	Selection,
} from "./DesignCanvas";
import { ReadyForDev } from "./ReadyForDev";
import t from "./trail.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

// Original art for the design under review. Flat shapes stay sharp at file thumbnail size.
export function CopperPass() {
	return (
		<img
			src={landscape}
			className={t.landscape}
			alt="Sunrise over Copper Pass and the lake below"
		/>
	);
}

export function SaveMap({ variant = "size" }: { variant?: "plain" | "size" | "saved" }) {
	return (
		<div className={t.save} data-variant={variant}>
			{variant === "saved" ? (
				<SymbolIcon name="check" size={15} />
			) : (
				<svg
					aria-hidden
					width="15"
					height="15"
					viewBox="0 0 16 16"
					stroke="currentColor"
					fill="none"
					strokeWidth="1.5"
					strokeLinecap="round"
					strokeLinejoin="round"
				>
					<path d="M8 1v9M4 6l4 4 4-4M2 11v3h12v-3" />
				</svg>
			)}
			{variant === "saved" ? "Saved offline" : "Save map"}
			{variant === "size" && <span>· 8 MB</span>}
		</div>
	);
}

export function RouteCard({
	variant = "size",
	selected = false,
}: {
	variant?: "size" | "plain" | "saved";
	selected?: boolean;
}) {
	return (
		<div className={t.route}>
			<CopperPass />
			<div className={t.routeBody}>
				<div className={t.eyebrow}>Ridgeline · 04</div>
				<div className={t.title}>{frameName}</div>
				<div className={t.distance}>
					8.2 km <span>↗ 460 m</span> 3 h 20 min
				</div>
				{selected ? (
					<div className={t.measured}>
						<div className={t.gap}>16</div>
						<Selection kind="instance" width={216} height={40}>
							<SaveMap variant={variant} />
						</Selection>
					</div>
				) : (
					<SaveMap variant={variant} />
				)}
			</div>
		</div>
	);
}

export function TrailTile({ register = "native" }: Surface) {
	return (
		<FileCard register={register} file={trailFile}>
			<CopperPass />
		</FileCard>
	);
}

export function FrameDetail({ register = "native" }: Surface) {
	return (
		<DesignCanvas>
			<div className={t.detail}>
				<DesignFrame frame={{ name: frameName }} register={register}>
					<RouteCard selected />
				</DesignFrame>
			</div>
		</DesignCanvas>
	);
}

export function Variants({ register = "native" }: Surface) {
	return (
		<ComponentSet register={register} name="Save map">
			<SaveMap variant="plain" />
			<SaveMap />
			<SaveMap variant="saved" />
		</ComponentSet>
	);
}

export function Editor({ register = "native" }: Surface) {
	return (
		<DesignCanvas>
			<div className={t.workspace} data-register={register}>
				{register === "native" && <LayerPanel pages={pages} layers={layers} />}
				<div className={t.detail}>
					<DesignFrame
						frame={{ name: frameName, handoff: { status: "READY_FOR_DEV" } }}
						register={register}
					>
						<RouteCard selected />
					</DesignFrame>
					<div className={t.pin}>
						<CommentPin person={ren} read="unread" />
					</div>
					<div className={t.cursor}>
						<Cursor person={lea} register={register} />
					</div>
				</div>
			</div>
			{register === "native" && (
				<div className={cn(s.root, s.panel, t.toolbar)}>
					{(["pointer", "frame", "box", "vector", "text", "comment", "code"] as const).map(
						(icon) => (
							<SymbolIcon key={icon} name={icon} size={16} />
						),
					)}
				</div>
			)}
		</DesignCanvas>
	);
}

export function BranchComparison({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, t.compare)}>
			<BranchReview branch={{ ...branch, state: "CONFLICTS" }} register={register} />
			<div className={t.changeReview}>
				<ConflictList
					conflicts={[
						{ layer: { kind: "instance", name: "Save map", selected: true } },
						{ layer: { kind: "vector", name: "Ridge line" }, choice: "Main" },
						{ layer: { kind: "text", name: "Route name" }, choice: "Branch" },
					]}
				/>
				<div className={t.selectedLayer}>
					<div className={t.comparison} dir="ltr">
						<div>
							<strong>Main file</strong>
							<div>
								<SaveMap variant="plain" />
							</div>
						</div>
						<div>
							<strong>Branch</strong>
							<div>
								<SaveMap />
							</div>
						</div>
					</div>
					<Properties
						title="Save map"
						register={register}
						items={[{ name: "Text", previous: "Save map", value: "Save map · 8 MB" }]}
					/>
				</div>
			</div>
		</div>
	);
}

export function Prototype({ register = "native" }: Surface) {
	return (
		<DesignCanvas>
			<div className={t.prototype}>
				<div className={t.screen}>
					<LayerRow layer={{ kind: "frame", name: "Route" }} register={register} />
					<RouteCard />
				</div>
				<div className={t.wire}>
					<svg
						aria-hidden
						width="100%"
						viewBox="0 0 100 76"
						fill="none"
						stroke="currentColor"
						strokeWidth="2.5"
					>
						<circle cx="5" cy="68" r="4" />
						<path d="M9 68C66 68 37 8 96 8m-8-6 8 6-8 6" />
					</svg>
					<span>On tap</span>
				</div>
				<div className={t.screen}>
					<LayerRow layer={{ kind: "frame", name: "Downloaded" }} register={register} />
					<RouteCard variant="saved" />
				</div>
			</div>
		</DesignCanvas>
	);
}

export function HandoffFeed({ register = "native" }: Surface) {
	return (
		<ReadyForDev
			register={register}
			designs={[
				{
					kind: "frame",
					page: "Routes",
					name: "Downloaded",
					status: {
						status: "READY_FOR_DEV",
						note: "The saved state now works offline.",
					},
					actor: lea.name,
					action: "added a new version of the design",
					when: historyTimes.downloaded,
					preview: (
						<div className={t.preview}>
							<RouteCard variant="saved" />
						</div>
					),
				},
				{
					kind: "frame",
					page: "Routes",
					name: frameName,
					status: { status: "COMPLETED", note: "Show the size in MB." },
					actor: sol.name,
					action: "marked as completed",
					when: historyTimes.completed,
					preview: (
						<div className={t.preview}>
							<RouteCard />
						</div>
					),
				},
			]}
		/>
	);
}

export function Versions({ register = "native" }: Surface) {
	return (
		<VersionHistory
			register={register}
			versions={[
				{ kind: "handoff", status: "COMPLETED", author: sol, time: historyTimes.completed },
				{
					kind: "handoff",
					status: "READY_FOR_DEV",
					author: lea,
					time: historyTimes.version,
					description: "Show the size in MB.",
				},
				{
					kind: "named",
					name: "Offline maps",
					author: lea,
					time: historyTimes.merge,
					description: "Merge the download variants.",
				},
				{ kind: "autosave", author: ren, time: historyTimes.suggest },
			]}
		/>
	);
}

export function ProjectHistory({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, s.panel, t.log)}>
			<strong>Offline maps</strong>
			<ol>
				{activities.map((activity) => (
					<li key={activity.time}>
						<FigmaActivity register={register} activity={activity} />
					</li>
				))}
			</ol>
		</div>
	);
}
